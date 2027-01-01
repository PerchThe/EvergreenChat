package ever.green.util;

import ever.green.Chat;
import ever.green.Emojis;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.object.ObjectContents;
import net.kyori.adventure.text.object.PlayerHeadObjectContents;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.metadata.MetadataValue;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts :sprite:, :mob:, :item:, and :username: tokens into Minecraft 26.x
 * Adventure ObjectContents sprites (items, blocks, gui, particles, map_decorations,
 * paintings) and player/mob head objects — all with zero resource pack needed.
 */
public final class SpriteUtil {

    private static final Pattern TOKEN_PATTERN = Pattern.compile(":(head:[A-Za-z0-9_]{3,16}|[A-Za-z0-9_]{2,48}):");
    private static final Pattern URL_PATTERN = Pattern.compile("(?i)\\b(?:https?://|www\\.)[-a-zA-Z0-9+&@#/%?=~_|!:,.;]*[-a-zA-Z0-9+&@#/%=~_|]");

    private static final Key ITEMS_ATLAS = Key.key("minecraft", "items");
    private static final Key BLOCKS_ATLAS = Key.key("minecraft", "blocks");
    private static final Key GUI_ATLAS = Key.key("minecraft", "gui");
    private static final Key PARTICLES_ATLAS = Key.key("minecraft", "particles");
    private static final Key MAP_ATLAS = Key.key("minecraft", "map_decorations");
    private static final Key PAINTINGS_ATLAS = Key.key("minecraft", "paintings");

    private static final Map<String, PlayerHeadObjectContents> HEAD_CACHE = new ConcurrentHashMap<>();

    // Short convenient aliases -> target token
    public static final Map<String, String> SHORTCUTS = createOrderedMap(
            "gap", "golden_apple",
            "egap", "enchanted_golden_apple",
            "totem", "totem_of_undying",
            "pearl", "ender_pearl",
            "shulkerbox", "shulker_box",
            "pick", "diamond_pickaxe",
            "dpick", "diamond_pickaxe",
            "sword", "diamond_sword",
            "netherite", "netherite_ingot",
            "fish", "cod",
            "dragon", "ender_dragon",
            "golem", "iron_golem",
            "skull", "skeleton",
            "fire", "flame",
            "regen", "regeneration",
            "fire_res", "fire_resistance",
            "hero", "hero_of_the_village"
    );

    // Non-listed aliases (block/head material remaps so vanilla mob heads render cleanly)
    private static final Map<String, String> INTERNAL_ALIASES = Map.of(
            "creeper_head", "creeper",
            "zombie_head", "zombie",
            "skeleton_skull", "skeleton",
            "wither_skeleton_skull", "wither_skeleton",
            "piglin_head", "piglin",
            "dragon_head", "ender_dragon",
            "snowman", "snow_golem",
            "mushroom_cow", "mooshroom"
    );

    // Passive / neutral / cute mob faces (verified Mojang textures.minecraft.net hashes)
    public static final Map<String, String> PASSIVE_MOB_HEADS = createOrderedMap(
            "cat", "de28d30db3f8c3fe50ca4f26f3075e36f003ae8028135a8cd692f24c9a98ae1b",
            "dog", "cc25d5dc0b5bd91226a3aef3c2d67ab5e57269105de51b399be38bc757f41d",
            "wolf", "72ce161e3205d89e7e4d3ec04d25abfea6231a2277a2bd76f4693f4ce6189a2d",
            "fox", "d8954a42e69e0881ae6d24d4281459c144a0d5a968aed35d6d3d73a3c65d26a",
            "bee", "59ac16f296b461d05ea0785d477033e527358b4f30c266aa02f020157ffca736",
            "axolotl", "5c138f401c67fc2e1e387d9c90a9691772ee486e8ddbf2ed375fc8348746f936",
            "frog", "23ce6f9998ed2da757d1e6372f04efa20e57dfc17c3a06478657bbdf51c2f2a2",
            "panda", "dca096eea506301bea6d4b17ee1605625a6f5082c71f74a639cc940439f47166",
            "pig", "7cdc454eeaa457cef34a89e8b98c28667f81321ee478411773613476236afbe2",
            "cow", "c9ba90526d6d60f1cf0cfbac018b0cb0b30307be0e5ccfbefb6984f706b2632",
            "mooshroom", "2b52841f2fd589e0bc84cbabf9e1c27cb70cac98f8d6b3dd065e55a4dcb70d77",
            "sheep", "b600b92d210e49ff4a10aeb1e411a96e327baaf93d025909e3bf5a8cea768c04",
            "chicken", "de8a410582d1db0f1607eb4d07322deca21df39cb9c33e37034d0dcfe3fc73a5",
            "rabbit", "ffecc6b5e6ea5ced74c46e7627be3f0826327fba26386c6cc7863372e9bc",
            "parrot", "a4ba8d66fecb1992e94b8687d6ab4a5320ab7594ac194a2615ed4df818edbc3",
            "turtle", "0a4050e7aacc4539202658fdc339dd182d7e322f9fbcc4d5f99b5718a",
            "dolphin", "8e9688b950d880b55b7aa2cfcd76e5a0fa94aac6d16f78e833f7443ea29fed3",
            "squid", "49c2c9ce67eb5971cc5958463e6c9abab8e599adc295f4d4249936b0095769dd",
            "glow_squid", "55e2b46e52ac92d419a2ddbcc9cdce7b451cb48ae739d85d607db0502a008ce0",
            "nautilus", "b53d63eb175b00fb35285f4330d0be68a0713db94e00e6fdd85832d41e3a08b",
            "tadpole", "b23ebf26b7a441e10a86fb5c2a5f3b519258a5c5dddd6a1a75549f517332815b",
            "allay", "e50294a1747310f104124c6373cc639b712baa57b7d926297b645188b7bb9ab9",
            "armadillo", "c9c1e96ce985725e22ed6ccf0f4c4810c729a2538b97bda06faeb3b92799c878",
            "sniffer", "87ad920a66e38cc3426a5bff084667e8772116915e298098567c139f222e2c42",
            "camel", "74b8a333dfa92e7e5a95ad4ae2d84b1bafa33dc28c054925277f60e79dafc8c4",
            "horse", "628d1ab4be1e28b7b461fdea46381ac363a7e5c3591c9e5d2683fbe1ec9fcd3",
            "donkey", "63a976c047f412ebc5cb197131ebef30c004c0faf49d8dd4105fca1207edaff3",
            "mule", "a0486a742e7dda0bae61ce2f55fa13527f1c3b334c57c034bb4cf132fb5f5f",
            "llama", "7f832466dcc7d5e7702cdee4cd555dbd39637d20adf9367fb03cfd6888baaae7",
            "trader_llama", "8424780b3c5c5351cf49fb5bf41fcb289491df6c430683c84d7846188db4f84d",
            "goat", "7b0ee70b42c77265b040ba7fb2e5b890cd420e0b81c93a052b8cfb0d74014bf0",
            "polar_bear", "c4fe926922fbb406f343b34a10bb98992cee4410137d3f88099427b22de3ab90",
            "ocelot", "de440058c7e9b57f441c5e2e9538135bc7e42ce5ea039d8c5cdb85a4c2c3a5aa",
            "bat", "6de75a2cc1c950e82f62abe20d42754379dfad6f5ff546e58f1c09061862bb92",
            "strider", "18a9adf780ec7dd4625c9c0779052e6a15a451866623511e4c82e9655714b3c1",
            "happy_ghast", "a1a36cb93d01675c4622dd5c8d872110911ec12c372e89afa8ba03862867f6fb",
            "copper_golem", "d998651718b318a2ca6a4a21ed201f0c65a14d0fcde7dd044bad33116cd5e026",
            "iron_golem", "e13f34227283796bc017244cb46557d64bd562fa9dab0e12af5d23ad699cf697",
            "snow_golem", "e6f20aec528c3968dd8164f9d9336b081b3a2c7ecf189cf73df6f925e5a4ed14",
            "villager", "d14bff1a38c9154e5ec84ce5cf00c58768e068eb42b2d89a6bbd29787590106b",
            "wandering_trader", "5f1379a82290d7abe1efaabbc70710ff2ec02dd34ade386bc00c930c461cf932",
            "sulfur_cube", "ca9570cd1dc43c1e83f36cc4995665513dc2405dad241d2114249e8da976fc3d"
    );

