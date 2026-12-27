package ever.green.util;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.object.ObjectContents;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Converts :material_name: and :username: (or :head:username) tokens into Minecraft 26.x
 * Adventure ObjectContents sprites (items/blocks atlas) and player head objects.
 */
public final class SpriteUtil {

    private static final Pattern TOKEN_PATTERN = Pattern.compile(":(head:[A-Za-z0-9_]{3,16}|[A-Za-z0-9_]{2,48}):");
    private static final Key ITEMS_ATLAS = Key.key("minecraft", "items");
    private static final Key BLOCKS_ATLAS = Key.key("minecraft", "blocks");

    private static final Set<String> ITEM_ATLAS_BLOCKS = Set.of(
            "cake", "campfire", "soul_campfire", "lantern", "soul_lantern", "bell",
            "flower_pot", "hopper", "cauldron", "brewing_stand", "repeater", "comparator",
            "chain", "iron_chain", "torch", "redstone_torch", "soul_torch", "copper_torch",
            "bamboo", "sugar_cane", "kelp", "seagrass", "string", "wheat", "nether_wart",
            "sweet_berries", "glow_berries", "cocoa_beans", "carrot", "potato", "beetroot",
            "melon_seeds", "pumpkin_seeds", "torchflower_seeds", "pitcher_pod",
            "pink_petals", "leaf_litter", "wildflowers", "firefly_bush", "bush",
            "cactus_flower", "pointed_dripstone", "barrier", "light", "structure_void",
            "redstone", "lever", "tripwire_hook", "flower_banner_pattern", "iron_bars",
            "cobweb", "ladder", "scaffolding", "vine", "glow_lichen", "hanging_roots",
            "frogspawn", "turtle_egg", "sniffer_egg", "dragon_egg", "sea_pickle",
            "conduit", "end_rod", "lightning_rod", "heavy_core", "decorated_pot"
    );

    private static final Map<String, String> BLOCK_SPRITE_OVERRIDES = Map.ofEntries(
            Map.entry("grass_block", "block/grass_block_side"),
            Map.entry("mycelium", "block/mycelium_side"),
            Map.entry("podzol", "block/podzol_side"),
            Map.entry("crafting_table", "block/crafting_table_front"),
            Map.entry("furnace", "block/furnace_front"),
            Map.entry("blast_furnace", "block/blast_furnace_front"),
            Map.entry("smoker", "block/smoker_front"),
            Map.entry("tnt", "block/tnt_side"),
            Map.entry("pumpkin", "block/pumpkin_side"),
            Map.entry("melon", "block/melon_side"),
            Map.entry("hay_block", "block/hay_block_side"),
            Map.entry("barrel", "block/barrel_side"),
            Map.entry("beehive", "block/beehive_front"),
            Map.entry("bee_nest", "block/bee_nest_front"),
            Map.entry("chiseled_bookshelf", "block/chiseled_bookshelf_occupied"),
            Map.entry("lectern", "block/lectern_front"),
            Map.entry("jukebox", "block/jukebox_side"),
            Map.entry("dispenser", "block/dispenser_front"),
            Map.entry("dropper", "block/dropper_front"),
            Map.entry("observer", "block/observer_front"),
            Map.entry("piston", "block/piston_side"),
            Map.entry("sticky_piston", "block/piston_side"),
            Map.entry("cactus", "block/cactus_side"),
            Map.entry("bone_block", "block/bone_block_side"),
            Map.entry("ancient_debris", "block/ancient_debris_side"),
            Map.entry("smithing_table", "block/smithing_table_front"),
            Map.entry("fletching_table", "block/fletching_table_front"),
            Map.entry("cartography_table", "block/cartography_table_side1"),
            Map.entry("loom", "block/loom_front"),
            Map.entry("stonecutter", "block/stonecutter_side"),
            Map.entry("grindstone", "block/grindstone_side"),
            Map.entry("composter", "block/composter_side"),
            Map.entry("lodestone", "block/lodestone_side"),
            Map.entry("respawn_anchor", "block/respawn_anchor_side0"),
            Map.entry("dried_kelp_block", "block/dried_kelp_side"),
            Map.entry("basalt", "block/basalt_side"),
            Map.entry("polished_basalt", "block/polished_basalt_side"),
            Map.entry("crimson_nylium", "block/crimson_nylium_side"),
            Map.entry("warped_nylium", "block/warped_nylium_side"),
            Map.entry("sculk_catalyst", "block/sculk_catalyst_side"),
            Map.entry("sculk_shrieker", "block/sculk_shrieker_side"),
            Map.entry("sculk_sensor", "block/sculk_sensor_side"),
            Map.entry("crafter", "block/crafter_north"),
            Map.entry("trial_spawner", "block/trial_spawner_side_inactive"),
            Map.entry("vault", "block/vault_front_off")
    );

