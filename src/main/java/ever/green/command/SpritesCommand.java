package ever.green.command;

import ever.green.Chat;
import ever.green.Emojis;
import ever.green.util.FormatUtil;
import ever.green.util.SpriteUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.jetbrains.annotations.NotNull;

import java.util.*;

/**
 * Unified interactive /emojis & /sprites command.
 * Renders both classic text/unicode emojis (from emojis.yml) and Minecraft 26.x sprites
 * (mob faces, variants, HUD, effects, particles, map icons, paintings, shortcuts)
 * with hover labels and click-to-insert.
 */
public class SpritesCommand implements CommandExecutor, TabCompleter {

    private static final TextColor EVERGREEN = TextColor.fromHexString("#48ab76");
    private static final TextColor SAGE = TextColor.fromHexString("#7db597");
    private static final TextColor MUTED = TextColor.fromHexString("#9aa5a0");

    private final Chat plugin;

    private record Tab(String id, String label, Collection<String> spriteTokens) {}

    private static final List<Tab> TABS = List.of(
            new Tab("emojis", "Emojis", null),
            new Tab("kaomoji", "Kaomoji", null),
            new Tab("mobs", "Mobs", SpriteUtil.PASSIVE_MOB_HEADS.keySet()),
            new Tab("hostile", "Hostile", SpriteUtil.HOSTILE_MOB_HEADS.keySet()),
            new Tab("variants", "Variants", SpriteUtil.VARIANT_MOB_HEADS.keySet()),
            new Tab("hud", "HUD", SpriteUtil.HUD_GUI_SPRITES.keySet()),
            new Tab("effects", "Effects", SpriteUtil.EFFECT_SPRITES.keySet()),
            new Tab("particles", "Particles", SpriteUtil.PARTICLE_SPRITES.keySet()),
            new Tab("maps", "Maps", buildMapAndBannerTokens()),
            new Tab("paintings", "Art", buildAllPaintingTokens()),
            new Tab("shortcuts", "Shortcuts", SpriteUtil.SHORTCUTS.keySet())
    );

    private static List<String> buildMapAndBannerTokens() {
        List<String> list = new ArrayList<>(SpriteUtil.MAP_SPRITES.keySet());
        for (String color : SpriteUtil.BANNER_COLORS) {
            list.add(color + "_banner");
        }
        return Collections.unmodifiableList(list);
    }

    private static List<String> buildAllPaintingTokens() {
        List<String> list = new ArrayList<>();
        for (String p : SpriteUtil.ALL_VANILLA_PAINTINGS) {
            if (SpriteUtil.PAINTING_SPRITES.containsKey(p)) {
                list.add(p);
            } else {
                list.add("painting_" + p);
            }
        }
        return Collections.unmodifiableList(list);
    }

    public SpritesCommand(Chat plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        boolean calledAsSprites = label.toLowerCase(Locale.ROOT).contains("sprite");
        String defaultTab = calledAsSprites ? "mobs" : "emojis";
        String wanted = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : defaultTab;

        Tab selected = null;
        for (Tab tab : TABS) {
            if (tab.id().equals(wanted) || tab.label().equalsIgnoreCase(wanted)) {
                selected = tab;
                break;
            }
        }
        if (selected == null) {
            for (Tab tab : TABS) {
                if (tab.id().equals(defaultTab)) {
                    selected = tab;
                    break;
                }
            }
        }
        if (selected == null) selected = TABS.get(0);

        sender.sendMessage(Component.empty());
        sender.sendMessage(Component.text("✦ ", EVERGREEN)
                .append(Component.text("Evergreen Emojis & Sprites", EVERGREEN, TextDecoration.BOLD))
                .append(Component.text(" • ", NamedTextColor.DARK_GRAY))
                .append(Component.text(selected.label(), SAGE)));

        // Two neat rows of category tabs so they never awkwardly wrap
        sendTabRow(sender, TABS.subList(0, 6), selected);
        sendTabRow(sender, TABS.subList(6, TABS.size()), selected);
        sender.sendMessage(Component.empty());

        if (selected.id().equals("emojis") || selected.id().equals("kaomoji")) {
            sendTextEmojis(sender, selected.id().equals("kaomoji"));
        } else {
            sendSpriteGrid(sender, selected.spriteTokens());
        }

        sender.sendMessage(Component.empty());
        sender.sendMessage(Component.text("Tip: ", EVERGREEN)
                .append(Component.text("Hover to see the code, or click to insert! Any ", NamedTextColor.GRAY))
                .append(Component.text(":item_name:", NamedTextColor.WHITE))
                .append(Component.text(", ", NamedTextColor.GRAY))
                .append(Component.text(":username:", NamedTextColor.WHITE))
                .append(Component.text(" / ", NamedTextColor.GRAY))
                .append(Component.text(":nickname:", NamedTextColor.WHITE))
                .append(Component.text(", and ", NamedTextColor.GRAY))
                .append(Component.text(":painting_<name>:", NamedTextColor.WHITE))
                .append(Component.text(" also work in chat, signs, signed books, nametags, /rename, /lore, /de text, /ee names & tags.", NamedTextColor.GRAY)));

        return true;
    }