    // Hostile & boss mob faces
    public static final Map<String, String> HOSTILE_MOB_HEADS = createOrderedMap(
            "creeper", "f2e30e303a54fd4261b9554453101f16d246b013c3398b444ed22ed263a6d58d",
            "skeleton", "c8a2e14d6a5e3752b9ad6340ba79f879a072a62e8c765bc02ce3a4a03b9abb73",
            "wither_skeleton", "4172d85261902aa2da7f7843beea57fe775f5c8927e24ced0c9f39b377110f8d",
            "stray", "c2ada9159293e3f5a0cbe509b16662ce4b85e44097bfc714a61909fdc515b3da",
            "bogged", "a3b9003ba2d05562c75119b8a62185c67130e9282f7acbac4bc2824c21eb95d9",
            "parched", "24aeceff5f26dd8413c5c03547c234ac03108d187af0b9cd834a8ce12598591c",
            "zombie", "79715c68b781c0ad4eb16f9d7cf4590c38503490c9054d1508e232d24b0baba9",
            "husk", "269b9734d0e7bf060fedc6bf7fec64e1f7ad6fc80b0fd8441ad0c7508c850d73",
            "drowned", "c3f7ccf61dbc3f9fe9a6333cde0c0e14399eb2eea71d34cf223b3ace22051",
            "zombie_villager", "37e838ccc26776a217c678386f6a65791fe8cdab8ce9ca4ac6b28397a4d81c22",
            "zombie_horse", "171ce469cba4426c811f69be5d958a09bfb9b1b2bb649d3577a0c2161ad2f524",
            "skeleton_horse", "2704a814f1f50349c2aafc6fbff9e1a26e39ed8bf8881bbe9310ce6486059f0",
            "zombie_nautilus", "fd9a933376da44c3391307cb9f4cf03f16f3a54f495fd5a11bad8a373f9d5720",
            "camel_husk", "750bfc9b2cc40f4d8d0224ccbabac26b338aa947d99dcde769f859b59b8d0b0e",
            "spider", "c87a96a8c23b83b32a73df051f6b84c2ef24d25ba4190dbe74f11138629b5aef",
            "cave_spider", "604d5fcb289fe65b6786682e1c736c3f7b16f39d940e3d2f41cf0040704c6282",
            "enderman", "96c0b36d53fff69a49c7d6f3932f2b0fe948e032226d5e8045ec58408a36e951",
            "endermite", "5bc7b9d36fb92b6bf292be73d32c6c5b0ecc25b44323a541fae1f1e67e393a3e",
            "silverfish", "84a21beeca0744784b8f6e6fbbbabffc8f8a14172a1fa5a8e472c0e0285c3b93",
            "slime", "895aeec6b842ada8669f846d65bc49762597824ab944f22f45bf3bbb941abe6c",
            "magma_cube", "a1c97a06efde04d00287bf20416404ab2103e10f08623087e1b0c1264a1c0f0c",
            "ghast", "de8a38e9afbd3da10d19b577c55c7bfd6b4f2e407e44d4017b23be9167abff02",
            "blaze", "f30c14d1aadffe8d92f9bd8f938e220a15321ec5f39343d5f61e670aa7958631",
            "witch", "20e13d18474fc94ed55aeb7069566e4687d773dac16f4c3f8722fc95bf9f2dfa",
            "pillager", "4aee6bb37cbfc92b0d86db5ada4790c64ff4468d68b84942fde04405e8ef5333",
            "vindicator", "4f6fb89d1c631bd7e79fe185ba1a6705425f5c31a5ff626521e395d4a6f7e2",
            "evoker", "630ce775edb65db8c2741bdfae84f3c0d0285aba93afadc74900d55dfd9504a5",
            "illusioner", "4639d325f4494258a473a93a3b47f34a0c51b3fceaf59fee87205a5e7ff31f68",
            "ravager", "cd20bf52ec390a0799299184fc678bf84cf732bb1bd78fd1c4b441858f0235a8",
            "vex", "869a7c6f0a7358c594c29d3d42cf7b69638ef3b5b3ec1f9d38150c8b2bff7813",
            "guardian", "a0bf34a71e7715b6ba52d5dd1bae5cb85f773dc9b0d457b4bfc5f9dd3cc7c94",
            "elder_guardian", "610e80a014165bade0634f7f96b4784a8b4d802dacc8866534a2b0fb2b655433",
            "shulker", "1433a4b73273a64c8ab2830b0fff777a61a488c92f60f83bfb3e421f428a44",
            "phantom", "746830da5f83a3aaed838a99156ad781a789cfcf13e25beef7f54a86e4fa4",
            "piglin", "c79da5fbf2ae1bd0ffda2b7d5a6d8107772303d246667309ab452032a11f249",
            "piglin_brute", "3e300e9027349c4907497438bac29e3a4c87a848c50b34c21242727b57f4e1cf",
            "zombified_piglin", "7eabaecc5fae5a8a49c8863ff4831aaa284198f1a2398890c765e0a8de18da8c",
            "hoglin", "9bb9bc0f01dbd762a08d9e77c08069ed7c95364aa30ca1072208561b730e8d75",
            "zoglin", "e67e18602e03035ad68967ce090235d8996663fb9ea47578d3a7ebbc42a5ccf9",
            "breeze", "a275728af7e6a29c88125b675a39d88ae9919bb61fdc200337fed6ab0c49d65c",
            "creaking", "77b5be72769ccff1a6cb77c5848e01d7e5704a3d349c0737ff93cb54d02380ac",
            "warden", "cf6481c7c435c34f21dff1043a4c7034c445a383a5435fa1f2a503a348afd62f",
            "wither", "ee280cefe946911ea90e87ded1b3e18330c63a23af5129dfcfe9a8e166588041",
            "ender_dragon", "6f3606ff94dd5275a7aa4e72473e6aafb1fe6b104338a051f067fbbcccc1a263"
    );

