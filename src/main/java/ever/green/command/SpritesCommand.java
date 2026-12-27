package ever.green.command;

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
 * Interactive /sprites [category] command that renders live Minecraft 26.x sprites in chat
 * with hover labels and click-to-insert (:token:).
 */
public class SpritesCommand implements CommandExecutor, TabCompleter {

    private static final TextColor EVERGREEN = TextColor.fromHexString("#48ab76");
    private static final TextColor SAGE = TextColor.fromHexString("#7db597");
    private static final TextColor MUTED = TextColor.fromHexString("#9aa5a0");

    private record Category(String id, String label, Collection<String> tokens) {}

    private static final List<Category> CATEGORIES = List.of(
            new Category("mobs", "Mobs", SpriteUtil.PASSIVE_MOB_HEADS.keySet()),
            new Category("hostile", "Hostile", SpriteUtil.HOSTILE_MOB_HEADS.keySet()),
            new Category("variants", "Variants", SpriteUtil.VARIANT_MOB_HEADS.keySet()),
            new Category("hud", "HUD", SpriteUtil.HUD_GUI_SPRITES.keySet()),
            new Category("effects", "Effects", SpriteUtil.EFFECT_SPRITES.keySet()),
            new Category("particles", "Particles", SpriteUtil.PARTICLE_SPRITES.keySet()),
            new Category("maps", "Maps", SpriteUtil.MAP_SPRITES.keySet()),
            new Category("paintings", "Art", SpriteUtil.PAINTING_SPRITES.keySet()),
            new Category("shortcuts", "Shortcuts", SpriteUtil.SHORTCUTS.keySet())
    );

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        String wanted = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "mobs";
        Category selected = CATEGORIES.get(0);
        for (Category cat : CATEGORIES) {
            if (cat.id().equals(wanted) || cat.label().equalsIgnoreCase(wanted)) {
                selected = cat;
                break;
            }
        }

        sender.sendMessage(Component.empty());
        sender.sendMessage(Component.text("✦ ", EVERGREEN)
                .append(Component.text("Evergreen Sprites", EVERGREEN, TextDecoration.BOLD))
                .append(Component.text(" • ", NamedTextColor.DARK_GRAY))
                .append(Component.text(selected.label(), SAGE)));

        // Category tabs bar
        Component tabs = Component.empty();
        for (int i = 0; i < CATEGORIES.size(); i++) {
            Category cat = CATEGORIES.get(i);
            boolean active = cat == selected;
            Component tab = Component.text("[" + cat.label() + "]", active ? EVERGREEN : NamedTextColor.GRAY)
                    .decoration(TextDecoration.BOLD, active)
                    .hoverEvent(HoverEvent.showText(Component.text("View " + cat.label() + " sprites", SAGE)))
                    .clickEvent(ClickEvent.runCommand("/sprites " + cat.id()));
            tabs = tabs.append(tab);
            if (i + 1 < CATEGORIES.size()) tabs = tabs.append(Component.text(" "));
        }
        sender.sendMessage(tabs);
        sender.sendMessage(Component.empty());

        // Render live sprites in neat rows of 12
        List<String> tokens = new ArrayList<>(selected.tokens());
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

        sender.sendMessage(Component.empty());
        sender.sendMessage(Component.text("Tip: ", EVERGREEN)
                .append(Component.text("Hover any sprite to see its name, or click to insert! Also works with any ", NamedTextColor.GRAY))
                .append(Component.text(":item_name:", NamedTextColor.WHITE))
                .append(Component.text(", ", NamedTextColor.GRAY))
                .append(Component.text(":username:", NamedTextColor.WHITE))
                .append(Component.text(", and ", NamedTextColor.GRAY))
                .append(Component.text(":painting_<name>:", NamedTextColor.WHITE))
                .append(Component.text(" in chat, signs, books, /rename & tags.", NamedTextColor.GRAY)));

        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (Category cat : CATEGORIES) {
                if (cat.id().startsWith(prefix)) out.add(cat.id());
            }
            return out;
        }
        return Collections.emptyList();
    }
}
