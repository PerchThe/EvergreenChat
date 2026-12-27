package ever.green.listener;

import ever.green.Chat;
import ever.green.util.SpriteUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Applies :sprite:, :mob:, :item:, and :username: sprite emojis to signs, signed books,
 * anvil renames, and /rename, /itemname, /itemlore commands.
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

    /**
     * Run at MONITOR and apply 1 tick later onto the placed Sign block so legacy-API plugins
     * (like ChatSentry / EssentialsX) never stringify ObjectComponents back into "item/diamond@items".
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        boolean hasSpriteToken = false;
        for (int i = 0; i < 4; i++) {
            Component line = event.line(i);
            if (line == null) continue;
            String plain = PlainTextComponentSerializer.plainText().serialize(line);
            if (SpriteUtil.containsEmojiOrSprite(plain)) {
                hasSpriteToken = true;
                break;
            }
        }
        if (!hasSpriteToken) return;

        Block block = event.getBlock();
        Side side = event.getSide();

        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!(block.getState() instanceof Sign sign)) return;
            SignSide signSide = sign.getSide(side);
            boolean changed = false;
            for (int i = 0; i < 4; i++) {
                Component line = signSide.line(i);
                Component replaced = SpriteUtil.applyEmojisAndSprites(line, 4);
                if (!replaced.equals(line)) {
                    signSide.line(i, replaced);
                    changed = true;
                }
            }
            if (changed) {
                sign.update(false, false);
            }
        });
    }

    /**
     * Unsigned Books & Quills only support plain strings in Minecraft (ObjectComponents get flattened
     * to "item/diamond@items" if written before signing). Apply sprites cleanly 1 tick after signing!
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBookEdit(PlayerEditBookEvent event) {
        if (!event.isSigning()) return;

        BookMeta meta = event.getNewBookMeta();
        if (meta == null || !meta.hasPages()) return;

        boolean hasSpriteToken = false;
        for (Component page : meta.pages()) {
            String plain = PlainTextComponentSerializer.plainText().serialize(page);
            if (SpriteUtil.containsEmojiOrSprite(plain)) {
                hasSpriteToken = true;
                break;
            }
        }
        if (!hasSpriteToken) return;

        Player player = event.getPlayer();
        int slot = event.getSlot();

        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) return;
            ItemStack book = findSignedBook(player, slot);
            if (book == null || book.getType() != Material.WRITTEN_BOOK) return;
            if (!(book.getItemMeta() instanceof BookMeta signedMeta) || !signedMeta.hasPages()) return;

            List<Component> pages = signedMeta.pages();
            List<Component> updated = new ArrayList<>(pages.size());
            boolean changed = false;

            for (Component page : pages) {
                Component replaced = SpriteUtil.applyEmojisAndSprites(page, 8);
                if (!replaced.equals(page)) {
                    changed = true;
                }
                updated.add(replaced);
            }

            if (changed) {
                signedMeta.pages(updated);
                book.setItemMeta(signedMeta);
            }
        });
    }

    private ItemStack findSignedBook(Player player, int slot) {
        if (slot >= 0 && slot < player.getInventory().getSize()) {
            ItemStack atSlot = player.getInventory().getItem(slot);
            if (atSlot != null && atSlot.getType() == Material.WRITTEN_BOOK) return atSlot;
        }
        ItemStack main = player.getInventory().getItemInMainHand();
        if (main.getType() == Material.WRITTEN_BOOK) return main;
        ItemStack off = player.getInventory().getItemInOffHand();
        if (off.getType() == Material.WRITTEN_BOOK) return off;
        return null;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAnvilRename(PrepareAnvilEvent event) {
        ItemStack result = event.getResult();
        if (result == null || !result.hasItemMeta()) return;
        ItemMeta meta = result.getItemMeta();
        if (meta == null || !meta.hasDisplayName()) return;

        Component name = meta.displayName();
        if (name == null) return;
        Component replaced = SpriteUtil.applyEmojisAndSprites(name, 4);
        if (!replaced.equals(name)) {
            meta.displayName(replaced);
            result.setItemMeta(meta);
            event.setResult(result);
        }
    }

    /**
     * Also ensure applying a Name Tag to a mob converts any emoji/sprite tokens on the mob's custom name
     * (covers pre-existing nametags or anvil plugins that preserve raw text).
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNameTagApply(PlayerInteractEntityEvent event) {
        ItemStack item = event.getPlayer().getInventory().getItem(event.getHand());
        if (item == null || item.getType() != Material.NAME_TAG || !item.hasItemMeta()) return;
        ItemMeta meta = item.getItemMeta();
        if (meta == null || !meta.hasDisplayName()) return;
        Component tagName = meta.displayName();
        if (tagName == null) return;
        String plain = PlainTextComponentSerializer.plainText().serialize(tagName);
        if (!SpriteUtil.containsEmojiOrSprite(plain)) return;

        Entity target = event.getRightClicked();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!target.isValid()) return;
            Component current = target.customName();
            if (current == null) return;
            Component replaced = SpriteUtil.applyEmojisAndSprites(current, 4);
            if (!replaced.equals(current)) {
                target.customName(replaced);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemTextCommand(PlayerCommandPreprocessEvent event) {
        String msg = event.getMessage();
        int space = msg.indexOf(' ');
        if (space <= 0) return;

        String cmd = msg.substring(0, space).toLowerCase(Locale.ROOT);
        if (!ITEM_TEXT_COMMANDS.contains(cmd)) return;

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
                    Component replaced = SpriteUtil.applyEmojisAndSprites(name, 4);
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
                        Component replaced = SpriteUtil.applyEmojisAndSprites(line, 4);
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