    // Fun mob variants
    public static final Map<String, String> VARIANT_MOB_HEADS = createOrderedMap(
            "black_cat", "22c1e81ff03e82a3e71e0cd5fbec607e11361089aa47f290d46c8a2c07460d92",
            "calico_cat", "340097271bb680fe981e859e8ba93fea28b813b1042bd277ea3329bec493eef3",
            "ginger_cat", "2113dbd3c6a078a17b4edb78ce07d836c38dace5027d4b0a83fd60e7ca7a0fcb",
            "jellie_cat", "a0db41376ca57df10fcb1539e86654eecfd36d3fe75e8176885e93185df280a5",
            "persian_cat", "ff40c746260ef91c96b27159795e87191ae7ce3d5f767bf8c74faad9689af25d",
            "ragdoll_cat", "dc7a45d25889e3fdf7797cb258e26d4e94f5bc13eef00795dafef2e83e0ab511",
            "siamese_cat", "d5b3f8ca4b3a555ccb3d194449808b4c9d783327197800d4d65974cc685af2ea",
            "tuxedo_cat", "4fd10c8e75f67398c47587d25fc146f311c053cc5d0aeab8790bce36ee88f5f8",
            "white_cat", "21d15ac9558e98b89aca89d3819503f1c5256c2197dd3c34df5aac4d72e7fbed",
            "snow_fox", "41436377eb4c4b4e39fb0e1ed8899fb61ee1814a9169b8d08729ef01dc85d1ba",
            "sleeping_fox", "797538c0e9a8c2c34bc20b03c62124b371e146615c59599b2e5399fd1ee8c082",
            "angry_bee", "e400223f1fa54741d421d7e8046409d5f3e15c7f4364b1b739940208f3b686d4",
            "blue_axolotl", "eef630657e4a279b0b7ea0f67905920af365f9c84ca9f34a32b53343ff629910",
            "cyan_axolotl", "e1c2d0c3b96ad45b466388e028b247aafe36b26b12c411ecb72e9b50ea21e52c",
            "gold_axolotl", "7f80cc1492e44668cccdb40178c3a6689e8dfc0d234e98553fb7debc26fcaeac",
            "wild_axolotl", "4d7efe02012cf31ae2708e7d7df079726575c7ee8504328175fe544708187dce",
            "cold_frog", "ce62e8a048d040eb0533ba26a866cd9c2d0928c931c50b4482ac3a3261fab6f0",
            "warm_frog", "f77314fa038ec31357845a93274b4dc884124686728ffe0ded9c35466aca0aab",
            "brown_panda", "c5d0d45bf992b072cf5c513e06beefe8bdc809c8150f3d14b883796a7b74e406",
            "playful_panda", "b6463e64ce29764db3cb46806cee606afc24bdf0ce14b6660c270a96c787426",
            "worried_panda", "c8e921c57e54dd07337ffba629e72caf3850d836b76562b1bc3bc5949f2d41d",
            "angry_wolf", "34bd1afebc1b631c899bb2751a212c3da8cfa967f2363e54d0ed53c8c4b439e9",
            "black_wolf", "ccaf1c50237cc7956dee2827804603a889885d8b7dc82c4b0613e61b674b2ffa",
            "snowy_wolf", "f3922135c3a445a22a77d612739937d51e6a0cd24791b1c7efef591ed7c7a243",
            "blue_parrot", "aca580b051c63be29da545a9aa7ff7e136df77a81c67dc1ee9e6170c14fb310",
            "cyan_parrot", "2b94f236c4a642eb2bcdc3589b9c3c4a0b5bd5df9cd5d68f37f8c83f8e3f1",
            "green_parrot", "ab9a36c5589f3a2e59c1caa9b3b88fada76732bdb4a7926388a8c088bbbcb",
            "charged_creeper", "44649bdf7ebd6c5476a928cf828f9c3b75d10bab8443a18ff31c748d8fe68e3d",
            "baby_happy_ghast", "239a64ecdce8a38d4d70ad65210496a59fb50d57c5acde89c9e9ef47545ff8c7",
            "oxidized_copper_golem", "d1e2791f850af92271763f32e3d440573952135c73083715665d7adcff9b06c9"
    );

    // Combined lookup map for all mob heads
    private static final Map<String, String> ALL_MOB_HEADS = new HashMap<>();

