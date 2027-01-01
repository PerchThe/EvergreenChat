package ever.green.manager;

import ever.green.Chat;
import ever.green.util.FormatUtil;
import ever.green.warps.api.EvergreenWarpsAPI;
import ever.green.warps.api.events.EvergreenWarpCreateEvent;
import ever.green.warps.api.events.EvergreenWarpRemoveEvent;
import ever.green.warps.api.events.EvergreenWarpUpdateEvent;
import ever.green.warps.model.PlayerWarp;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Turns [/w <warp>] (and [/warp <warp>], [/pw <warp>]) references in chat & PMs into clickable
 * Evergreen warp links (supporting multiple per message), and pushes public warp chat completions
 * (<warpName>]) to online players so typing "[/w RW_" + Tab auto-fills into "[/w RW_...]".
 */
public class WarpChatLinkManager implements Listener {

    private static final Pattern WARP_LINK_PATTERN = Pattern.compile("(?i)\\[/(?:w|warp|pw)\\s+([^\\s\\[\\]]+)\\]");

    private final Chat plugin;
    private final Object completionsLock = new Object();
    private final Set<String> activeCompletions = new HashSet<>();
    private volatile EvergreenWarpsAPI cachedApi;
    private Listener warpEventBridge;

    public WarpChatLinkManager(Chat plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        tryAttachWarpsBridge();
        Bukkit.getScheduler().runTaskLater(plugin, this::syncAllCompletions, 20L);
    }

    private void tryAttachWarpsBridge() {
        if (warpEventBridge != null) return;
        if (!Bukkit.getPluginManager().isPluginEnabled("EvergreenWarps")) return;
        try {
            WarpEventBridge bridge = new WarpEventBridge();
            Bukkit.getPluginManager().registerEvents(bridge, plugin);
            this.warpEventBridge = bridge;
        } catch (Throwable ignored) {}
    }

