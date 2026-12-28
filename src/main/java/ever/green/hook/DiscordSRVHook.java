package ever.green.hook;

import ever.green.Chat;
import ever.green.util.FormatUtil;
import ever.green.util.SpriteUtil;
import github.scarsz.discordsrv.api.Subscribe;
import github.scarsz.discordsrv.api.events.DiscordGuildMessagePostProcessEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.UUID;

public class DiscordSRVHook {

    private final Chat plugin;
    private final boolean isEnabled;

    public DiscordSRVHook(Chat plugin) {
        this.plugin = plugin;
        this.isEnabled = Bukkit.getPluginManager().isPluginEnabled("DiscordSRV");

        if (this.isEnabled) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> github.scarsz.discordsrv.DiscordSRV.api.subscribe(this), 30L);
        }
    }

    public void unregister() {
        if (isEnabled) {
            try { github.scarsz.discordsrv.DiscordSRV.api.unsubscribe(this); } catch (Exception ignored) {}
        }
    }

    public void sendToDiscord(Player player, String channelName, boolean isGlobal, String message) {
        if (!isEnabled) return;
        String targetChannel = isGlobal ? "global" : channelName.toLowerCase();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                github.scarsz.discordsrv.DiscordSRV.getPlugin().processChatMessage(player, message, targetChannel, false);
            } catch (Exception ignored) {}
        });
    }

    public void sendPartyToDiscord(Player player, String message) {
        if (!isEnabled) return;
        String partyID = plugin.getConfig().getString("channels.party.discordID");
        if (partyID != null && !partyID.isBlank()) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    github.scarsz.discordsrv.DiscordSRV.getPlugin().processChatMessage(player, message, "party", false);
                } catch (Exception ignored) {}
            });
        }
    }

    @Subscribe
    public void onDiscordToMinecraftPostProcess(DiscordGuildMessagePostProcessEvent event) {
        if (event.getAuthor() != null && event.getAuthor().isBot()) return;

        String channelId = event.getChannel() != null ? event.getChannel().getId() : null;
        if (channelId == null) return;

        // 1. Identify your Global Channel
        String defaultGlobal = plugin.getConfig().getString("channels.defaultGlobal", "Global");
        String globalId = plugin.getConfig().getString("channels.list." + defaultGlobal + ".discordID");

        // 2. For the Global Channel, let DiscordSRV handle it normally so InteractiveChat can inject Map Images,
        //    UNLESS there are no attachments and the message contains a :item:/:username: sprite token.
        if (globalId != null && globalId.equals(channelId)) {
            boolean hasAttachments = event.getMessage() != null && !event.getMessage().getAttachments().isEmpty();
            String rawMsg = event.getMessage() != null ? event.getMessage().getContentDisplay() : "";
            if (hasAttachments || !SpriteUtil.containsSprite(rawMsg)) {
                return;
            }
            event.setCancelled(true);
            String fmt = plugin.getConfig().getString("channels.list." + defaultGlobal + ".fromDiscordFormat", "&#7289daDISCORD &8| &f{user}: &f{message}");
            String user = event.getMember() != null ? event.getMember().getEffectiveName() : "Discord";
            String perm = plugin.getConfig().getString("channels.list." + defaultGlobal + ".permission");

            Bukkit.getScheduler().runTask(plugin, () -> {
                Component built = buildDiscordComponent(fmt, user, rawMsg, true);
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (perm == null || perm.isBlank() || p.hasPermission(perm)) {
                        p.sendMessage(built);
                    }
                }
                Bukkit.getConsoleSender().sendMessage(built);
            });
            return;
        }

        // 3. Manually reconstruct messages for secondary channels (Staff, Local, etc)
        for (String ch : plugin.getChannelManager().getAvailableChannels()) {
            if (ch.equalsIgnoreCase(defaultGlobal)) continue;

            String cfgId = plugin.getConfig().getString("channels.list." + ch + ".discordID");
            if (cfgId == null || cfgId.isBlank() || !cfgId.equals(channelId)) continue;

            event.setCancelled(true);

            String fmt = plugin.getConfig().getString("channels.list." + ch + ".fromDiscordFormat", "&f{user}: &f{message}");
            String user = event.getMember() != null ? event.getMember().getEffectiveName() : "Discord";
            String msg = event.getMessage() != null ? event.getMessage().getContentDisplay() : "";
            String perm = plugin.getConfig().getString("channels.list." + ch + ".permission");

            Bukkit.getScheduler().runTask(plugin, () -> {
                Component built = buildDiscordComponent(fmt, user, msg, true);
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (perm == null || perm.isBlank() || p.hasPermission(perm)) {
                        p.sendMessage(built);
                    }
                }
                Bukkit.getConsoleSender().sendMessage(built);
            });
            return;
        }
    }

    /**
     * Safely formats a Discord -> Minecraft message so neither Discord nicknames nor messages
     * can inject MiniMessage tags, PAPI placeholders, legacy color/magic codes, or internal tokens.
     */
    private Component buildDiscordComponent(String fmt, String rawUser, String rawMsg, boolean applyEmojis) {
        String userToken = "⟦DISC_USER_" + UUID.randomUUID() + "⟧";
        String msgToken = "⟦DISC_MSG_" + UUID.randomUUID() + "⟧";

        String safeUser = FormatUtil.stripInternalTokens(rawUser != null ? rawUser : "Discord");
        String safeMsg = FormatUtil.stripInternalTokens(FormatUtil.stripMagicCodes(rawMsg != null ? rawMsg : ""));

        String template = fmt.replace("{user}", userToken).replace("{message}", msgToken);
        Component base = FormatUtil.format(template);

        // Insert Discord nickname strictly as literal plain text (no MiniMessage, no legacy &, no PAPI, no sprites)
        base = base.replaceText(TextReplacementConfig.builder()
                .matchLiteral(userToken)
                .replacement(Component.text(safeUser))
                .build());

        // Build message component with MiniMessage escaped, then safely apply emojis & sprites (URL-safe & vanish-safe)
        Component msgComp = Component.text(safeMsg);
        if (applyEmojis && plugin.getEmojiManager() != null) {
            msgComp = plugin.getEmojiManager().applyEmojis(msgComp, true);
        }
        msgComp = SpriteUtil.applySprites(msgComp, 6);

        return base.replaceText(TextReplacementConfig.builder()
                .matchLiteral(msgToken)
                .replacement(msgComp)
                .build());
    }
}