    // Vanilla GUI HUD & UI icons (minecraft:gui atlas)
    public static final Map<String, String> HUD_GUI_SPRITES = createOrderedMap(
            "heart", "hud/heart/full",
            "half_heart", "hud/heart/half",
            "hardcore_heart", "hud/heart/hardcore_full",
            "golden_heart", "hud/heart/absorbing_full",
            "poison_heart", "hud/heart/poisoned_full",
            "wither_heart", "hud/heart/withered_full",
            "frozen_heart", "hud/heart/frozen_full",
            "empty_heart", "hud/heart/container",
            "hunger", "hud/food_full",
            "half_hunger", "hud/food_half",
            "armor", "hud/armor_full",
            "half_armor", "hud/armor_half",
            "bubble", "hud/air",
            "checkmark", "icon/checkmark",
            "confirm", "container/beacon/confirm",
            "cross", "container/beacon/cancel",
            "music", "icon/music_notes",
            "ping", "icon/ping_5",
            "info", "icon/info",
            "news", "icon/news",
            "search", "icon/search",
            "link", "icon/link",
            "lit", "container/blast_furnace/lit_progress",
            "locked", "container/cartography_table/locked",
            "notification", "icon/unseen_notification",
            "globe", "icon/language"
    );

    // Vanilla Status Effect icons (minecraft:gui atlas, prefix mob_effect/)
    public static final Map<String, String> EFFECT_SPRITES = createOrderedMap(
            "speed", "mob_effect/speed",
            "slowness", "mob_effect/slowness",
            "haste", "mob_effect/haste",
            "mining_fatigue", "mob_effect/mining_fatigue",
            "strength", "mob_effect/strength",
            "instant_health", "mob_effect/instant_health",
            "instant_damage", "mob_effect/instant_damage",
            "jump_boost", "mob_effect/jump_boost",
            "nausea", "mob_effect/nausea",
            "regeneration", "mob_effect/regeneration",
            "resistance", "mob_effect/resistance",
            "fire_resistance", "mob_effect/fire_resistance",
            "water_breathing", "mob_effect/water_breathing",
            "invisibility", "mob_effect/invisibility",
            "blindness", "mob_effect/blindness",
            "night_vision", "mob_effect/night_vision",
            "hunger_effect", "mob_effect/hunger",
            "weakness", "mob_effect/weakness",
            "poison", "mob_effect/poison",
            "wither_effect", "mob_effect/wither",
            "health_boost", "mob_effect/health_boost",
            "absorption", "mob_effect/absorption",
            "saturation", "mob_effect/saturation",
            "glowing", "mob_effect/glowing",
            "levitation", "mob_effect/levitation",
            "luck", "mob_effect/luck",
            "unluck", "mob_effect/unluck",
            "slow_falling", "mob_effect/slow_falling",
            "conduit_power", "mob_effect/conduit_power",
            "dolphins_grace", "mob_effect/dolphins_grace",
            "bad_omen", "mob_effect/bad_omen",
            "hero_of_the_village", "mob_effect/hero_of_the_village",
            "darkness", "mob_effect/darkness",
            "trial_omen", "mob_effect/trial_omen",
            "raid_omen", "mob_effect/raid_omen",
            "wind_charged", "mob_effect/wind_charged",
            "weaving", "mob_effect/weaving",
            "oozing", "mob_effect/oozing",
            "infested", "mob_effect/infested"
    );

    // Vanilla Particles (minecraft:particles atlas — no prefix!)
    public static final Map<String, String> PARTICLE_SPRITES = createOrderedMap(
            "sparkle", "glint",
            "glow", "glow",
            "cherry_petal", "cherry_0",
            "leaf", "leaf_0",
            "pale_leaf", "pale_oak_0",
            "firefly", "firefly",
            "flame", "flame",
            "soul_flame", "soul_fire_flame",
            "lava_pop", "lava",
            "angry", "angry",
            "note", "note",
            "heart_pop", "heart",
            "gold_heart", "goldheart_0",
            "crit", "critical_hit",
            "enchant_crit", "enchanted_hit",
            "explosion", "explosion_7",
            "flash", "flash",
            "sonic_boom", "sonic_boom_7",
            "soul", "soul_3",
            "sculk_soul", "sculk_soul_3",
            "gust", "gust_5",
            "bubble_pop", "bubble_pop_2",
            "damage_heart", "damage",
            "shriek", "shriek",
            "vibration", "vibration",
            "spark", "spark_0"
    );

    // Vanilla Map Decorations (minecraft:map_decorations atlas)
    public static final Map<String, String> MAP_SPRITES = createOrderedMap(
            "mansion", "woodland_mansion",
            "monument", "ocean_monument",
            "trial_chambers", "trial_chambers",
            "village", "plains_village",
            "desert_village", "desert_village",
            "savanna_village", "savanna_village",
            "snowy_village", "snowy_village",
            "taiga_village", "taiga_village",
            "jungle_temple", "jungle_temple",
            "swamp_hut", "swamp_hut",
            "red_x", "red_x",
            "target_x", "target_x",
            "map_player", "player",
            "blue_marker", "blue_marker",
            "red_marker", "red_marker"
    );

    // Direct painting shortcuts (minecraft:paintings atlas)
    public static final Map<String, String> PAINTING_SPRITES = createOrderedMap(
            "kebab", "kebab",
            "aztec", "aztec",
            "creebet", "creebet",
            "skull_and_roses", "skull_and_roses",
            "sunflowers", "sunflowers",
            "pigscene", "pigscene",
            "meditative", "meditative",
            "humble", "humble",
            "baroque", "baroque",
            "donkey_kong", "donkey_kong",
            "burning_skull", "burning_skull",
            "bouquet", "bouquet",
            "owlemons", "owlemons",
            "prairie_ride", "prairie_ride",
            "tides", "tides",
            "lowmist", "lowmist",
            "graham", "graham",
            "wanderer", "wanderer",
            "courbet", "courbet",
            "wasteland", "wasteland"
    );

    public static final Set<String> ALL_VANILLA_PAINTINGS = new LinkedHashSet<>(List.of(
            "alban", "aztec", "aztec2", "back", "backyard", "baroque", "bomb", "bouquet",
            "burning_skull", "bust", "cavebird", "changing", "cotan", "courbet", "creebet",
            "donkey_kong", "earth", "endboss", "fern", "fighters", "finding", "fire", "graham",
            "humble", "kebab", "lowmist", "match", "meditative", "orb", "owlemons", "passage",
            "pigscene", "plant", "pointer", "pond", "pool", "prairie_ride", "sea", "skeleton",
            "skull_and_roses", "stage", "sunflowers", "sunset", "tides", "unpacked", "void",
            "wanderer", "wasteland", "water", "wind", "wither"
    ));