    private SpriteUtil() {}

    public static boolean containsSprite(String text) {
        if (text == null || !text.contains(":")) return false;
        java.util.regex.Matcher m = TOKEN_PATTERN.matcher(text);
        while (m.find()) {
            if (resolveSprite(m.group(1)) != null) return true;
        }
        return false;
    }

    public static Component applySprites(Component input, int maxReplacements) {
        if (input == null) return Component.empty();
        AtomicInteger count = new AtomicInteger(0);

        return input.replaceText(TextReplacementConfig.builder()
                .match(TOKEN_PATTERN)
                .replacement((matchResult, builder) -> {
                    if (count.get() >= maxReplacements) {
                        return Component.text(matchResult.group(0));
                    }
                    String token = matchResult.group(1);
                    Component sprite = resolveSprite(token);
                    if (sprite == null) {
                        return Component.text(matchResult.group(0));
                    }
                    count.incrementAndGet();
                    return sprite;
                })
                .build());
    }

    public static Component resolveSprite(String token) {
        if (token == null || token.isEmpty()) return null;

        if (token.regionMatches(true, 0, "head:", 0, 5)) {
            String playerName = token.substring(5);
            if (!playerName.matches("[A-Za-z0-9_]{3,16}")) return null;
            return Component.object(ObjectContents.playerHead(playerName))
                    .hoverEvent(HoverEvent.showText(Component.text(playerName)));
        }

        String lower = token.toLowerCase(Locale.ROOT);
        Material mat = Material.matchMaterial(lower);
        if (mat != null && !mat.isAir() && mat.isItem()) {
            String key = mat.getKey().getKey();
            Component obj;
            if (useItemAtlas(mat, key)) {
                obj = Component.object(ObjectContents.sprite(ITEMS_ATLAS, Key.key("minecraft", "item/" + key)));
            } else {
                String spritePath = BLOCK_SPRITE_OVERRIDES.getOrDefault(key, "block/" + key);
                obj = Component.object(ObjectContents.sprite(BLOCKS_ATLAS, Key.key("minecraft", spritePath)));
            }
            return obj.hoverEvent(HoverEvent.showText(Component.text(":" + key + ":")));
        }

        // :username: or :nickname: -> player head for online or known server players
        if (token.matches("[A-Za-z0-9_]{2,16}")) {
            Player online = Bukkit.getPlayerExact(token);
            if (online == null) {
                for (Player candidate : Bukkit.getOnlinePlayers()) {
                    String plainDisplay = PlainTextComponentSerializer.plainText().serialize(candidate.displayName());
                    if (plainDisplay.startsWith("~")) {
                        plainDisplay = plainDisplay.substring(1);
                    }
                    if (plainDisplay.equalsIgnoreCase(token)) {
                        online = candidate;
                        break;
                    }
                }
            }
            if (online != null) {
                return Component.object(ObjectContents.playerHead(online.getName()))
                        .hoverEvent(HoverEvent.showText(Component.text(online.getName())));
            }
            if (token.length() >= 3) {
                OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(token);
                if (cached != null && cached.getName() != null) {
                    return Component.object(ObjectContents.playerHead(cached.getName()))
                            .hoverEvent(HoverEvent.showText(Component.text(cached.getName())));
                }
            }
        }

        return null;
    }

    private static boolean useItemAtlas(Material mat, String key) {
        if (!mat.isBlock()) return true;
        if (ITEM_ATLAS_BLOCKS.contains(key)) return true;
        return key.endsWith("_door")
                || key.endsWith("_sign")
                || key.endsWith("_bed")
                || key.endsWith("_candle")
                || key.endsWith("_banner")
                || key.endsWith("_sapling")
                || key.endsWith("_torch")
                || key.endsWith("_lantern")
                || key.endsWith("_chain")
                || key.endsWith("_rails")
                || key.endsWith("_rail");
    }
}
