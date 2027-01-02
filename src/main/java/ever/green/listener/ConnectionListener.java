package ever.green.listener;

import ever.green.Chat;
import ever.green.util.FormatUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Statistic;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ConnectionListener implements Listener {

    private static final long AUTO_VERIFY_MOVE_CM = 1_000L;      // 10 blocks
    private static final long AUTO_VERIFY_PLAY_TICKS = 864_000L; // 12 hours
    private static final long STAY_VERIFY_TICKS = 1_200L;        // 60 seconds
    private static final float MIN_LOOK_YAW_DEG = 20.0f;
    private static final float MIN_LOOK_PITCH_DEG = 15.0f;
    private static final double MIN_JUMP_DY = 0.3;
    private static final Statistic[] MOVE_STATS = {
            Statistic.WALK_ONE_CM,
            Statistic.SPRINT_ONE_CM,
            Statistic.CROUCH_ONE_CM,
            Statistic.SWIM_ONE_CM,
            Statistic.FLY_ONE_CM,
            Statistic.BOAT_ONE_CM,
            Statistic.HORSE_ONE_CM,
            Statistic.AVIATE_ONE_CM
    };

    private final Chat plugin;
    private final Random random = new Random();
    private final Map<UUID, Deque<Long>> recentEvents = new ConcurrentHashMap<>();
    // Holds unverified players (first-join OR repeat zero-movement bots) until they move >= 5 blocks or stay >= 60s
    private final Map<UUID, PendingJoin> pendingJoins = new ConcurrentHashMap<>();

    private static final class PendingJoin {
        final boolean firstJoin;
        volatile Location origin;
        volatile boolean ready;
        volatile BukkitTask stayTask;

        PendingJoin(boolean firstJoin, Location origin) {
            this.firstJoin = firstJoin;
            this.origin = origin;
            this.ready = false;
        }
    }

    private static boolean isHistoricallyVerified(Player player) {
        try {
            if (player.getStatistic(Statistic.PLAY_ONE_MINUTE) >= AUTO_VERIFY_PLAY_TICKS) {
                return true;
            }
            long movedCm = 0L;
            for (Statistic stat : MOVE_STATS) {
                movedCm += Math.max(0L, player.getStatistic(stat));
                if (movedCm >= AUTO_VERIFY_MOVE_CM) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean isPlayerVanished(Player player) {
        if (player == null) return false;
        for (MetadataValue meta : player.getMetadata("vanished")) {
            if (meta.asBoolean()) return true;
        }
        return false;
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

        // Vanished players join silently — never broadcast join messages or trigger ghost-join timers
        if (isPlayerVanished(player)) {
            return;
        }

        boolean isFirstJoin = !player.hasPlayedBefore();
        boolean customFirstJoin = mode.equals("CUSTOM")
                && isFirstJoin
                && plugin.getConfig().getBoolean("join_messages.first-join.enabled");
        double minMoveBlocks = Math.max(0.0, plugin.getConfig().getDouble("join_messages.first-join.min_move_blocks", 5.0));
        boolean holdGhostJoin = mode.equals("CUSTOM")
                && minMoveBlocks > 0.0
                && (customFirstJoin || !isHistoricallyVerified(player));

        // Hold join/quit messages for any unverified account (first-join OR repeat zero-movement bot)
        // until they move >= 5 blocks or stay >= 60 seconds.
        if (holdGhostJoin) {
            UUID uuid = player.getUniqueId();
            PendingJoin pending = new PendingJoin(customFirstJoin, player.getLocation().clone());
            PendingJoin prev = pendingJoins.put(uuid, pending);
            if (prev != null && prev.stayTask != null) {
                prev.stayTask.cancel();
            }
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                PendingJoin cur = pendingJoins.get(uuid);
                if (cur == pending && player.isOnline()) {
                    cur.origin = player.getLocation().clone();
                    cur.ready = true;
                    cur.stayTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (pendingJoins.remove(uuid, pending) && player.isOnline()) {
                            releaseJoinBroadcast(player, pending.firstJoin);
                        }
                    }, STAY_VERIFY_TICKS);
                }
            }, 10L);
        }

        // 3. Schedule custom message system to execute 5 ticks (0.25 seconds) later.
        // This tiny delay guarantees LuckPerms and Essentials have time to load their data into PlaceholderAPI!
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) return;

            if (mode.equals("CUSTOM") && !holdGhostJoin) {
                releaseJoinBroadcast(player, customFirstJoin);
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

    private void releaseJoinBroadcast(Player player, boolean firstJoin) {
        if (isPlayerVanished(player)) return;
        if (firstJoin) {
            broadcastFirstJoin(player);
            return;
        }
        if (isRateLimited(player.getUniqueId())) return;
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

    public boolean verifyPendingJoin(Player player) {
        if (player == null || pendingJoins.isEmpty()) return false;
        UUID uuid = player.getUniqueId();
        PendingJoin pending = pendingJoins.remove(uuid);
        if (pending == null) return false;
        if (pending.stayTask != null) {
            pending.stayTask.cancel();
        }
        if (player.isOnline()) {
            releaseJoinBroadcast(player, pending.firstJoin);
        }
        return true;
    }

    private static float wrappedAngleDelta(float a, float b) {
        float diff = Math.abs(a - b) % 360.0f;
        return diff > 180.0f ? 360.0f - diff : diff;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFirstJoinMove(PlayerMoveEvent event) {
        if (pendingJoins.isEmpty()) return;
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        PendingJoin pending = pendingJoins.get(uuid);
        if (pending == null || !pending.ready) return;

        Location to = event.getTo();
        if (to == null) return;
        Location from = event.getFrom();
        Location origin = pending.origin;

        boolean verified = false;
        if (origin == null || origin.getWorld() != to.getWorld()) {
            verified = true;
        } else {
            // 1. Walked >= min_move_blocks horizontally
            double minBlocks = Math.max(0.0, plugin.getConfig().getDouble("join_messages.first-join.min_move_blocks", 5.0));
            double dx = to.getX() - origin.getX();
            double dz = to.getZ() - origin.getZ();
            if ((dx * dx + dz * dz) >= (minBlocks * minBlocks)) {
                verified = true;
            }
            // 2. Looked around with mouse (yaw or pitch rotation from settled spawn orientation)
            if (!verified) {
                float dYaw = wrappedAngleDelta(to.getYaw(), origin.getYaw());
                float dPitch = Math.abs(to.getPitch() - origin.getPitch());
                if (dYaw >= MIN_LOOK_YAW_DEG || dPitch >= MIN_LOOK_PITCH_DEG) {
                    verified = true;
                }
            }
            // 3. Jumped in place
            if (!verified && (to.getY() - from.getY()) > MIN_JUMP_DY) {
                verified = true;
            }
        }

        if (verified && pendingJoins.remove(uuid, pending)) {
            if (pending.stayTask != null) {
                pending.stayTask.cancel();
            }
            releaseJoinBroadcast(player, pending.firstJoin);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPendingCommand(PlayerCommandPreprocessEvent event) {
        if (pendingJoins.isEmpty()) return;
        verifyPendingJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPendingInteract(PlayerInteractEvent event) {
        if (pendingJoins.isEmpty()) return;
        if (event.getAction() == Action.PHYSICAL) return;
        verifyPendingJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPendingSneak(PlayerToggleSneakEvent event) {
        if (pendingJoins.isEmpty() || !event.isSneaking()) return;
        verifyPendingJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPendingHotbarScroll(PlayerItemHeldEvent event) {
        if (pendingJoins.isEmpty()) return;
        verifyPendingJoin(event.getPlayer());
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

        // If an unverified player/bot left before moving 5 blocks or staying 60s, suppress the quit message too
        PendingJoin pending = pendingJoins.remove(uuid);
        if (pending != null) {
            if (pending.stayTask != null) {
                pending.stayTask.cancel();
            }
            event.quitMessage(null);
            return;
        }

        String mode = plugin.getConfig().getString("quit_messages.mode", "CUSTOM").toUpperCase();
        if (isPlayerVanished(player)) {
            event.quitMessage(null);
            return;
        }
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