package ever.green.manager;

import ever.green.Chat;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ActiveMessageManager {

    private final Chat plugin;
    private final Map<UUID, BossBar> activeBars = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, BukkitTask>> activeTasks = new ConcurrentHashMap<>();

    public ActiveMessageManager(Chat plugin) {
        this.plugin = plugin;
    }

    public void setBossBar(Player player, BossBar bar) {
        clearBossBar(player);
        activeBars.put(player.getUniqueId(), bar);
        player.showBossBar(bar);
    }

    public void clearBossBar(Player player) {
        BossBar bar = activeBars.remove(player.getUniqueId());
        if (bar != null) player.hideBossBar(bar);
    }

    public void setTask(Player player, String type, BukkitTask task) {
        clearTask(player, type);
        activeTasks.computeIfAbsent(player.getUniqueId(), k -> new ConcurrentHashMap<>()).put(type, task);
    }

    public void clearTask(Player player, String type) {
        Map<String, BukkitTask> playerTasks = activeTasks.get(player.getUniqueId());
        if (playerTasks != null) {
            BukkitTask task = playerTasks.remove(type);
            if (task != null) task.cancel();
        }
    }

    public boolean dismissAll(Player player) {
        boolean something = activeBars.containsKey(player.getUniqueId()) || activeTasks.containsKey(player.getUniqueId());
        clearBossBar(player);
        Map<String, BukkitTask> tasks = activeTasks.remove(player.getUniqueId());
        if (tasks != null) tasks.values().forEach(BukkitTask::cancel);
        player.sendActionBar(Component.empty());
        return something;
    }

    public void shutdown() {
        for (Map<String, BukkitTask> playerTasks : new ArrayList<>(activeTasks.values())) {
            for (BukkitTask task : new ArrayList<>(playerTasks.values())) {
                try {
                    task.cancel();
                } catch (Throwable ignored) {}
            }
        }
        activeTasks.clear();

        for (Map.Entry<UUID, BossBar> entry : new ArrayList<>(activeBars.entrySet())) {
            activeBars.remove(entry.getKey());
            Player p = plugin.getServer().getPlayer(entry.getKey());
            if (p != null) {
                try {
                    p.hideBossBar(entry.getValue());
                } catch (Throwable ignored) {}
            }
        }
        activeBars.clear();
    }
}