package ever.green.manager;

import ever.green.Chat;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ChannelManager {

    private final Chat plugin;
    private final Map<UUID, String> currentChannel = new ConcurrentHashMap<>();
    private final Map<UUID, Set<String>> spyChannels = new ConcurrentHashMap<>();
    private final Object dataLock = new Object();

    private File dataFile;
    private YamlConfiguration dataYaml;

    public ChannelManager(Chat plugin) {
        this.plugin = plugin;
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

    public void saveData() {
        synchronized (dataLock) {
            try {
                dataYaml.save(dataFile);
            } catch (IOException e) {
                plugin.getLogger().severe("Could not save data.yml!");
            }
        }
    }

    public String getChannel(Player player) {
        return currentChannel.getOrDefault(player.getUniqueId(), plugin.getConfig().getString("channels.defaultGlobal", "Global"));
    }

    public void setChannel(Player player, String channelName) {
        currentChannel.put(player.getUniqueId(), channelName);
        synchronized (dataLock) {
            dataYaml.set(player.getUniqueId().toString() + ".channel", channelName);
        }
    }

    public void initializePlayer(Player player) {
        String defaultGlobal = plugin.getConfig().getString("channels.defaultGlobal", "Global");
        String savedChannel;
        synchronized (dataLock) {
            savedChannel = dataYaml.getString(player.getUniqueId().toString() + ".channel");
            if (savedChannel == null) {
                savedChannel = plugin.getConfig().getString("channels.channelUponJoining", defaultGlobal);
                dataYaml.set(player.getUniqueId().toString() + ".channel", savedChannel);
            }
        }
        // Re-verify permission on join so demoted staff fall back to global immediately
        if (!savedChannel.equalsIgnoreCase("party") && !savedChannel.equalsIgnoreCase(defaultGlobal)) {
            String perm = plugin.getConfig().getString("channels.list." + savedChannel + ".permission");
            if (plugin.getConfig().getConfigurationSection("channels.list." + savedChannel) == null
                    || (perm != null && !perm.isBlank() && !player.hasPermission(perm))) {
                savedChannel = defaultGlobal;
                synchronized (dataLock) {
                    dataYaml.set(player.getUniqueId().toString() + ".channel", savedChannel);
                }
            }
        }
        currentChannel.put(player.getUniqueId(), savedChannel);
        spyChannels.putIfAbsent(player.getUniqueId(), ConcurrentHashMap.newKeySet());
    }

    public void removePlayer(Player player) {
        currentChannel.remove(player.getUniqueId());
        spyChannels.remove(player.getUniqueId());
    }

    public boolean toggleSpy(Player player, String channelName) {
        Set<String> spies = spyChannels.computeIfAbsent(player.getUniqueId(), k -> ConcurrentHashMap.newKeySet());
        if (spies.remove(channelName)) {
            return false;
        } else {
            spies.add(channelName);
            return true;
        }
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