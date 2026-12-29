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
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Applies :sprite:, :mob:, :item:, and :username: sprite emojis to signs, signed books,
 * anvil renames, and /rename, /itemname, /itemlore commands.
 */
public class SpriteListener implements Listener {

    private static final Set<String> NAME_COMMANDS = Set.of(
            "/rename", "/itemname", "/iname", "/eitemname", "/erename"
    );

    private static final Set<String> LORE_COMMANDS = Set.of(
            "/itemlore", "/ilore", "/lore", "/eitemlore", "/elore"
    );

    private final Chat plugin;
    private final Set<UUID> openMenuViewers = ConcurrentHashMap.newKeySet();
    private final BukkitTask menuRefreshTask;
    private Method dmInMenuMethod;
    private boolean dmChecked = false;

    public SpriteListener(Chat plugin) {
        this.plugin = plugin;
        this.menuRefreshTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickOpenMenus, 10L, 10L);
    }

    public void shutdown() {
        if (this.menuRefreshTask != null) {
            this.menuRefreshTask.cancel();
        }
        this.openMenuViewers.clear();
    }

    /**
     * Run at MONITOR and apply 1 tick later onto the placed Sign block so legacy-API plugins
     * (like ChatSentry / EssentialsX) never stringify ObjectComponents back into "item/diamond@items".
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        boolean hasSpriteToken = false;
        String[] expectedPlain = new String[4];
        for (int i = 0; i < 4; i++) {
            Component line = event.line(i);
            if (line == null) continue;
            String plain = PlainTextComponentSerializer.plainText().serialize(line);
            expectedPlain[i] = plain;
            if (SpriteUtil.containsEmojiOrSprite(plain)) {
                hasSpriteToken = true;
            }
        }
        if (!hasSpriteToken) return;

        Block block = event.getBlock();
        Material originalType = block.getType();
        Side side = event.getSide();

        Bukkit.getScheduler().runTask(plugin, () -> {
            if (block.getType() != originalType) return;
            if (!(block.getState() instanceof Sign sign)) return;
            SignSide signSide = sign.getSide(side);
            boolean changed = false;
            for (int i = 0; i < 4; i++) {
                if (expectedPlain[i] == null) continue;
                Component line = signSide.line(i);
                String currentPlain = PlainTextComponentSerializer.plainText().serialize(line);
                if (!expectedPlain[i].equals(currentPlain)) continue;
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
        List<String> expectedPagesPlain = new ArrayList<>();
        for (Component page : meta.pages()) {
            String plain = PlainTextComponentSerializer.plainText().serialize(page);
            expectedPagesPlain.add(plain);
            if (SpriteUtil.containsEmojiOrSprite(plain)) {
                hasSpriteToken = true;
            }
        }
        if (!hasSpriteToken) return;

        Player player = event.getPlayer();
        int slot = event.getSlot();
        String expectedTitle = meta.getTitle();
        String expectedAuthor = meta.getAuthor();

        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) return;
            ItemStack book = findMatchingSignedBook(player, slot, expectedTitle, expectedAuthor, expectedPagesPlain);
            if (book == null) return;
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

    private ItemStack findMatchingSignedBook(Player player, int slot, String expectedTitle, String expectedAuthor, List<String> expectedPagesPlain) {
        if (slot >= 0 && slot < player.getInventory().getSize()) {
            ItemStack atSlot = player.getInventory().getItem(slot);
            if (matchesSignedBook(atSlot, expectedTitle, expectedAuthor, expectedPagesPlain)) return atSlot;
        }
        ItemStack main = player.getInventory().getItemInMainHand();
        if (matchesSignedBook(main, expectedTitle, expectedAuthor, expectedPagesPlain)) return main;
        ItemStack off = player.getInventory().getItemInOffHand();
        if (matchesSignedBook(off, expectedTitle, expectedAuthor, expectedPagesPlain)) return off;
        return null;
    }

    private boolean matchesSignedBook(ItemStack item, String expectedTitle, String expectedAuthor, List<String> expectedPagesPlain) {
        if (item == null || item.getType() != Material.WRITTEN_BOOK) return false;
        if (!(item.getItemMeta() instanceof BookMeta meta) || !meta.hasPages()) return false;
        if (!Objects.equals(expectedTitle, meta.getTitle()) || !Objects.equals(expectedAuthor, meta.getAuthor())) return false;
        List<Component> pages = meta.pages();
        if (pages.size() != expectedPagesPlain.size()) return false;
        for (int i = 0; i < pages.size(); i++) {
            String plain = PlainTextComponentSerializer.plainText().serialize(pages.get(i));
            if (!expectedPagesPlain.get(i).equals(plain)) return false;
        }
        return true;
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
        String expectedPlain = PlainTextComponentSerializer.plainText().serialize(tagName);
        if (!SpriteUtil.containsEmojiOrSprite(expectedPlain)) return;

        Entity target = event.getRightClicked();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!target.isValid()) return;
            Component current = target.customName();
            if (current == null) return;
            String currentPlain = PlainTextComponentSerializer.plainText().serialize(current);
            if (!expectedPlain.equals(currentPlain)) return;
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
        boolean isNameCmd = NAME_COMMANDS.contains(cmd);
        boolean isLoreCmd = !isNameCmd && LORE_COMMANDS.contains(cmd);
        if (!isNameCmd && !isLoreCmd) return;

        String argsText = msg.substring(space + 1);
        if (!SpriteUtil.containsEmojiOrSprite(argsText)) return;

        Player player = event.getPlayer();
        int heldSlot = player.getInventory().getHeldItemSlot();
        ItemStack original = player.getInventory().getItem(heldSlot);
        if (original == null || original.getType().isAir()) return;

        // Snapshot exact item identity and metadata before command execution so a 1-tick slot/item swap cannot be abused
        ItemStack originalSnapshot = original.clone();
        Material originalType = original.getType();
        int originalAmount = original.getAmount();
        ItemMeta origMeta = originalSnapshot.hasItemMeta() ? originalSnapshot.getItemMeta() : null;
        Component originalName = (origMeta != null && origMeta.hasDisplayName()) ? origMeta.displayName() : null;
        List<Component> originalLore = (origMeta != null && origMeta.hasLore()) ? origMeta.lore() : null;

        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) return;
            if (player.getInventory().getHeldItemSlot() != heldSlot) return;

            ItemStack current = player.getInventory().getItem(heldSlot);
            if (current == null || current.getType() != originalType || current.getAmount() != originalAmount || !current.hasItemMeta()) {
                return;
            }

            ItemMeta meta = current.getItemMeta();
            if (meta == null) return;

            // Verify this is the exact same item (only the target field changed — not swapped with another item)
            ItemStack verifyClone = current.clone();
            ItemMeta verifyMeta = verifyClone.getItemMeta();
            if (verifyMeta == null) return;

            if (isNameCmd) {
                Component currentName = meta.hasDisplayName() ? meta.displayName() : null;
                if (currentName == null || Objects.equals(currentName, originalName)) return;
                verifyMeta.displayName(originalName);
                verifyClone.setItemMeta(verifyMeta);
                if (!verifyClone.isSimilar(originalSnapshot)) return;

                Component replaced = SpriteUtil.applyEmojisAndSprites(currentName, 4);
                if (!replaced.equals(currentName)) {
                    meta.displayName(replaced);
                    current.setItemMeta(meta);
                }
            } else {
                List<Component> currentLore = meta.hasLore() ? meta.lore() : null;
                if (currentLore == null || Objects.equals(currentLore, originalLore)) return;
                verifyMeta.lore(originalLore);
                verifyClone.setItemMeta(verifyMeta);
                if (!verifyClone.isSimilar(originalSnapshot)) return;

                List<Component> updated = new ArrayList<>(currentLore.size());
                boolean loreChanged = false;
                for (Component line : currentLore) {
                    Component replaced = SpriteUtil.applyEmojisAndSprites(line, 4);
                    if (!replaced.equals(line)) {
                        loreChanged = true;
                    }
                    updated.add(replaced);
                }
                if (loreChanged) {
                    meta.lore(updated);
                    current.setItemMeta(meta);
                }
            }
        });
    }

    private boolean isInDeluxeMenu(Player player) {
        if (player == null) return false;
        if (!dmChecked) {
            dmChecked = true;
            try {
                Class<?> menuClass = Class.forName("com.extendedclip.deluxemenus.menu.Menu");
                dmInMenuMethod = menuClass.getMethod("inMenu", Player.class);
            } catch (Throwable ignored) {
                dmInMenuMethod = null;
            }
        }
        if (dmInMenuMethod != null) {
            try {
                return Boolean.TRUE.equals(dmInMenuMethod.invoke(null, player));
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private boolean isEligibleMenuInventory(Player player, Inventory inv, Component title) {
        if (inv == null || inv.getLocation() != null) return false;
        if (inv.getType() != InventoryType.CHEST) return false;
        if (isInDeluxeMenu(player)) return true;

        InventoryHolder holder = inv.getHolder();
        if (holder != null) {
            String className = holder.getClass().getName().toLowerCase(Locale.ROOT);
            if (className.contains("deluxemenus")) return true;
            // DeluxeMenus uses Bukkit.createInventory(viewer, ...) so holder is often the viewing Player
            if (!(holder instanceof Player)) return false;
        }
        if (title != null) {
            String plain = PlainTextComponentSerializer.plainText().serialize(title);
            if (plain.contains("Sprites") || plain.contains("Emojis") || plain.startsWith("Editing:")) {
                return false;
            }
        }
        return true;
    }

    private void tickOpenMenus() {
        if (openMenuViewers.isEmpty()) return;
        Iterator<UUID> it = openMenuViewers.iterator();
        while (it.hasNext()) {
            UUID uuid = it.next();
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                it.remove();
                continue;
            }
            Inventory top = player.getOpenInventory().getTopInventory();
            Component title = player.getOpenInventory().title();
            if (!isEligibleMenuInventory(player, top, title)) {
                it.remove();
                continue;
            }
            applySpritesToMenu(top, player);
        }
    }

    private void applySpritesToMenu(Inventory inv, Player viewer) {
        if (inv == null || inv.getLocation() != null) return;
        int size = inv.getSize();
        for (int slot = 0; slot < size; slot++) {
            ItemStack item = inv.getItem(slot);
            if (item == null || item.getType().isAir() || !item.hasItemMeta()) continue;
            ItemMeta meta = item.getItemMeta();
            if (meta == null) continue;

            boolean changed = false;

            if (meta.hasDisplayName()) {
                Component name = meta.displayName();
                if (name != null) {
                    String plain = PlainTextComponentSerializer.plainText().serialize(name);
                    if (plain.indexOf(':') >= 0) {
                        Component replaced = applyMenuEmojisAndSprites(name, viewer);
                        if (!replaced.equals(name)) {
                            meta.displayName(replaced);
                            changed = true;
                        }
                    }
                }
            }

            if (meta.hasLore()) {
                List<Component> lore = meta.lore();
                if (lore != null && !lore.isEmpty()) {
                    List<Component> updated = new ArrayList<>(lore.size());
                    boolean loreChanged = false;
                    for (Component line : lore) {
                        if (line != null) {
                            String plain = PlainTextComponentSerializer.plainText().serialize(line);
                            if (plain.indexOf(':') >= 0) {
                                Component replaced = applyMenuEmojisAndSprites(line, viewer);
                                if (!replaced.equals(line)) {
                                    loreChanged = true;
                                    updated.add(replaced);
                                    continue;
                                }
                            }
                        }
                        updated.add(line);
                    }
                    if (loreChanged) {
                        meta.lore(updated);
                        changed = true;
                    }
                }
            }

            if (changed) {
                item.setItemMeta(meta);
                inv.setItem(slot, item);
            }
        }
    }

    private Component applyMenuEmojisAndSprites(Component input, Player viewer) {
        Component out = input;
        if (plugin.getEmojiManager() != null) {
            out = plugin.getEmojiManager().applyEmojis(out, false);
        }
        return SpriteUtil.applySprites(out, 8, viewer);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeluxeMenuOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        Inventory inv = event.getInventory();
        Component title = event.getView().title();
        if (!isEligibleMenuInventory(player, inv, title)) return;

        openMenuViewers.add(player.getUniqueId());
        applySpritesToMenu(inv, player);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) return;
            Inventory top = player.getOpenInventory().getTopInventory();
            if (isEligibleMenuInventory(player, top, player.getOpenInventory().title())) {
                applySpritesToMenu(top, player);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeluxeMenuClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();
        if (!isEligibleMenuInventory(player, top, event.getView().title())) return;

        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) return;
            Inventory currentTop = player.getOpenInventory().getTopInventory();
            if (isEligibleMenuInventory(player, currentTop, player.getOpenInventory().title())) {
                applySpritesToMenu(currentTop, player);
            }
        });
    }

    @EventHandler
    public void onMenuClose(InventoryCloseEvent event) {
        openMenuViewers.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        openMenuViewers.remove(event.getPlayer().getUniqueId());
    }
}
