package ever.green.listener;

import ever.green.Chat;
import ever.green.util.FormatUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ConnectionListener implements Listener {

    private final Chat plugin;
    private final Random random = new Random();
    private final Map<UUID, Deque<Long>> recentEvents = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> pendingFirstJoins = new ConcurrentHashMap<>();

    public ConnectionListener(Chat plugin) {
        this.plugin = plugin;
    }

    private boolean isRateLimited(UUID uuid) {
        int maxEvents = plugin.getConfig().getInt("join_messages.rate_limit.max_events", 4);
        long windowMillis = plugin.getConfig().getLong("join_messages.rate_limit.window_seconds", 300L) * 1000L;
        if (maxEvents <= 0 || windowMillis <= 0L) return false;

        long now = System.currentTimeMillis();
        Deque<Long> timestamps = recentEvents.computeIfAbsent(uuid, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && now - timestamps.peekFirst() > windowMillis) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxEvents) {
                return true;
            }
            timestamps.addLast(now);
            return false;
        }
    }

    private String getRandomMessage(ConfigurationSection section, String path) {
        if (section == null) return null;
        if (section.isList(path)) {
            List<String> list = section.getStringList(path);
            return list.isEmpty() ? null : list.get(random.nextInt(list.size()));
        } else if (section.isString(path)) {
            return section.getString(path);
        }
        return null;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        // 1. Initialize player channel data instantly on tick 0
        plugin.getChannelManager().initializePlayer(player);

        String mode = plugin.getConfig().getString("join_messages.mode", "CUSTOM").toUpperCase();

        // 2. Instantly wipe the vanilla message right now on tick 0 so it never shows up
        if (mode.equals("DISABLED") || mode.equals("CUSTOM")) {
            event.joinMessage(null);
        }

        boolean isFirstJoin = !player.hasPlayedBefore();
        boolean delayedFirstJoin = mode.equals("CUSTOM")
                && isFirstJoin
                && plugin.getConfig().getBoolean("join_messages.first-join.enabled");
        long firstJoinDelaySeconds = delayedFirstJoin
                ? Math.max(0L, plugin.getConfig().getLong("join_messages.first-join.delay_seconds", 20L))
                : 0L;

        // If delaying first-join welcome, register the pending task synchronously on tick 0 so instant-leave bots
        // never emit a stray quit message even if they disconnect within the first 5 ticks.
        if (delayedFirstJoin && firstJoinDelaySeconds > 0L) {
            UUID uuid = player.getUniqueId();
            BukkitTask prev = pendingFirstJoins.remove(uuid);
            if (prev != null) prev.cancel();
            BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                pendingFirstJoins.remove(uuid);
                if (player.isOnline()) {
                    broadcastFirstJoin(player);
                }
            }, firstJoinDelaySeconds * 20L);
            pendingFirstJoins.put(uuid, task);
        }

        // 3. Schedule custom message system to execute 5 ticks (0.25 seconds) later.
        // This tiny delay guarantees LuckPerms and Essentials have time to load their data into PlaceholderAPI!
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) return;

            if (mode.equals("CUSTOM")) {
                if (delayedFirstJoin) {
                    if (firstJoinDelaySeconds == 0L) {
                        broadcastFirstJoin(player);
                    }
                } else if (!isRateLimited(player.getUniqueId())) {
                    String msg = null;
                    ConfigurationSection custom = plugin.getConfig().getConfigurationSection("join_messages.custom_messages");
                    if (custom != null) {
                        for (String key : custom.getKeys(false)) {
                            if (player.hasPermission("evergreen.join." + key)) {
                                msg = getRandomMessage(custom, key);
                                break;
                            }
                        }
                    }
                    if (msg == null) msg = getRandomMessage(plugin.getConfig(), "join_messages.format");
                    if (msg != null) Bukkit.broadcast(FormatUtil.parse(player, msg));
                }
            }

            // Execute Commands
            List<String> cmds = plugin.getConfig().getStringList("join_messages.commands");
            for (String cmd : cmds) {
                if (cmd != null && !cmd.isEmpty()) {
                    String formattedCmd = cmd.replace("<player>", player.getName());
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), formattedCmd);
                }
            }

        }, 5L); // Reduced to 5 ticks!
    }

    private void broadcastFirstJoin(Player player) {
        if (plugin.getConfig().isList("join_messages.first-join.format")) {
            for (String line : plugin.getConfig().getStringList("join_messages.first-join.format")) {
                if (line != null) Bukkit.broadcast(FormatUtil.parse(player, line));
            }
        } else {
            String line = plugin.getConfig().getString("join_messages.first-join.format");
            if (line != null) Bukkit.broadcast(FormatUtil.parse(player, line));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        plugin.getActiveMessageManager().dismissAll(player);
        plugin.getChannelManager().removePlayer(player);
        if (plugin.getChatListener() != null) {
            plugin.getChatListener().clearPlayerState(player.getUniqueId());
        }

        // If a brand-new player/bot left before the delayed welcome fired, cancel it and suppress the quit message too
        BukkitTask pendingWelcome = pendingFirstJoins.remove(uuid);
        if (pendingWelcome != null) {
            pendingWelcome.cancel();
            event.quitMessage(null);
            return;
        }

        String mode = plugin.getConfig().getString("quit_messages.mode", "CUSTOM").toUpperCase();
        if (mode.equals("DISABLED")) {
            event.quitMessage(null);
        } else if (mode.equals("CUSTOM")) {
            event.quitMessage(null);
            if (!isRateLimited(uuid)) {
                String msg = getRandomMessage(plugin.getConfig(), "quit_messages.format");
                if (msg != null) Bukkit.broadcast(FormatUtil.parse(player, msg));
            }
        }
    }
}