package ever.green.manager;

import ever.green.Chat;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ChannelManager {

    private final Chat plugin;
    private final Map<UUID, String> currentChannel = new ConcurrentHashMap<>();
    private final Map<UUID, Set<String>> spyChannels = new ConcurrentHashMap<>();
    private final Object dataLock = new Object();
    private final NamespacedKey channelPdcKey;
    private final NamespacedKey spyPdcKey;

    private File dataFile;
    private YamlConfiguration dataYaml;
    private volatile BukkitTask pendingSaveTask;

    public ChannelManager(Chat plugin) {
        this.plugin = plugin;
        this.channelPdcKey = new NamespacedKey("evergreenchat", "channel");
        this.spyPdcKey = new NamespacedKey("evergreenchat", "spy_channels");
        setupDataFile();
    }

    private void setupDataFile() {
        synchronized (dataLock) {
            dataFile = new File(plugin.getDataFolder(), "data.yml");
            if (!dataFile.exists()) {
                try {
                    dataFile.getParentFile().mkdirs();
                    dataFile.createNewFile();
                } catch (IOException e) {
                    plugin.getLogger().severe("Could not create data.yml!");
                }
            }
            dataYaml = YamlConfiguration.loadConfiguration(dataFile);
        }
    }

    private void scheduleAsyncSave() {
        if (!plugin.isEnabled()) return;
        BukkitTask existing = this.pendingSaveTask;
        if (existing != null && !existing.isCancelled()) return;
        this.pendingSaveTask = Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
            this.pendingSaveTask = null;
            saveData();
        }, 20L);
    }

    public void saveData() {
        BukkitTask pending = this.pendingSaveTask;
        if (pending != null) {
            pending.cancel();
            this.pendingSaveTask = null;
        }
        synchronized (dataLock) {
            // Ensure all active in-memory channels & spy toggles are reflected in dataYaml
            for (Map.Entry<UUID, String> entry : currentChannel.entrySet()) {
                dataYaml.set(entry.getKey().toString() + ".channel", entry.getValue());
            }
            for (Map.Entry<UUID, Set<String>> entry : spyChannels.entrySet()) {
                Set<String> spies = entry.getValue();
                if (spies == null || spies.isEmpty()) {
                    dataYaml.set(entry.getKey().toString() + ".spy", null);
                } else {
                    dataYaml.set(entry.getKey().toString() + ".spy", new ArrayList<>(spies));
                }
            }
            try {
                File tmp = new File(dataFile.getParentFile(), "data.yml.tmp");
                dataYaml.save(tmp);
                Files.move(tmp.toPath(), dataFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                try {
                    dataYaml.save(dataFile);
                } catch (IOException ex) {
                    plugin.getLogger().severe("Could not save data.yml: " + ex.getMessage());
                }
            }
        }
    }

    private String resolveCanonicalChannel(String name) {
        if (name == null || name.isBlank()) return null;
        if (name.equalsIgnoreCase("party")) return "party";
        ConfigurationSection list = plugin.getConfig().getConfigurationSection("channels.list");
        if (list != null) {
            for (String key : list.getKeys(false)) {
                if (key.equalsIgnoreCase(name)) return key;
            }
        }
        return null;
    }

    public String getChannel(Player player) {
        return currentChannel.getOrDefault(player.getUniqueId(), plugin.getConfig().getString("channels.defaultGlobal", "Global"));
    }

    public void setChannel(Player player, String channelName) {
        String canonical = resolveCanonicalChannel(channelName);
        if (canonical == null) canonical = channelName;
        currentChannel.put(player.getUniqueId(), canonical);
        try {
            player.getPersistentDataContainer().set(channelPdcKey, PersistentDataType.STRING, canonical);
        } catch (Throwable ignored) {}
        synchronized (dataLock) {
            dataYaml.set(player.getUniqueId().toString() + ".channel", canonical);
        }
        scheduleAsyncSave();
    }

    public void initializePlayer(Player player) {
        String defaultGlobal = plugin.getConfig().getString("channels.defaultGlobal", "Global");
        String uuidStr = player.getUniqueId().toString();
        PersistentDataContainer pdc = player.getPersistentDataContainer();

        // Prefer live player PDC (always intact across PlugMan reloads), fall back to data.yml
        String savedChannel = null;
        try {
            savedChannel = pdc.get(channelPdcKey, PersistentDataType.STRING);
        } catch (Throwable ignored) {}
        if (savedChannel == null || savedChannel.isBlank()) {
            synchronized (dataLock) {
                savedChannel = dataYaml.getString(uuidStr + ".channel");
            }
        }
        if (savedChannel == null || savedChannel.isBlank()) {
            savedChannel = plugin.getConfig().getString("channels.channelUponJoining", defaultGlobal);
        }

        // Normalize casing against config.yml and re-verify permission so demoted staff fall back safely
        String canonical = resolveCanonicalChannel(savedChannel);
        if (canonical == null) {
            canonical = defaultGlobal;
        } else if (!canonical.equalsIgnoreCase("party") && !canonical.equalsIgnoreCase(defaultGlobal)) {
            String perm = plugin.getConfig().getString("channels.list." + canonical + ".permission");
            if (perm != null && !perm.isBlank() && !player.hasPermission(perm)) {
                canonical = defaultGlobal;
            }
        }

        currentChannel.put(player.getUniqueId(), canonical);
        try {
            pdc.set(channelPdcKey, PersistentDataType.STRING, canonical);
        } catch (Throwable ignored) {}
        synchronized (dataLock) {
            dataYaml.set(uuidStr + ".channel", canonical);
        }

        // Restore saved spy channels (re-verifying spy permissions)
        Set<String> restoredSpies = ConcurrentHashMap.newKeySet();
        List<String> rawSpies = null;
        try {
            String pdcSpies = pdc.get(spyPdcKey, PersistentDataType.STRING);
            if (pdcSpies != null && !pdcSpies.isBlank()) {
                rawSpies = Arrays.asList(pdcSpies.split(","));
            }
        } catch (Throwable ignored) {}
        if (rawSpies == null) {
            synchronized (dataLock) {
                if (dataYaml.isList(uuidStr + ".spy")) {
                    rawSpies = dataYaml.getStringList(uuidStr + ".spy");
                }
            }
        }
        if (rawSpies != null) {
            for (String s : rawSpies) {
                String spyChan = resolveCanonicalChannel(s.trim());
                if (spyChan == null || spyChan.equalsIgnoreCase("party") || spyChan.equalsIgnoreCase(defaultGlobal)) {
                    continue;
                }
                String spyPerm = plugin.getConfig().getString("channels.list." + spyChan + ".spyPermission");
                if (spyPerm == null || spyPerm.isBlank() || player.hasPermission(spyPerm)) {
                    restoredSpies.add(spyChan);
                }
            }
        }
        spyChannels.put(player.getUniqueId(), restoredSpies);
    }

    public void removePlayer(Player player) {
        currentChannel.remove(player.getUniqueId());
        spyChannels.remove(player.getUniqueId());
    }

    public boolean toggleSpy(Player player, String channelName) {
        String canonical = resolveCanonicalChannel(channelName);
        if (canonical == null) canonical = channelName;
        Set<String> spies = spyChannels.computeIfAbsent(player.getUniqueId(), k -> ConcurrentHashMap.newKeySet());
        boolean enabled;
        if (spies.remove(canonical)) {
            enabled = false;
        } else {
            spies.add(canonical);
            enabled = true;
        }
        persistSpies(player, spies);
        return enabled;
    }

    private void persistSpies(Player player, Set<String> spies) {
        String uuidStr = player.getUniqueId().toString();
        try {
            PersistentDataContainer pdc = player.getPersistentDataContainer();
            if (spies.isEmpty()) {
                pdc.remove(spyPdcKey);
            } else {
                pdc.set(spyPdcKey, PersistentDataType.STRING, String.join(",", spies));
            }
        } catch (Throwable ignored) {}
        synchronized (dataLock) {
            if (spies.isEmpty()) {
                dataYaml.set(uuidStr + ".spy", null);
            } else {
                dataYaml.set(uuidStr + ".spy", new ArrayList<>(spies));
            }
        }
        scheduleAsyncSave();
    }

    public boolean isSpying(Player player, String channelName) {
        Set<String> spies = spyChannels.get(player.getUniqueId());
        return spies != null && spies.contains(channelName);
    }

    public List<String> getAvailableChannels() {
        if (plugin.getConfig().getConfigurationSection("channels.list") == null) return new ArrayList<>();
        return new ArrayList<>(plugin.getConfig().getConfigurationSection("channels.list").getKeys(false));
    }
}