    public void shutdown() {
        if (warpEventBridge != null) {
            HandlerList.unregisterAll(warpEventBridge);
            warpEventBridge = null;
        }
        HandlerList.unregisterAll(this);
        List<String> toRemove;
        synchronized (completionsLock) {
            toRemove = new ArrayList<>(activeCompletions);
            activeCompletions.clear();
        }
        if (!toRemove.isEmpty()) {
            for (Player online : Bukkit.getOnlinePlayers()) {
                try {
                    online.removeCustomChatCompletions(toRemove);
                } catch (Throwable ignored) {}
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPluginEnable(PluginEnableEvent event) {
        if ("EvergreenWarps".equals(event.getPlugin().getName())) {
            this.cachedApi = null;
            tryAttachWarpsBridge();
            Bukkit.getScheduler().runTaskLater(plugin, this::syncAllCompletions, 5L);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPluginDisable(PluginDisableEvent event) {
        if ("EvergreenWarps".equals(event.getPlugin().getName())) {
            this.cachedApi = null;
            if (warpEventBridge != null) {
                HandlerList.unregisterAll(warpEventBridge);
                warpEventBridge = null;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        List<String> snapshot;
        synchronized (completionsLock) {
            if (activeCompletions.isEmpty()) return;
            snapshot = new ArrayList<>(activeCompletions);
        }
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) return;
            try {
                player.addCustomChatCompletions(snapshot);
            } catch (Throwable ignored) {}
        }, 5L);
    }

    public void syncAllCompletions() {
        EvergreenWarpsAPI api = getApi();
        if (api == null) return;
        tryAttachWarpsBridge();

        Set<String> fresh = new HashSet<>();
        for (PlayerWarp w : api.getAllWarps()) {
            if (isLinkableWarp(w)) {
                fresh.add(toCompletionToken(w.getName()));
            }
        }

        List<String> added = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        synchronized (completionsLock) {
            for (String token : fresh) {
                if (!activeCompletions.contains(token)) added.add(token);
            }
            for (String token : activeCompletions) {
                if (!fresh.contains(token)) removed.add(token);
            }
            activeCompletions.clear();
            activeCompletions.addAll(fresh);
        }

        if (!added.isEmpty() || !removed.isEmpty()) {
            for (Player online : Bukkit.getOnlinePlayers()) {
                try {
                    if (!removed.isEmpty()) online.removeCustomChatCompletions(removed);
                    if (!added.isEmpty()) online.addCustomChatCompletions(added);
                } catch (Throwable ignored) {}
            }
        }
    }

    public Component applyWarpLinks(Component input) {
        if (input == null) return Component.empty();
        EvergreenWarpsAPI api = getApi();
        if (api == null) return input;

        return input.replaceText(TextReplacementConfig.builder()
                .match(WARP_LINK_PATTERN)
                .replacement((matchResult, builder) -> {
                    String rawName = matchResult.group(1);
                    Optional<PlayerWarp> opt = api.getWarp(rawName);
                    if (opt.isEmpty()) {
                        return builder;
                    }
                    PlayerWarp warp = opt.get();
                    if (!isLinkableWarp(warp)) {
                        return builder;
                    }
                    return buildWarpLinkComponent(warp);
                })
                .build());
    }

    private Component buildWarpLinkComponent(PlayerWarp warp) {
        String exactName = warp.getName();
        String owner = warp.getOwnerName() != null ? warp.getOwnerName() : "Unknown";
        String category = warp.getCategory() != null ? warp.getCategory().getDisplayName() : "Others";
        String desc = warp.getDescription();

        StringBuilder hover = new StringBuilder();
        hover.append("&#48ab76/w ").append(exactName);
        hover.append("<newline>&7Owner: &f").append(FormatUtil.escapeMiniMessage(owner));
        hover.append("<newline>&7Category: &#7db597").append(category);
        if (desc != null && !desc.isBlank()) {
            String cleanDesc = FormatUtil.escapeMiniMessage(FormatUtil.stripMagicCodes(desc.trim()));
            hover.append("<newline>&7").append(cleanDesc);
        }
        hover.append("<newline><newline>&#7db597Click here &fto warp to &#48ab76").append(exactName);

        return FormatUtil.format("&#48ab76[/w " + FormatUtil.escapeMiniMessage(exactName) + "]")
                .clickEvent(ClickEvent.runCommand("/w " + exactName))
                .hoverEvent(HoverEvent.showText(FormatUtil.format(hover.toString())));
    }

    private static boolean isLinkableWarp(PlayerWarp warp) {
        return warp != null && warp.getName() != null && !warp.getName().isBlank() && !warp.isLocked();
    }

    private static String toCompletionToken(String warpName) {
        return warpName + "]";
    }

    private EvergreenWarpsAPI getApi() {
        EvergreenWarpsAPI api = this.cachedApi;
        if (api != null) return api;
        if (!Bukkit.getPluginManager().isPluginEnabled("EvergreenWarps")) return null;
        try {
            api = Bukkit.getServicesManager().load(EvergreenWarpsAPI.class);
            this.cachedApi = api;
            return api;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void addSingleCompletion(String warpName) {
        String token = toCompletionToken(warpName);
        boolean inserted;
        synchronized (completionsLock) {
            inserted = activeCompletions.add(token);
        }
        if (inserted) {
            Collection<String> single = List.of(token);
            for (Player online : Bukkit.getOnlinePlayers()) {
                try {
                    online.addCustomChatCompletions(single);
                } catch (Throwable ignored) {}
            }
        }
    }

    private void removeSingleCompletion(String warpName) {
        String token = toCompletionToken(warpName);
        boolean removed;
        synchronized (completionsLock) {
            removed = activeCompletions.remove(token);
        }
        if (removed) {
            Collection<String> single = List.of(token);
            for (Player online : Bukkit.getOnlinePlayers()) {
                try {
                    online.removeCustomChatCompletions(single);
                } catch (Throwable ignored) {}
            }
        }
    }

    private final class WarpEventBridge implements Listener {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onWarpCreate(EvergreenWarpCreateEvent event) {
            PlayerWarp w = event.getWarp();
            if (isLinkableWarp(w)) {
                addSingleCompletion(w.getName());
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onWarpRemove(EvergreenWarpRemoveEvent event) {
            PlayerWarp w = event.getWarp();
            if (w != null && w.getName() != null) {
                removeSingleCompletion(w.getName());
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onWarpUpdate(EvergreenWarpUpdateEvent event) {
            syncAllCompletions();
        }
    }
}
