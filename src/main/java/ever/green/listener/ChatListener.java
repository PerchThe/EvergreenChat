package ever.green.listener;

import ever.green.Chat;
import ever.green.util.FormatUtil;
import ever.green.util.SpriteUtil;
import me.ryanhamshire.GriefPrevention.GriefPrevention;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ChatListener implements Listener {

    private final Chat plugin;
    private static final Pattern PTAG_TOKEN = Pattern.compile("⟦PTAG:([^⟧]+)⟧");
    private static final Pattern URL_PATTERN = Pattern.compile("(?i)\\b(?:https?://|www\\.)[-a-zA-Z0-9+&@#/%?=~_|!:,.;]*[-a-zA-Z0-9+&@#/%=~_|]");

    private final Map<UUID, Integer> localWarningCounter = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> partyWarningCounter = new ConcurrentHashMap<>();

    public ChatListener(Chat plugin) {
        this.plugin = plugin;
    }

    public void clearPlayerState(UUID uuid) {
        localWarningCounter.remove(uuid);
        partyWarningCounter.remove(uuid);
        if (plugin.getChatTriggerManager() != null) {
            plugin.getChatTriggerManager().clearPlayer(uuid);
        }
    }

    private void sendMsg(Player player, String key, String fallback, String... replacements) {
        if (plugin.getMessagesConfig() == null) {
            player.sendMessage(FormatUtil.format(fallback.replace("{prefix}", "")));
            return;
        }

        String prefix = plugin.getMessagesConfig().getString("prefix", "");
        String msg = plugin.getMessagesConfig().getString(key, fallback);
        msg = msg.replace("{prefix}", prefix);

        for (int i = 0; i < replacements.length; i += 2) {
            if (i + 1 < replacements.length) {
                msg = msg.replace(replacements[i], replacements[i + 1]);
            }
        }
        player.sendMessage(FormatUtil.format(msg));
    }

    private boolean shouldSendWarning(Player player, Map<UUID, Integer> counterMap) {
        UUID uuid = player.getUniqueId();
        int count = counterMap.merge(uuid, 1, Integer::sum);
        return count % 50 == 1;
    }

    private Plugin getTagsPlugin() {
        Plugin tags = Bukkit.getPluginManager().getPlugin("EvergreenTags");
        if (tags != null && tags.isEnabled()) return tags;
        tags = Bukkit.getPluginManager().getPlugin("PerchTags");
        return (tags != null && tags.isEnabled()) ? tags : null;
    }

    private boolean isCapturingTags(Player player) {
        try {
            Plugin tags = getTagsPlugin();
            if (tags == null) return false;
            Method getAdd = tags.getClass().getMethod("getAddTagCommand");
            Object addCmd = getAdd.invoke(tags);
            if (addCmd == null) return false;
            Method isCap = addCmd.getClass().getMethod("isCapturing", Player.class);
            return Boolean.TRUE.equals(isCap.invoke(addCmd, player));
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean isEssentialsMuted(Player player) {
        try {
            Plugin ess = Bukkit.getPluginManager().getPlugin("Essentials");
            if (ess == null || !ess.isEnabled()) return false;
            Object user = ess.getClass().getMethod("getUser", Player.class).invoke(ess, player);
            if (user == null) return false;
            Object muted = user.getClass().getMethod("isMuted").invoke(user);
            return Boolean.TRUE.equals(muted);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean isLiteBansPresent() {
        Plugin lb = Bukkit.getPluginManager().getPlugin("LiteBans");
        return lb != null && lb.isEnabled();
    }

    private boolean isLiteBansMutedAsync(UUID uuid, String ip) {
        try {
            Class<?> dbClass = Class.forName("litebans.api.Database");
            Object db = dbClass.getMethod("get").invoke(null);
            if (db == null) return false;
            Object res = dbClass.getMethod("isPlayerMuted", UUID.class, String.class).invoke(db, uuid, ip);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private Component resolvePerchTag(String uniqueId) {
        try {
            Plugin pl = getTagsPlugin();
            if (pl == null) return Component.empty();
            Method m = pl.getClass().getMethod("getTagComponentById", String.class);
            Object out = m.invoke(pl, uniqueId);
            if (out instanceof Component c) return c;
        } catch (Throwable ignored) {}
        return Component.empty();
    }

    private Component buildFinalComponent(Player player, String template, String rawMessage) {
        return buildFinalComponent(player, template, rawMessage, null);
    }

    private Component buildFinalComponent(Player player, String template, String rawMessage, String partyNameOverride) {
        String nickToken = "⟦PLAYER_NICKNAME⟧";
        String userToken = "⟦USERNAME⟧";
        String displayToken = "⟦PLAYER⟧";
        String msgToken = "⟦CHAT_MSG_" + UUID.randomUUID() + "⟧";
        String partyToken = partyNameOverride != null ? "⟦PARTY_NAME_" + UUID.randomUUID() + "⟧" : null;

        String secureTemplate = template.replace("{playernickname}", nickToken)
                .replace("<playernickname>", nickToken)
                .replace("%playernickname%", nickToken)
                .replace("{username}", userToken)
                .replace("<username>", userToken)
                .replace("%username%", userToken)
                .replace("{player}", displayToken)
                .replace("<player>", displayToken)
                .replace("%player%", displayToken)
                .replace("{message}", msgToken);

        if (partyToken != null) {
            secureTemplate = secureTemplate.replace("{party-name}", partyToken);
        }

        // Run PlaceholderAPI ONLY on the trusted config template — NEVER on player chat or party names
        String processedTemplate = FormatUtil.setPlaceholders(player, secureTemplate);

        Component comp = FormatUtil.format(processedTemplate);

        Component hoverComp = null;
        if (plugin.getConfig().getBoolean("chat_hover.enabled", false)) {
            List<String> hoverLines = plugin.getConfig().getStringList("chat_hover.text");
            if (!hoverLines.isEmpty()) {
                String hoverString = String.join("<newline>", hoverLines);
                hoverString = FormatUtil.setPlaceholders(player, hoverString);
                hoverComp = FormatUtil.format(hoverString);
            }
        }

        if (processedTemplate.contains(nickToken)) {
            String visibleName = FormatUtil.setPlaceholders(player, "%essentials_nickname%");
            if (visibleName == null || visibleName.isEmpty()) visibleName = player.getName();
            Component playerNameComp = FormatUtil.format(visibleName);
            if (hoverComp != null) playerNameComp = playerNameComp.hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(hoverComp));
            comp = comp.replaceText(TextReplacementConfig.builder().matchLiteral(nickToken).replacement(playerNameComp).build());
        }

        if (processedTemplate.contains(userToken)) {
            Component userNameComp = FormatUtil.format(player.getName());
            if (hoverComp != null) userNameComp = userNameComp.hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(hoverComp));
            comp = comp.replaceText(TextReplacementConfig.builder().matchLiteral(userToken).replacement(userNameComp).build());
        }

        if (processedTemplate.contains(displayToken)) {
            Component displayNameComp = FormatUtil.format(player.getDisplayName());
            if (hoverComp != null) displayNameComp = displayNameComp.hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(hoverComp));
            comp = comp.replaceText(TextReplacementConfig.builder().matchLiteral(displayToken).replacement(displayNameComp).build());
        }

        if (partyToken != null) {
            String safeParty = FormatUtil.stripInternalTokens(partyNameOverride);
            comp = comp.replaceText(TextReplacementConfig.builder()
                    .matchLiteral(partyToken)
                    .replacement(Component.text(safeParty))
                    .build());
        }

        // Resolve PTAG tokens ONLY from the trusted template BEFORE inserting player message
        Matcher m = PTAG_TOKEN.matcher(processedTemplate);
        if (m.find()) {
            m.reset();
            while (m.find()) {
                String full = m.group(0);
                String id = m.group(1);
                Component tagComp = resolvePerchTag(id);
                comp = comp.replaceText(TextReplacementConfig.builder()
                        .matchLiteral(full).replacement(tagComp).build());
            }
        }

        // Strip internal sentinel tokens and &k from player chat input BEFORE formatting
        String cleanMessage = FormatUtil.stripInternalTokens(FormatUtil.stripMagicCodes(rawMessage));
        String safeMessage = FormatUtil.escapeMiniMessage(cleanMessage);
        Component messageComp = FormatUtil.format(safeMessage);

        // Turn URLs into clickable links BEFORE emojis & sprites so URLs are never corrupted
        String linkColor = plugin.getMessagesConfig().getString("link_color", "&#48ab76");
        messageComp = messageComp.replaceText(TextReplacementConfig.builder()
                .match(URL_PATTERN)
                .replacement((matchResult, builder) -> {
                    String rawUrl = matchResult.group();
                    String clickableUrl = rawUrl.toLowerCase().startsWith("http") ? rawUrl : "https://" + rawUrl;

                    return FormatUtil.format(linkColor + rawUrl)
                            .clickEvent(net.kyori.adventure.text.event.ClickEvent.openUrl(clickableUrl))
                            .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(FormatUtil.format("&7Click to visit: &f" + clickableUrl)));
                }).build());

        // Turn [/w <warp>] links into clickable Evergreen warp links BEFORE emojis & sprites
        if (plugin.getWarpChatLinkManager() != null) {
            messageComp = plugin.getWarpChatLinkManager().applyWarpLinks(messageComp);
        }

        if (plugin.getEmojiManager() != null) {
            messageComp = plugin.getEmojiManager().applyEmojis(messageComp, true);
        }

        comp = comp.replaceText(TextReplacementConfig.builder()
                .matchLiteral(msgToken)
                .replacement(messageComp)
                .build());

        comp = SpriteUtil.applySprites(comp, 6);
        return comp;
    }

    // Changing this to HIGHEST is the magic key. It allows InteractiveChat to read the command
    // and cache the [i] before we intercept and cancel the event!
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChannelCommand(PlayerCommandPreprocessEvent event) {
        String message = event.getMessage();
        String[] args = message.split(" ");
        if (args.length == 0 || args[0].length() < 2) return;
        String cmd = args[0].substring(1).toLowerCase();

        List<String> partyCmds = plugin.getConfig().getStringList("channels.party.commands");
        if (partyCmds != null && partyCmds.contains(cmd)) {
            event.setCancelled(true);
            handleCommandRouting(event.getPlayer(), "party", args, message);
            return;
        }

        if (plugin.getConfig().getConfigurationSection("channels.list") != null) {
            for (String channel : plugin.getConfig().getConfigurationSection("channels.list").getKeys(false)) {
                List<String> channelCmds = plugin.getConfig().getStringList("channels.list." + channel + ".commands");
                if (channelCmds != null && channelCmds.contains(cmd)) {
                    event.setCancelled(true);
                    handleCommandRouting(event.getPlayer(), channel, args, message);
                    return;
                }
            }
        }
    }

    private void handleCommandRouting(Player player, String targetChannel, String[] args, String fullMessage) {
        if (targetChannel.equalsIgnoreCase("party")) {
            String partyName = null;
            try {
                if (Bukkit.getPluginManager().isPluginEnabled("mcMMO")) {
                    partyName = com.gmail.nossr50.api.PartyAPI.getPartyName(player);
                }
            } catch (Throwable ignored) {}

            if (partyName == null || partyName.isEmpty()) {
                sendMsg(player, "notInParty", "{prefix}You are not in a party");
                return;
            }
        } else {
            String perm = plugin.getConfig().getString("channels.list." + targetChannel + ".permission");
            if (perm != null && !perm.isBlank() && !player.hasPermission(perm)) {
                sendMsg(player, "noPerm", "{prefix}No Permission");
                return;
            }
        }

        if (args.length > 1) {
            String chatMsg = fullMessage.substring(args[0].length() + 1);
            if (chatMsg.trim().isEmpty()) {
                plugin.getChannelManager().setChannel(player, targetChannel);
                String displayChannel = targetChannel.equalsIgnoreCase("party") ? "Party" : targetChannel;
                sendMsg(player, "switchedChannel", "{prefix}Channel set to &f{channel-name}", "{channel-name}", displayChannel);
                return;
            }
            dispatchChannelMessage(player, chatMsg, targetChannel);
        } else {
            plugin.getChannelManager().setChannel(player, targetChannel);

            String displayChannel = targetChannel.equalsIgnoreCase("party") ? "Party" : targetChannel;
            sendMsg(player, "switchedChannel", "{prefix}Channel set to &f{channel-name}", "{channel-name}", displayChannel);
        }
    }

    /**
     * Unified entry point for command-based channel messages (/g <msg>, /ech <ch> <msg>, /p <msg>, etc.).
     * Enforces the same tag-capture, &k stripping, and mute checks as normal chat.
     */
    public void dispatchChannelMessage(Player player, String rawMessage, String targetChannel) {
        if (isCapturingTags(player)) {
            return;
        }

        if (isEssentialsMuted(player)) {
            sendMsg(player, "muted", "{prefix}&cYou are muted and cannot chat.");
            return;
        }

        String cleanedMessage = FormatUtil.stripMagicCodes(rawMessage);

        if (isLiteBansPresent()) {
            UUID uuid = player.getUniqueId();
            InetSocketAddress addr = player.getAddress();
            String ip = (addr != null && addr.getAddress() != null) ? addr.getAddress().getHostAddress() : null;
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                boolean muted = isLiteBansMutedAsync(uuid, ip);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) return;
                    if (muted) {
                        sendMsg(player, "muted", "{prefix}&cYou are muted and cannot chat.");
                        return;
                    }
                    processChat(player, cleanedMessage, targetChannel);
                });
            });
            return;
        }

        if (Bukkit.isPrimaryThread()) {
            processChat(player, cleanedMessage, targetChannel);
        } else {
            Bukkit.getScheduler().runTask(plugin, () -> processChat(player, cleanedMessage, targetChannel));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        if (isCapturingTags(player)) {
            event.setCancelled(true);
            return;
        }

        event.setCancelled(true);
        String rawMessage = FormatUtil.stripMagicCodes(event.getMessage());
        String currentChannel = plugin.getChannelManager().getChannel(player);

        // Dispatch to main thread so Bukkit/PAPI/GP/mcMMO/Tags/Essentials calls are 100% thread-safe
        // while keeping Paper's AsyncPlayerChatEvent non-blocking.
        Bukkit.getScheduler().runTask(plugin, () -> processChat(player, rawMessage, currentChannel));
    }

    public void processChat(Player player, String rawMessage, String channelName) {
        if (player == null || !player.isOnline()) return;

        // Ensure processChat always executes on the primary server thread for Bukkit/PAPI/GP/mcMMO safety
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getScheduler().runTask(plugin, () -> processChat(player, rawMessage, channelName));
            return;
        }

        // Release any pending welcome/join broadcast right above their first chat message
        if (plugin.getConnectionListener() != null) {
            plugin.getConnectionListener().verifyPendingJoin(player);
        }

        String sanitizedMessage = FormatUtil.stripInternalTokens(FormatUtil.stripMagicCodes(rawMessage));

        if (channelName.equalsIgnoreCase("party")) {
            handlePartyChat(player, sanitizedMessage);
            return;
        }

        String defaultGlobal = plugin.getConfig().getString("channels.defaultGlobal", "Global");
        String effectiveChannel = channelName;
        String path = "channels.list." + effectiveChannel;
        String permission = plugin.getConfig().getString(path + ".permission");
        boolean channelExists = plugin.getConfig().getConfigurationSection(path) != null;

        // Re-verify the sender STILL has permission to speak in this channel.
        // If demoted (e.g. lost staffchat), immediately switch them back to Global and strip Staff/Discord access.
        if (!channelExists || (permission != null && !permission.isBlank() && !player.hasPermission(permission))) {
            if (!effectiveChannel.equalsIgnoreCase(defaultGlobal)) {
                plugin.getChannelManager().setChannel(player, defaultGlobal);
                effectiveChannel = defaultGlobal;
                path = "channels.list." + effectiveChannel;
                permission = plugin.getConfig().getString(path + ".permission");
                if (permission != null && !permission.isBlank() && !player.hasPermission(permission)) {
                    sendMsg(player, "noPerm", "{prefix}No Permission");
                    return;
                }
            } else {
                sendMsg(player, "noPerm", "{prefix}No Permission");
                return;
            }
        }

        String format = plugin.getConfig().getString(path + ".messageFormat", "{playernickname}: {message}");
        String prefix = plugin.getConfig().getString(path + ".prefix", "");
        boolean isGlobal = effectiveChannel.equalsIgnoreCase(defaultGlobal);

        String template = format.replace("{channel-prefix}", prefix);
        Component finalComponent = buildFinalComponent(player, template, sanitizedMessage);

        if (plugin.getDiscordHook() != null) {
            plugin.getDiscordHook().sendToDiscord(player, effectiveChannel, isGlobal, sanitizedMessage);
        }

        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        UUID senderUUID = player.getUniqueId();
        boolean gpEnabled = Bukkit.getPluginManager().isPluginEnabled("GriefPrevention");

        if (isGlobal) {
            for (Player p : online) {
                if (permission != null && !permission.isBlank() && !p.hasPermission(permission)) continue;
                if (gpEnabled && GriefPrevention.instance.dataStore.getPlayerData(p.getUniqueId()).ignoredPlayers.containsKey(senderUUID)) continue;
                p.sendMessage(finalComponent);
            }
            Bukkit.getConsoleSender().sendMessage(finalComponent);
            if (plugin.getChatTriggerManager() != null) {
                plugin.getChatTriggerManager().checkAndRespond(player, sanitizedMessage, effectiveChannel);
            }
            return;
        }

        boolean enableDistance = plugin.getConfig().getBoolean(path + ".enableDistanceMessage", false);
        double distance = plugin.getConfig().getDouble(path + ".distanceMessage", 250);
        boolean sendRegardless = plugin.getConfig().getBoolean(path + ".sendRegardlessOfCurrentChannel", false);
        String spyPerm = plugin.getConfig().getString(path + ".spyPermission");
        boolean someoneHeard = false;

        for (Player p : online) {
            if (plugin.getChannelManager().isSpying(p, effectiveChannel)) {
                if (spyPerm == null || spyPerm.isBlank() || p.hasPermission(spyPerm)) {
                    p.sendMessage(finalComponent);
                    continue;
                }
            }
            if (permission != null && !permission.isBlank() && !p.hasPermission(permission)) continue;
            boolean inSameChannel = sendRegardless || effectiveChannel.equalsIgnoreCase(plugin.getChannelManager().getChannel(p));
            if (!inSameChannel) continue;

            if (enableDistance) {
                if (!p.getWorld().equals(player.getWorld()) || p.getLocation().distance(player.getLocation()) > distance) continue;
            }

            p.sendMessage(finalComponent);
            if (!p.equals(player)) someoneHeard = true;
        }

        Bukkit.getConsoleSender().sendMessage(finalComponent);

        if (plugin.getChatTriggerManager() != null) {
            plugin.getChatTriggerManager().checkAndRespond(player, sanitizedMessage, effectiveChannel);
        }

        if (enableDistance && !someoneHeard && shouldSendWarning(player, localWarningCounter)) {
            sendMsg(player, "noOneNearby", "{prefix}&cNo one is nearby to hear your message.");
        }
    }

    private void handlePartyChat(Player player, String message) {
        String partyName = null;

        try {
            if (Bukkit.getPluginManager().isPluginEnabled("mcMMO")) {
                partyName = com.gmail.nossr50.api.PartyAPI.getPartyName(player);
            }
        } catch (Throwable ignored) {}

        if (partyName == null || partyName.isEmpty()) {
            sendMsg(player, "notInParty", "{prefix}You are not in a party");
            return;
        }

        String format = plugin.getConfig().getString("channels.party.format", "{party-name} {playernickname}: {message}");

        Component finalComponent = buildFinalComponent(player, format, message, partyName);
        boolean someoneHeard = false;

        try {
            if (Bukkit.getPluginManager().isPluginEnabled("mcMMO")) {
                for (Player member : com.gmail.nossr50.api.PartyAPI.getOnlineMembers(player)) {
                    member.sendMessage(finalComponent);
                    if (!member.equals(player)) someoneHeard = true;
                }
            }
        } catch (Throwable ignored) {}

        if (plugin.getDiscordHook() != null) {
            plugin.getDiscordHook().sendPartyToDiscord(player, message);
        }

        if (!someoneHeard && shouldSendWarning(player, partyWarningCounter)) {
            sendMsg(player, "noPartyMemberOnline", "{prefix}&cNo party member is online to see your message.");
        }
    }
}