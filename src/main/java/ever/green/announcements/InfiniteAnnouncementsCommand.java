package ever.green.announcements;

import ever.green.Chat;
import ever.green.util.FormatUtil;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 1:1 /infiniteannouncements (/ia) command inside EvergreenChat.
 */
public class InfiniteAnnouncementsCommand implements TabExecutor {

    private final Chat plugin;
    private final AutoAnnouncementManager manager;

    public InfiniteAnnouncementsCommand(Chat plugin, AutoAnnouncementManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    private void sendLang(CommandSender sender, String key, String def, String... replaceKv) {
        String raw = manager.getLang(key, def);
        if (raw == null || raw.isEmpty()) return;
        String prefix = manager.getLang("messages.prefix", "");
        String msg = prefix + raw;
        for (int i = 0; i < replaceKv.length - 1; i += 2) {
            msg = msg.replace(replaceKv[i], replaceKv[i + 1]);
        }
        sender.sendMessage(FormatUtil.format(msg));
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length == 0) {
            sender.sendMessage(FormatUtil.format("&8» &#48ab76EvergreenChat Announcements &7— /ia <toggle|reload|send|list>"));
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "toggle" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("Players only.");
                    return true;
                }
                if (!player.hasPermission("infinite.announcements.toggle") && !player.hasPermission("infinite.announcements.admin")) {
                    sendLang(player, "command.no-permission", "&cYou do not have permission to do that.");
                    return true;
                }
                if (args.length < 2) {
                    sendLang(player, "messages.invalid-usage", "&cInvalid usage! &7Command: &e%command%",
                            "%command%", "/ia toggle <announcement|sound>");
                    return true;
                }
                switch (args[1].toLowerCase(Locale.ROOT)) {
                    case "announcement" -> {
                        boolean nowMuted = manager.toggleAnnouncement(player.getUniqueId());
                        if (nowMuted) {
                            sendLang(player, "command.toggle-off", "");
                        } else {
                            sendLang(player, "command.toggle-on", "");
                        }
                    }
                    case "sound" -> {
                        boolean nowMuted = manager.toggleSound(player.getUniqueId());
                        if (nowMuted) {
                            sendLang(player, "command.toggle-sound-off", "");
                        } else {
                            sendLang(player, "command.toggle-sound-on", "");
                        }
                    }
                    default -> sendLang(player, "messages.invalid-usage", "&cInvalid usage! &7Command: &e%command%",
                            "%command%", "/ia toggle <announcement|sound>");
                }
                return true;
            }
            case "reload" -> {
                if (!sender.hasPermission("infinite.announcements.reload")
                        && !sender.hasPermission("infinite.announcements.admin")
                        && !sender.hasPermission("evergreen.chat.admin")) {
                    sendLang(sender, "command.no-permission", "&cYou do not have permission to do that.");
                    return true;
                }
                manager.reload();
                sendLang(sender, "command.reload", "&aAnnouncements reloaded.");
                return true;
            }
            case "send" -> {
                if (!sender.hasPermission("infinite.announcements.send")
                        && !sender.hasPermission("infinite.announcements.admin")
                        && !sender.hasPermission("evergreen.chat.admin")) {
                    sendLang(sender, "command.no-permission", "&cYou do not have permission to do that.");
                    return true;
                }
                if (args.length < 2) {
                    sendLang(sender, "messages.invalid-usage", "&cInvalid usage! &7Command: &e%command%",
                            "%command%", "/ia send <id> [player]");
                    return true;
                }
                var opt = manager.findById(args[1]);
                if (opt.isEmpty()) {
                    sender.sendMessage(FormatUtil.format("&cAnnouncement not found: &e" + args[1]));
                    return true;
                }
                if (args.length >= 3) {
                    Player target = Bukkit.getPlayer(args[2]);
                    if (target == null) {
                        sendLang(sender, "messages.player-not-found", "&cPlayer &e%player% &cnot found.", "%player%", args[2]);
                        return true;
                    }
                    manager.sendToPlayer(target, opt.get());
                } else {
                    manager.broadcast(opt.get());
                }
                return true;
            }
            case "list" -> {
                if (!sender.hasPermission("infinite.announcements.admin") && !sender.hasPermission("evergreen.chat.admin")) {
                    sendLang(sender, "command.no-permission", "&cYou do not have permission to do that.");
                    return true;
                }
                String ids = manager.getAnnouncements().stream().map(AutoAnnouncementManager.AnnouncementEntry::id).collect(Collectors.joining(", "));
                sender.sendMessage(FormatUtil.format("&8» &#48ab76Announcements (&f" + manager.getAnnouncements().size() + "&#48ab76): &7" + ids));
                return true;
            }
            default -> {
                sendLang(sender, "messages.invalid-usage", "&cInvalid usage! &7Command: &e%command%",
                        "%command%", "/ia <toggle|reload|send|list>");
                return true;
            }
        }
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            List<String> subs = new ArrayList<>();
            subs.add("toggle");
            if (sender.hasPermission("infinite.announcements.reload") || sender.hasPermission("evergreen.chat.admin")) subs.add("reload");
            if (sender.hasPermission("infinite.announcements.send") || sender.hasPermission("evergreen.chat.admin")) subs.add("send");
            if (sender.hasPermission("infinite.announcements.admin") || sender.hasPermission("evergreen.chat.admin")) subs.add("list");
            String p = args[0].toLowerCase(Locale.ROOT);
            return subs.stream().filter(s -> s.startsWith(p)).collect(Collectors.toList());
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("toggle")) {
            String p = args[1].toLowerCase(Locale.ROOT);
            return Arrays.asList("announcement", "sound").stream().filter(s -> s.startsWith(p)).collect(Collectors.toList());
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("send")) {
            String p = args[1].toLowerCase(Locale.ROOT);
            return manager.getAnnouncements().stream()
                    .map(AutoAnnouncementManager.AnnouncementEntry::id)
                    .filter(s -> s.toLowerCase(Locale.ROOT).startsWith(p))
                    .collect(Collectors.toList());
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("send")) {
            String p = args[2].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream()
                    .map(Player::getName)
                    .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(p))
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }
}