    public static final Set<String> BANNER_COLORS = new LinkedHashSet<>(List.of(
            "white", "light_gray", "gray", "black", "brown", "red", "orange", "yellow",
            "lime", "green", "cyan", "light_blue", "blue", "purple", "magenta", "pink"
    ));

    private static final Set<String> WOOD_TYPES = Set.of(
            "oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove",
            "cherry", "bamboo", "crimson", "warped", "pale_oak", "poplar"
    );

    private static final Set<String> UNRENDERABLE_ITEMS = Set.of(
            "shield", "player_head", "ender_chest"
    );

    private static final Map<String, String> ITEM_SPRITE_OVERRIDES = Map.ofEntries(
            Map.entry("crossbow", "item/crossbow_standby"),
            Map.entry("compass", "item/compass_16"),
            Map.entry("recovery_compass", "item/recovery_compass_16"),
            Map.entry("clock", "item/clock_00"),
            Map.entry("enchanted_golden_apple", "item/golden_apple"),
            Map.entry("debug_stick", "item/stick"),
            Map.entry("light", "item/light_15"),
            Map.entry("tipped_arrow", "item/arrow"),
            Map.entry("chain", "item/iron_chain")
    );

    private static final Set<String> ITEM_ATLAS_BLOCKS = Set.of(
            "cake", "campfire", "soul_campfire", "lantern", "soul_lantern", "bell",
            "flower_pot", "hopper", "cauldron", "brewing_stand", "repeater", "comparator",
            "iron_chain", "bamboo", "sugar_cane", "kelp", "seagrass", "string", "wheat",
            "nether_wart", "sweet_berries", "glow_berries", "cocoa_beans", "carrot",
            "potato", "beetroot", "melon_seeds", "pumpkin_seeds", "torchflower_seeds",
            "pitcher_pod", "pink_petals", "leaf_litter", "wildflowers", "firefly_bush",
            "pointed_dripstone", "barrier", "structure_void", "redstone",
            "flower_banner_pattern", "turtle_egg", "sniffer_egg", "sea_pickle"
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
            Map.entry("vault", "block/vault_front_off"),
            Map.entry("sandstone", "block/sandstone"),
            Map.entry("red_sandstone", "block/red_sandstone"),
            Map.entry("quartz_block", "block/quartz_block_side"),
            Map.entry("smooth_quartz", "block/quartz_block_bottom"),
            Map.entry("purpur_block", "block/purpur_block"),
            Map.entry("azalea", "block/azalea_side"),
            Map.entry("flowering_azalea", "block/flowering_azalea_side"),
            Map.entry("command_block", "block/command_block_front"),
            Map.entry("chain_command_block", "block/chain_command_block_front"),
            Map.entry("repeating_command_block", "block/repeating_command_block_front"),
            Map.entry("chipped_anvil", "block/chipped_anvil_top"),
            Map.entry("damaged_anvil", "block/damaged_anvil_top"),
            Map.entry("daylight_detector", "block/daylight_detector_side"),
            Map.entry("dirt_path", "block/dirt_path_side"),
            Map.entry("dried_ghast", "block/dried_ghast_hydration_0_top"),
            Map.entry("enchanting_table", "block/enchanting_table_side"),
            Map.entry("end_portal_frame", "block/end_portal_frame_side"),
            Map.entry("honey_block", "block/honey_block_side"),
            Map.entry("jigsaw", "block/jigsaw_top"),
            Map.entry("large_fern", "block/large_fern_top"),
            Map.entry("lilac", "block/lilac_top"),
            Map.entry("magma_block", "block/magma"),
            Map.entry("mangrove_roots", "block/mangrove_roots_side"),
            Map.entry("muddy_mangrove_roots", "block/muddy_mangrove_roots_side"),
            Map.entry("ochre_froglight", "block/ochre_froglight_side"),
            Map.entry("pearlescent_froglight", "block/pearlescent_froglight_side"),
            Map.entry("verdant_froglight", "block/verdant_froglight_side"),
            Map.entry("peony", "block/peony_top"),
            Map.entry("rose_bush", "block/rose_bush_top"),
            Map.entry("purpur_pillar", "block/purpur_pillar_side"),
            Map.entry("quartz_pillar", "block/quartz_pillar_side"),
            Map.entry("reinforced_deepslate", "block/reinforced_deepslate_side"),
            Map.entry("scaffolding", "block/scaffolding_side"),
            Map.entry("shelf_mushroom", "block/shelf_mushroom_particle"),
            Map.entry("smooth_red_sandstone", "block/red_sandstone_top"),
            Map.entry("smooth_sandstone", "block/sandstone_top"),
            Map.entry("snow_block", "block/snow"),
            Map.entry("sunflower", "block/sunflower_front"),
            Map.entry("suspicious_gravel", "block/suspicious_gravel_0"),
            Map.entry("suspicious_sand", "block/suspicious_sand_0"),
            Map.entry("tall_grass", "block/tall_grass_top"),
            Map.entry("target", "block/target_side")
    );

    static {
        ALL_MOB_HEADS.putAll(PASSIVE_MOB_HEADS);
        ALL_MOB_HEADS.putAll(HOSTILE_MOB_HEADS);
        ALL_MOB_HEADS.putAll(VARIANT_MOB_HEADS);
    }

    private SpriteUtil() {}

