package ever.green.listener;

import com.earth2me.essentials.Essentials;
import com.earth2me.essentials.User;
import com.earth2me.essentials.messaging.IMessageRecipient;
import ever.green.Chat;
import ever.green.util.FormatUtil;
import ever.green.util.SpriteUtil;
import net.ess3.api.events.PrivateMessagePreSendEvent;
import net.ess3.api.events.PrivateMessageSentEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.util.regex.Pattern;

/**
 * Renders EvergreenChat emojis (with colors + hover) AND Minecraft 26.x Adventure sprites
 * (:bee:, :egg:, :diamond:, :Dypel:, :head:Name:, etc.) inside EssentialsX /msg & /r private messages.
 *
 * Only intercepts messages that actually contain an emoji or sprite token so plain PMs stay 100% native EssentialsX.
 */
public class PrivateMessageListener implements Listener {

    private static final Pattern URL_PATTERN = Pattern.compile(
            "(?i)\\b(?:https?://|www\\.)[-a-zA-Z0-9+&@#/%?=~_|!:,.;]*[-a-zA-Z0-9+&@#/%=~_|]"
    );

    private final Chat plugin;

    public PrivateMessageListener(Chat plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPrivateMessage(PrivateMessagePreSendEvent event) {
        String rawMessage = event.getMessage();
        if (rawMessage == null || rawMessage.isEmpty()) return;

        // Build formatted message component and test whether any emoji or sprite actually matched
        String cleanMessage = FormatUtil.stripInternalTokens(FormatUtil.stripMagicCodes(rawMessage));
        String safeMessage = FormatUtil.escapeMiniMessage(cleanMessage);
        Component baseComp = FormatUtil.format(safeMessage);

        Component renderedComp = baseComp;
        if (plugin.getWarpChatLinkManager() != null) {
            renderedComp = plugin.getWarpChatLinkManager().applyWarpLinks(renderedComp);
        }
        if (plugin.getEmojiManager() != null) {
            renderedComp = plugin.getEmojiManager().applyEmojis(renderedComp, true);
        }
        renderedComp = SpriteUtil.applySprites(renderedComp, 6);

        // If nothing changed (no warp links, no emojis, and no sprites), let EssentialsX handle it completely natively
        if (renderedComp.equals(baseComp)) {
            return;
        }

        Plugin essPlugin = Bukkit.getPluginManager().getPlugin("Essentials");
        if (!(essPlugin instanceof Essentials ess)) return;

        IMessageRecipient senderRec = event.getSender();
        IMessageRecipient targetRec = event.getRecipient();
        if (senderRec == null || targetRec == null) return;

        // Apply clickable URLs & warp links BEFORE emojis/sprites so links aren't broken by emoji tokens
        String linkColor = plugin.getMessagesConfig().getString("link_color", "&#48ab76");
        Component msgComp = baseComp.replaceText(TextReplacementConfig.builder()
                .match(URL_PATTERN)
                .replacement((matchResult, builder) -> {
                    String rawUrl = matchResult.group();
                    String clickableUrl = rawUrl.toLowerCase().startsWith("http") ? rawUrl : "https://" + rawUrl;
                    return FormatUtil.format(linkColor + rawUrl)
                            .clickEvent(ClickEvent.openUrl(clickableUrl))
                            .hoverEvent(HoverEvent.showText(FormatUtil.format("&7Click to visit: &f" + clickableUrl)));
                }).build());
        if (plugin.getWarpChatLinkManager() != null) {
            msgComp = plugin.getWarpChatLinkManager().applyWarpLinks(msgComp);
        }
        if (plugin.getEmojiManager() != null) {
            msgComp = plugin.getEmojiManager().applyEmojis(msgComp, true);
        }
        msgComp = SpriteUtil.applySprites(msgComp, 6);

        // Resolve Essentials User wrappers (null when console)
        User senderUser = (senderRec instanceof User u) ? u : null;
        User recipientUser = (targetRec instanceof User u) ? u : null;

        // Replicate EssentialsX reachability / msgtoggle / ignore / AFK semantics identically
        if (!targetRec.isReachable()) {
            return; // Let EssentialsX print its native unreachable message
        }
        if (recipientUser != null) {
            if (recipientUser.isIgnoreMsg() && senderUser != null && !senderUser.isAuthorized("essentials.msgtoggle.bypass")) {
                return; // Let EssentialsX print its native msgIgnore message
            }
            if (senderUser != null && recipientUser.isIgnoredPlayer(senderUser)) {
                return; // Let EssentialsX handle ignored sender silently
            }
        }

        event.setCancelled(true);

        String senderDisplay = senderRec.getDisplayName() != null ? senderRec.getDisplayName() : senderRec.getName();
        String recipientDisplay = targetRec.getDisplayName() != null ? targetRec.getDisplayName() : targetRec.getName();

        // Exact Evergreen Essentials/messages/messages_en.properties msgFormat:
        // <#FCD557>PM <dark_gray>| <gray>[<#FCD557>{0} <white>» <#FCD557>{1}<gray>] <#FCD557>{2}
        Component toSender = buildPmComponent("<gray>me", senderSafeName(recipientDisplay), msgComp);
        Component toRecipient = buildPmComponent(senderSafeName(senderDisplay), "<gray>me", msgComp);

        // AFK notice to sender if recipient is AFK
        IMessageRecipient.MessageResponse response = IMessageRecipient.MessageResponse.SUCCESS;
        if (recipientUser != null && recipientUser.isAfk()) {
            response = IMessageRecipient.MessageResponse.SUCCESS_BUT_AFK;
            String afkMsg = recipientUser.getAfkMessage();
            Component afkNotice = (afkMsg != null && !afkMsg.isEmpty())
                    ? FormatUtil.format("&7" + recipientDisplay + " &7is AFK: &f" + afkMsg)
                    : FormatUtil.format("&7" + recipientDisplay + " &7is currently AFK.");
            sendToRecipient(senderRec, afkNotice);
        }

        sendToRecipient(recipientUser != null ? recipientUser : targetRec, toRecipient);
        sendToRecipient(senderUser != null ? senderUser : senderRec, toSender);

        // Update /r reply targets on both sides
        try {
            senderRec.setReplyRecipient(targetRec);
            targetRec.setReplyRecipient(senderRec);
        } catch (Throwable ignored) {}

        // SocialSpy (exact Evergreen socialSpyMsgFormat)
        if (ess.getSettings().isSocialSpyMessages()
                && senderUser != null && !senderUser.isAuthorized("essentials.chat.spy.exempt")
                && recipientUser != null && !recipientUser.isAuthorized("essentials.chat.spy.exempt")) {
            String ssSender = senderDisplay;
            String ssRecipient = recipientDisplay;
            Component spyComp = buildSocialSpyComponent(senderSafeName(ssSender), senderSafeName(ssRecipient), msgComp);
            for (User onlineUser : ess.getOnlineUsers()) {
                if (onlineUser.isSocialSpyEnabled()
                        && !onlineUser.equals(senderUser)
                        && !onlineUser.equals(recipientUser)) {
                    Player spyPlayer = onlineUser.getBase();
                    if (spyPlayer != null && spyPlayer.isOnline()) {
                        spyPlayer.sendMessage(spyComp);
                    }
                }
            }
        }

        Bukkit.getPluginManager().callEvent(new PrivateMessageSentEvent(senderRec, targetRec, rawMessage, response));
    }

    private Component buildPmComponent(String fromMarkup, String toMarkup, Component msgComp) {
        String sentinel = "⟦EGPM_MSG⟧";
        String template = "<#FCD557>PM <dark_gray>| </dark_gray><gray>[</gray><#FCD557>" + fromMarkup
                + "<gray> </gray><white>» </white><#FCD557>" + toMarkup
                + "<gray>] </gray><#FCD557>" + sentinel;
        Component base = FormatUtil.format(template);
        return base.replaceText(TextReplacementConfig.builder()
                .matchLiteral(sentinel)
                .replacement(msgComp)
                .build());
    }

    private Component buildSocialSpyComponent(String fromMarkup, String toMarkup, Component msgComp) {
        String sentinel = "⟦EGPM_SS⟧";
        String template = "<#7db597><bold>S </bold><dark_gray>|</dark_gray> <#7db597>(</#7db597><#48ab76>" + fromMarkup
                + "<gray> </gray><dark_gray>» </dark_gray><#48ab76>" + toMarkup
                + "<#7db597>) </#7db597><#E5E5E5>" + sentinel;
        Component base = FormatUtil.format(template);
        return base.replaceText(TextReplacementConfig.builder()
                .matchLiteral(sentinel)
                .replacement(msgComp)
                .build());
    }

    private static String senderSafeName(String name) {
        if (name == null) return "";
        return FormatUtil.stripInternalTokens(name);
    }

    private static void sendToRecipient(IMessageRecipient rec, Component comp) {
        if (rec instanceof User u && u.getBase() != null) {
            u.getBase().sendMessage(comp);
        } else if (rec instanceof Player p) {
            p.sendMessage(comp);
        } else {
            Bukkit.getConsoleSender().sendMessage(comp);
        }
    }
}
