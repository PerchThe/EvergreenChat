package ever.green.listener;

import ever.green.util.SpriteUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/**
 * Applies :item: and :head:Player sprite emojis to signs, books, and anvil renames.
 */
public class SpriteListener implements Listener {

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
}
