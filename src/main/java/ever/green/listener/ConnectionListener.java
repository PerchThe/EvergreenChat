package ever.green.listener;

import ever.green.Chat;
import ever.green.util.FormatUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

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
    // Holds first-join players until they actually move min_move_blocks (default 5) from spawn
    private final Map<UUID, PendingFirstJoin> pendingFirstJoins = new ConcurrentHashMap<>();

    private static final class PendingFirstJoin {
        volatile Location origin;
        volatile boolean ready;

        PendingFirstJoin(Location origin) {
            this.origin = origin;
            this.ready = false;
        }
    }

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
        boolean customFirstJoin = mode.equals("CUSTOM")
                && isFirstJoin
                && plugin.getConfig().getBoolean("join_messages.first-join.enabled");
        double minMoveBlocks = customFirstJoin
                ? Math.max(0.0, plugin.getConfig().getDouble("join_messages.first-join.min_move_blocks", 5.0))
                : 0.0;

        // Register pending first-join on tick 0 so instant-leave bots never emit a stray quit message.
        // Anchor their origin 10 ticks later after any EssentialsSpawn join teleport has settled.
        if (customFirstJoin && minMoveBlocks > 0.0) {
            UUID uuid = player.getUniqueId();
            PendingFirstJoin pending = new PendingFirstJoin(player.getLocation().clone());
            pendingFirstJoins.put(uuid, pending);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                PendingFirstJoin cur = pendingFirstJoins.get(uuid);
                if (cur == pending && player.isOnline()) {
                    cur.origin = player.getLocation().clone();
                    cur.ready = true;
                }
            }, 10L);
        }

        // 3. Schedule custom message system to execute 5 ticks (0.25 seconds) later.
        // This tiny delay guarantees LuckPerms and Essentials have time to load their data into PlaceholderAPI!
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) return;

            if (mode.equals("CUSTOM")) {
                if (customFirstJoin) {
                    if (minMoveBlocks <= 0.0) {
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

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFirstJoinMove(PlayerMoveEvent event) {
        if (pendingFirstJoins.isEmpty()) return;
        Location to = event.getTo();
        if (to == null) return;
        Location from = event.getFrom();
        if (from.getBlockX() == to.getBlockX() && from.getBlockZ() == to.getBlockZ() && from.getWorld() == to.getWorld()) {
            return;
        }

        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        PendingFirstJoin pending = pendingFirstJoins.get(uuid);
        if (pending == null || !pending.ready) return;

        Location origin = pending.origin;
        double minBlocks = Math.max(0.0, plugin.getConfig().getDouble("join_messages.first-join.min_move_blocks", 5.0));
        boolean movedEnough;
        if (origin == null || origin.getWorld() != to.getWorld()) {
            movedEnough = true;
        } else {
            double dx = to.getX() - origin.getX();
            double dz = to.getZ() - origin.getZ();
            movedEnough = (dx * dx + dz * dz) >= (minBlocks * minBlocks);
        }

        if (movedEnough && pendingFirstJoins.remove(uuid, pending)) {
            broadcastFirstJoin(player);
        }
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

        // If a brand-new player/bot left before moving 5 blocks, suppress the quit message too
        if (pendingFirstJoins.remove(uuid) != null) {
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