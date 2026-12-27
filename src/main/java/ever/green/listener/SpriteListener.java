package ever.green.listener;

import ever.green.Chat;
import ever.green.util.SpriteUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Applies :item: and :head:Player sprite emojis to signs, books, anvil renames,
 * and /rename, /itemname, /itemlore commands.
 */
public class SpriteListener implements Listener {

    private static final Set<String> ITEM_TEXT_COMMANDS = Set.of(
            "/rename", "/itemname", "/iname", "/eitemname", "/erename",
            "/itemlore", "/ilore", "/lore", "/eitemlore", "/elore"
    );

    private final Chat plugin;

    public SpriteListener(Chat plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        for (int i = 0; i < 4; i++) {
            Component line = event.line(i);
            if (line == null) continue;
            Component replaced = SpriteUtil.applySprites(line, 4);
            if (!replaced.equals(line)) {
                event.line(i, replaced);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBookEdit(PlayerEditBookEvent event) {
        BookMeta meta = event.getNewBookMeta();
        if (meta == null || !meta.hasPages()) return;

        List<Component> pages = meta.pages();
        List<Component> updated = new ArrayList<>(pages.size());
        boolean changed = false;

        for (Component page : pages) {
            Component replaced = SpriteUtil.applySprites(page, 8);
            if (!replaced.equals(page)) {
                changed = true;
            }
            updated.add(replaced);
        }

        if (changed) {
            meta.pages(updated);
            event.setNewBookMeta(meta);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAnvilRename(PrepareAnvilEvent event) {
        ItemStack result = event.getResult();
        if (result == null || !result.hasItemMeta()) return;
        ItemMeta meta = result.getItemMeta();
        if (meta == null || !meta.hasDisplayName()) return;

        Component name = meta.displayName();
        if (name == null) return;
        Component replaced = SpriteUtil.applySprites(name, 4);
        if (!replaced.equals(name)) {
            meta.displayName(replaced);
            result.setItemMeta(meta);
            event.setResult(result);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemTextCommand(PlayerCommandPreprocessEvent event) {
        String msg = event.getMessage();
        int space = msg.indexOf(' ');
        if (space <= 0) return;

        String cmd = msg.substring(0, space).toLowerCase(Locale.ROOT);
        if (!ITEM_TEXT_COMMANDS.contains(cmd)) return;
        if (!msg.contains(":")) return;

        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) return;
            ItemStack item = player.getInventory().getItemInMainHand();
            if (item == null || item.getType().isAir() || !item.hasItemMeta()) return;

            ItemMeta meta = item.getItemMeta();
            if (meta == null) return;

            boolean changed = false;
            if (meta.hasDisplayName()) {
                Component name = meta.displayName();
                if (name != null) {
                    Component replaced = SpriteUtil.applySprites(name, 4);
                    if (!replaced.equals(name)) {
                        meta.displayName(replaced);
                        changed = true;
                    }
                }
            }

            if (meta.hasLore()) {
                List<Component> lore = meta.lore();
                if (lore != null) {
                    List<Component> updated = new ArrayList<>(lore.size());
                    boolean loreChanged = false;
                    for (Component line : lore) {
                        Component replaced = SpriteUtil.applySprites(line, 4);
                        if (!replaced.equals(line)) {
                            loreChanged = true;
                        }
                        updated.add(replaced);
                    }
                    if (loreChanged) {
                        meta.lore(updated);
                        changed = true;
                    }
                }
            }

            if (changed) {
                item.setItemMeta(meta);
            }
        });
    }
}