    private static Map<String, String> createOrderedMap(String... kv) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(kv[i], kv[i + 1]);
        }
        return Collections.unmodifiableMap(map);
    }

    public static boolean containsSprite(String text) {
        if (text == null || !text.contains(":")) return false;
        List<int[]> urlSpans = findUrlSpans(text);
        Matcher m = TOKEN_PATTERN.matcher(text);
        while (m.find()) {
            if (overlapsUrl(urlSpans, m.start(), m.end())) continue;
            if (resolveSprite(m.group(1)) != null) return true;
        }
        return false;
    }

    public static boolean containsEmojiOrSprite(String text) {
        if (text == null || text.isEmpty()) return false;
        if (containsSprite(text)) return true;
        Chat chat = Chat.getInstance();
        if (chat != null && chat.getEmojiManager() != null) {
            for (Emojis.EmojiEntry entry : chat.getEmojiManager().getEntries()) {
                if (text.contains(entry.token())) return true;
            }
        }
        return false;
    }

    /**
     * Applies classic emojis (from emojis.yml) AND Minecraft 26.x sprites onto an Adventure Component,
     * preserving existing formatting, colors, and newlines.
     */
    public static Component applyEmojisAndSprites(Component input, int maxSprites) {
        if (input == null) return Component.empty();
        Component out = input;
        Chat chat = Chat.getInstance();
        if (chat != null && chat.getEmojiManager() != null) {
            out = chat.getEmojiManager().applyEmojis(out, false);
        }
        return applySprites(out, maxSprites);
    }

    public static Component applySprites(Component input, int maxReplacements) {
        return applySprites(input, maxReplacements, null);
    }

    public static Component applySprites(Component input, int maxReplacements, Player viewer) {
        if (input == null) return Component.empty();
        AtomicInteger count = new AtomicInteger(0);
        return applySpritesRecursive(input, maxReplacements, viewer, count);
    }

    private static Component applySpritesRecursive(Component comp, int maxReplacements, Player viewer, AtomicInteger count) {
        // Never corrupt clickable URL or command link components
        if (comp.clickEvent() != null) {
            String actionName = String.valueOf(comp.clickEvent().action());
            if ("open_url".equalsIgnoreCase(actionName) || "run_command".equalsIgnoreCase(actionName)) {
                return comp;
            }
        }

        List<Component> origChildren = comp.children();
        List<Component> newChildren = null;
        if (!origChildren.isEmpty()) {
            newChildren = new ArrayList<>(origChildren.size());
            boolean childChanged = false;
            for (Component child : origChildren) {
                Component replaced = applySpritesRecursive(child, maxReplacements, viewer, count);
                if (replaced != child) childChanged = true;
                newChildren.add(replaced);
            }
            if (!childChanged) newChildren = null;
        }

        if (comp instanceof TextComponent tc && count.get() < maxReplacements) {
            String content = tc.content();
            if (!content.isEmpty() && content.indexOf(':') >= 0) {
                List<int[]> urlSpans = findUrlSpans(content);
                Matcher m = TOKEN_PATTERN.matcher(content);
                List<Component> parts = null;
                int lastEnd = 0;

                while (m.find() && count.get() < maxReplacements) {
                    if (overlapsUrl(urlSpans, m.start(), m.end())) {
                        continue;
                    }
                    String token = m.group(1);
                    Component sprite = resolveSprite(token, viewer);
                    if (sprite == null) {
                        continue;
                    }
                    if (parts == null) parts = new ArrayList<>();
                    if (m.start() > lastEnd) {
                        parts.add(Component.text(content.substring(lastEnd, m.start())));
                    }
                    parts.add(sprite);
                    lastEnd = m.end();
                    count.incrementAndGet();
                }

                if (parts != null) {
                    if (lastEnd < content.length()) {
                        parts.add(Component.text(content.substring(lastEnd)));
                    }
                    TextComponent.Builder builder = Component.text().style(tc.style());
                    for (Component part : parts) {
                        builder.append(part);
                    }
                    List<Component> childrenToAppend = newChildren != null ? newChildren : origChildren;
                    for (Component child : childrenToAppend) {
                        builder.append(child);
                    }
                    return builder.build();
                }
            }
        }

        if (newChildren != null) {
            return comp.children(newChildren);
        }
        return comp;
    }

    private static List<int[]> findUrlSpans(String text) {
        if (!text.contains("://") && !text.contains("www.") && !text.contains("WWW.")) {
            return Collections.emptyList();
        }
        List<int[]> spans = null;
        Matcher m = URL_PATTERN.matcher(text);
        while (m.find()) {
            if (spans == null) spans = new ArrayList<>();
            spans.add(new int[]{m.start(), m.end()});
        }
        return spans != null ? spans : Collections.emptyList();
    }

    private static boolean overlapsUrl(List<int[]> spans, int start, int end) {
        for (int[] span : spans) {
            if (start < span[1] && end > span[0]) return true;
        }
        return false;
    }

    public static Component resolveSprite(String token) {
        return resolveSprite(token, null);
    }

    public static Component resolveSprite(String token, Player viewer) {
        if (token == null || token.isEmpty()) return null;

        // 1. Explicit :head:<username>:
        if (token.regionMatches(true, 0, "head:", 0, 5)) {
            String playerName = token.substring(5);
            if (!playerName.matches("[A-Za-z0-9_]{3,16}")) return null;
            return untinted(Component.object(ObjectContents.playerHead(playerName)))
                    .hoverEvent(HoverEvent.showText(Component.text(playerName)));
        }

        String rawLower = token.toLowerCase(Locale.ROOT);
        String lower = SHORTCUTS.getOrDefault(rawLower, INTERNAL_ALIASES.getOrDefault(rawLower, rawLower));

        // 2. Mob face head textures
        String mobHash = ALL_MOB_HEADS.get(lower);
        if (mobHash != null) {
            return untinted(Component.object(buildTextureHead(lower, mobHash)))
                    .hoverEvent(HoverEvent.showText(Component.text(":" + rawLower + ":")));
        }

        // 3. Chest head fallback (vanilla chest has no flat block/item texture)
        if (lower.equals("chest") || lower.equals("trapped_chest")) {
            return untinted(Component.object(ObjectContents.playerHead("MHF_Chest")))
                    .hoverEvent(HoverEvent.showText(Component.text(":" + rawLower + ":")));
        }

        // 4. Vanilla GUI HUD / UI icons
        String guiSprite = HUD_GUI_SPRITES.get(lower);
        if (guiSprite != null) {
            return untinted(Component.object(ObjectContents.sprite(GUI_ATLAS, Key.key("minecraft", guiSprite))))
                    .hoverEvent(HoverEvent.showText(Component.text(":" + rawLower + ":")));
        }

        // 5. Vanilla Status Effect icons
        String effectSprite = EFFECT_SPRITES.get(lower);
        if (effectSprite != null) {
            return untinted(Component.object(ObjectContents.sprite(GUI_ATLAS, Key.key("minecraft", effectSprite))))
                    .hoverEvent(HoverEvent.showText(Component.text(":" + rawLower + ":")));
        }

        // 6. Vanilla Particle sprites
        String particleSprite = PARTICLE_SPRITES.get(lower);
        if (particleSprite != null) {
            return untinted(Component.object(ObjectContents.sprite(PARTICLES_ATLAS, Key.key("minecraft", particleSprite))))
                    .hoverEvent(HoverEvent.showText(Component.text(":" + rawLower + ":")));
        }

        // 7. Vanilla Map Decoration sprites
        String mapSprite = MAP_SPRITES.get(lower);
        if (mapSprite != null) {
            return untinted(Component.object(ObjectContents.sprite(MAP_ATLAS, Key.key("minecraft", mapSprite))))
                    .hoverEvent(HoverEvent.showText(Component.text(":" + rawLower + ":")));
        }

        // 8. Vanilla Paintings (direct shortcuts or :painting_<name>:)
        String paintingSprite = PAINTING_SPRITES.get(lower);
        if (paintingSprite != null) {
            return untinted(Component.object(ObjectContents.sprite(PAINTINGS_ATLAS, Key.key("minecraft", paintingSprite))))
                    .hoverEvent(HoverEvent.showText(Component.text(":" + rawLower + ":")));
        }
        if (lower.startsWith("painting_")) {
            String pName = lower.substring("painting_".length());
            if (ALL_VANILLA_PAINTINGS.contains(pName)) {
                return untinted(Component.object(ObjectContents.sprite(PAINTINGS_ATLAS, Key.key("minecraft", pName))))
                        .hoverEvent(HoverEvent.showText(Component.text(":" + rawLower + ":")));
            }
        }

        // 9. Vanilla Material items & blocks (with missing-texture safety net)
        Material mat = Material.matchMaterial(lower);
        if (mat != null && !mat.isAir() && mat.isItem()) {
            String key = mat.getKey().getKey();
            if (!UNRENDERABLE_ITEMS.contains(key)) {
                Component resolved = resolveMaterialSprite(mat, key);
                if (resolved != null) {
                    return untinted(resolved).hoverEvent(HoverEvent.showText(Component.text(":" + rawLower + ":")));
                }
            }
        }

        // 10. :username: or :nickname: -> player head for visible online (including Essentials nicknames) or known players
        if (token.matches("[A-Za-z0-9_]{2,24}")) {
            Player online = resolveOnlinePlayer(token, viewer);
            if (online != null) {
                return untinted(Component.object(ObjectContents.playerHead(online.getName())))
                        .hoverEvent(HoverEvent.showText(Component.text(online.getName())));
            }
            if (token.length() >= 3 && token.length() <= 16) {
                OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(token);
                if (cached != null && cached.getName() != null) {
                    return untinted(Component.object(ObjectContents.playerHead(cached.getName())))
                            .hoverEvent(HoverEvent.showText(Component.text(cached.getName())));
                }
            }
        }

        return null;
    }

    private static Component untinted(Component sprite) {
        return sprite.color(NamedTextColor.WHITE);
    }

    private static boolean isVanished(Player candidate, Object essentials) {
        if (candidate == null) return true;
        try {
            for (MetadataValue meta : candidate.getMetadata("vanished")) {
                if (meta.asBoolean()) return true;
            }
        } catch (Throwable ignored) {}

        if (essentials != null) {
            try {
                Object user = essentials.getClass().getMethod("getUser", Player.class).invoke(essentials, candidate);
                if (user != null) {
                    Object vanished = user.getClass().getMethod("isVanished").invoke(user);
                    if (Boolean.TRUE.equals(vanished)) return true;
                    Object hidden = user.getClass().getMethod("isHidden").invoke(user);
                    if (Boolean.TRUE.equals(hidden)) return true;
                }
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private static Player resolveOnlinePlayer(String token, Player viewer) {
        Object essentials = Bukkit.getPluginManager().getPlugin("Essentials");

        Player exact = Bukkit.getPlayerExact(token);
        if (exact != null && !isVanished(exact, essentials) && (viewer == null || viewer.canSee(exact))) {
            return exact;
        }

        for (Player candidate : Bukkit.getOnlinePlayers()) {
            if (isVanished(candidate, essentials)) continue;
            if (viewer != null && !viewer.canSee(candidate)) continue;

            // Check EssentialsX nickname directly (most reliable for /nick)
            if (essentials != null) {
                String essNick = getEssentialsNickname(essentials, candidate);
                if (essNick != null && essNick.equalsIgnoreCase(token)) {
                    return candidate;
                }
            }

            // Fallback: Adventure displayName() stripped of colors, ~, and [Rank] prefixes
            String plainDisplay = PlainTextComponentSerializer.plainText().serialize(candidate.displayName());
            String cleaned = cleanNickname(plainDisplay);
            if (cleaned.equalsIgnoreCase(token)) {
                return candidate;
            }
        }
        return null;
    }

    private static String getEssentialsNickname(Object essentials, Player player) {
        try {
            Object user = essentials.getClass().getMethod("getUser", Player.class).invoke(essentials, player);
            if (user == null) return null;
            Object nickObj = user.getClass().getMethod("getNickname").invoke(user);
            if (nickObj instanceof String nick && !nick.isEmpty()) {
                return cleanNickname(nick);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static String cleanNickname(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String s = raw;
        // Strip legacy §x§R§R§G§G§B§B, &#RRGGBB, #RRGGBB, &c / §c, MiniMessage <...>
        s = s.replaceAll("(?i)[&§]x([&§][0-9a-f]){6}", "");
        s = s.replaceAll("(?i)[&§]#[0-9a-f]{6}", "");
        s = s.replaceAll("(?i)[&§][0-9a-fk-or]", "");
        s = s.replaceAll("<[^>]+>", "");
        s = s.trim();
        // Strip leading [Rank] prefix if present
        while (s.startsWith("[") && s.contains("]")) {
            s = s.substring(s.indexOf(']') + 1).trim();
        }
        if (s.startsWith("~")) {
            s = s.substring(1).trim();
        }
        // If there's a trailing tag or space, take first word as nickname
        int space = s.indexOf(' ');
        if (space > 0) {
            s = s.substring(0, space);
        }
        return s;
    }

    private static Component resolveMaterialSprite(Material mat, String key) {
        // Waxed copper blocks share the exact unwaxed texture
        if (key.startsWith("waxed_")) {
            key = key.substring("waxed_".length());
        }

        // Explicit item texture overrides (animated/stateful items)
        String itemOverride = ITEM_SPRITE_OVERRIDES.get(key);
        if (itemOverride != null) {
            return Component.object(ObjectContents.sprite(ITEMS_ATLAS, Key.key("minecraft", itemOverride)));
        }

        // Colored banners -> crisp map_decorations banner sprite
        if (key.endsWith("_banner")) {
            String color = key.substring(0, key.length() - "_banner".length());
            if (BANNER_COLORS.contains(color)) {
                return Component.object(ObjectContents.sprite(MAP_ATLAS, Key.key("minecraft", key)));
            }
        }

        // Glass panes -> matching glass block texture
        if (key.equals("glass_pane")) {
            return Component.object(ObjectContents.sprite(BLOCKS_ATLAS, Key.key("minecraft", "block/glass")));
        }
        if (key.endsWith("_stained_glass_pane")) {
            String base = key.substring(0, key.length() - "_pane".length());
            return Component.object(ObjectContents.sprite(BLOCKS_ATLAS, Key.key("minecraft", "block/" + base)));
        }

        // Carpets & beds -> matching wool texture
        if (key.endsWith("_carpet") && !key.equals("moss_carpet") && !key.equals("pale_moss_carpet")) {
            String color = key.substring(0, key.length() - "_carpet".length());
            if (BANNER_COLORS.contains(color)) {
                return Component.object(ObjectContents.sprite(BLOCKS_ATLAS, Key.key("minecraft", "block/" + color + "_wool")));
            }
        }
        if (key.endsWith("_bed")) {
            String color = key.substring(0, key.length() - "_bed".length());
            if (BANNER_COLORS.contains(color)) {
                return Component.object(ObjectContents.sprite(BLOCKS_ATLAS, Key.key("minecraft", "block/" + color + "_wool")));
            }
        }

        // Infested blocks share their normal stone texture; *_wood -> *_log; *_hyphae -> *_stem
        if (key.startsWith("infested_")) {
            key = key.substring("infested_".length());
        }
        if (key.endsWith("_wood")) {
            return Component.object(ObjectContents.sprite(BLOCKS_ATLAS, Key.key("minecraft", "block/" + key.substring(0, key.length() - "_wood".length()) + "_log")));
        }
        if (key.endsWith("_hyphae")) {
            return Component.object(ObjectContents.sprite(BLOCKS_ATLAS, Key.key("minecraft", "block/" + key.substring(0, key.length() - "_hyphae".length()) + "_stem")));
        }

        // Standard items / item-atlas blocks
        if (useItemAtlas(mat, key)) {
            return Component.object(ObjectContents.sprite(ITEMS_ATLAS, Key.key("minecraft", "item/" + key)));
        }

        // Multi-part blocks (stairs, slabs, fences, buttons, pressure plates, walls) -> base material texture
        String derived = deriveMultipartBlockTexture(key);
        if (derived != null) {
            return Component.object(ObjectContents.sprite(BLOCKS_ATLAS, Key.key("minecraft", derived)));
        }

        String spritePath = BLOCK_SPRITE_OVERRIDES.getOrDefault(key, "block/" + key);
        return Component.object(ObjectContents.sprite(BLOCKS_ATLAS, Key.key("minecraft", spritePath)));
    }

    private static String deriveMultipartBlockTexture(String key) {
        String[] suffixes = {"_stairs", "_slab", "_fence_gate", "_fence", "_button", "_pressure_plate", "_wall"};
        String base = null;
        for (String suffix : suffixes) {
            if (key.endsWith(suffix)) {
                base = key.substring(0, key.length() - suffix.length());
                break;
            }
        }
        if (base == null || base.isEmpty()) return null;

        if (WOOD_TYPES.contains(base)) {
            return "block/" + base + "_planks";
        }
        if (base.equals("brick")) return "block/bricks";
        if (base.equals("nether_brick")) return "block/nether_bricks";
        if (base.equals("red_nether_brick")) return "block/red_nether_bricks";
        if (base.equals("end_stone_brick")) return "block/end_stone_bricks";
        if (base.equals("stone_brick")) return "block/stone_bricks";
        if (base.equals("mossy_stone_brick")) return "block/mossy_stone_bricks";
        if (base.equals("deepslate_brick")) return "block/deepslate_bricks";
        if (base.equals("deepslate_tile")) return "block/deepslate_tiles";
        if (base.equals("polished_blackstone_brick")) return "block/polished_blackstone_bricks";
        if (base.equals("mud_brick")) return "block/mud_bricks";
        if (base.equals("tuff_brick")) return "block/tuff_bricks";
        if (base.equals("resin_brick")) return "block/resin_bricks";
        if (base.equals("prismarine_brick")) return "block/prismarine_bricks";
        if (base.equals("quartz")) return "block/quartz_block_side";
        if (base.equals("smooth_quartz")) return "block/quartz_block_bottom";
        if (base.equals("purpur")) return "block/purpur_block";
        if (base.equals("bamboo_mosaic")) return "block/bamboo_mosaic";
        if (base.equals("heavy_weighted")) return "block/iron_block";
        if (base.equals("light_weighted")) return "block/gold_block";
        if (base.equals("smooth_sandstone")) return "block/sandstone_top";
        if (base.equals("smooth_red_sandstone")) return "block/red_sandstone_top";

        return BLOCK_SPRITE_OVERRIDES.getOrDefault(base, "block/" + base);
    }

    private static PlayerHeadObjectContents buildTextureHead(String id, String textureHash) {
        return HEAD_CACHE.computeIfAbsent(id, k -> {
            String json = "{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + textureHash + "\"}}}";
            String base64 = Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
            UUID uuid = UUID.nameUUIDFromBytes(("evergreen_sprite_" + k).getBytes(StandardCharsets.UTF_8));
            return ObjectContents.playerHead()
                    .id(uuid)
                    .hat(true)
                    .profileProperty(PlayerHeadObjectContents.property("textures", base64))
                    .build();
        });
    }

    private static boolean useItemAtlas(Material mat, String key) {
        if (!mat.isBlock()) return true;
        if (ITEM_ATLAS_BLOCKS.contains(key)) return true;
        if (key.equals("jack_o_lantern") || key.equals("sea_lantern")) return false;
        return key.endsWith("_door")
                || key.endsWith("_sign")
                || key.endsWith("_candle")
                || key.endsWith("_lantern")
                || key.endsWith("_chain");
    }
}