    private void sendTabRow(CommandSender sender, List<Tab> rowTabs, Tab selected) {
        Component line = Component.text(" ");
        for (int i = 0; i < rowTabs.size(); i++) {
            Tab tab = rowTabs.get(i);
            boolean active = tab == selected;
            Component btn = Component.text("[" + tab.label() + "]", active ? EVERGREEN : NamedTextColor.GRAY)
                    .decoration(TextDecoration.BOLD, active)
                    .hoverEvent(HoverEvent.showText(Component.text("View " + tab.label(), SAGE)))
                    .clickEvent(ClickEvent.runCommand("/emojis " + tab.id()));
            line = line.append(btn);
            if (i + 1 < rowTabs.size()) line = line.append(Component.text(" "));
        }
        sender.sendMessage(line);
    }

    private void sendTextEmojis(CommandSender sender, boolean kaomojiOnly) {
        List<Emojis.EmojiEntry> all = plugin.getEmojiManager().getEntries();
        List<Emojis.EmojiEntry> filtered = new ArrayList<>();

        for (Emojis.EmojiEntry entry : all) {
            String stripped = stripMiniMessage(entry.cleanOutput());
            boolean isKaomoji = stripped.codePoints().count() > 2 && !stripped.contains("🔥");
            if (isKaomoji == kaomojiOnly) {
                filtered.add(entry);
            }
        }

        if (filtered.isEmpty()) {
            sender.sendMessage(Component.text(" No emojis configured in this category.", NamedTextColor.GRAY));
            return;
        }

        int perRow = kaomojiOnly ? 3 : 10;
        for (int i = 0; i < filtered.size(); i += perRow) {
            Component row = Component.text(" ");
            int end = Math.min(i + perRow, filtered.size());
            for (int j = i; j < end; j++) {
                Emojis.EmojiEntry e = filtered.get(j);
                Component display = FormatUtil.format(e.output());
                Component hover = Component.text(e.token(), EVERGREEN, TextDecoration.BOLD)
                        .append(Component.text(" » ", NamedTextColor.DARK_GRAY))
                        .append(display)
                        .append(Component.newline())
                        .append(Component.text("Click to type in chat!", MUTED));

                Component entry = display
                        .hoverEvent(HoverEvent.showText(hover))
                        .clickEvent(ClickEvent.suggestCommand(e.token()));

                row = row.append(entry);
                if (j + 1 < end) row = row.append(Component.text(kaomojiOnly ? "   " : "  "));
            }
            sender.sendMessage(row);
        }
    }

    private void sendSpriteGrid(CommandSender sender, Collection<String> tokenCollection) {
        List<String> tokens = new ArrayList<>(tokenCollection);
        int perRow = 12;
        for (int i = 0; i < tokens.size(); i += perRow) {
            Component row = Component.text(" ");
            int end = Math.min(i + perRow, tokens.size());
            for (int j = i; j < end; j++) {
                String key = tokens.get(j);
                Component sprite = SpriteUtil.resolveSprite(key);
                if (sprite == null) continue;

                String code = ":" + key + ":";
                Component hover = Component.text(code, EVERGREEN, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("Click to type in chat!", MUTED));

                Component entry = sprite
                        .hoverEvent(HoverEvent.showText(hover))
                        .clickEvent(ClickEvent.suggestCommand(code));

                row = row.append(entry);
                if (j + 1 < end) row = row.append(Component.text("  "));
            }
            sender.sendMessage(row);
        }
    }

    private static String stripMiniMessage(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("<[^>]+>", "");
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (Tab tab : TABS) {
                if (tab.id().startsWith(prefix)) out.add(tab.id());
            }
            return out;
        }
        return Collections.emptyList();
    }
}
