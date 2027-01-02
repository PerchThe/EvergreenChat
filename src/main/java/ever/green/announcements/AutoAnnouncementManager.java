package ever.green.announcements;

import ever.green.Chat;
import ever.green.util.FormatUtil;
import ever.green.util.SpriteUtil;
import me.clip.placeholderapi.PlaceholderAPI;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Literal 1:1 consolidation of InfiniteAnnouncements inside EvergreenChat.
 * - Migrates and reads the exact SQLite table `infiniteannouncements_player_preference`
 *   so zero players lose their announcement toggle state.
 * - Preserves exact YAML formats, /ia command, permissions, and %infiniteannouncements_toggle_*% PAPI placeholders.
 * - Adds native EvergreenChat :item: / :emoji: sprite support in announcements.
 */
public class AutoAnnouncementManager implements Listener {

    private final Chat plugin;
    private final Map<UUID, Boolean> announcementMuted = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> soundMuted = new ConcurrentHashMap<>();
    private final List<AnnouncementEntry> announcements = new ArrayList<>();
    private final Map<String, CustomPlaceholder> customPlaceholders = new LinkedHashMap<>();
    private final List<BukkitTask> tasks = new ArrayList<>();
    private final Map<UUID, List<ActiveBossBar>> activeBossBars = new ConcurrentHashMap<>();
    private volatile Map<String, Sound> legacySoundCache;
    private final Random random = new Random();

    private File dbFile;
    private YamlConfiguration mainConfig;
    private YamlConfiguration announcementsConfig;
    private YamlConfiguration placeholdersConfig;
    private YamlConfiguration languageConfig;

    public AutoAnnouncementManager(Chat plugin) {
        this.plugin = plugin;
        initDatabase();
        reload();
        for (Player p : Bukkit.getOnlinePlayers()) {
            loadPlayerPreferences(p.getUniqueId());
        }
    }

    private void migrateLegacyFile(File target, String legacyRel) {
        if (target.exists()) return;
        File legacy = new File(plugin.getDataFolder().getParentFile(), legacyRel);
        if (legacy.exists()) {
            try {
                target.getParentFile().mkdirs();
                Files.copy(legacy.toPath(), target.toPath());
                plugin.getLogger().info("[Announcements] Migrated " + legacyRel + " -> " + target.getName());
            } catch (IOException e) {
                plugin.getLogger().warning("[Announcements] Failed to migrate " + legacyRel + ": " + e.getMessage());
            }
        }
    }

    private void initDatabase() {
        dbFile = new File(plugin.getDataFolder(), "announcements.db");
        migrateLegacyFile(dbFile, "Infiniteannouncements/infiniteannouncements.db");
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            plugin.getLogger().severe("[Announcements] SQLite JDBC driver not found: " + e.getMessage());
        }
        try (Connection conn = openConnection(); Statement st = conn.createStatement()) {
            st.execute("PRAGMA journal_mode = WAL;");
            st.execute("CREATE TABLE IF NOT EXISTS infiniteannouncements_player_preference ("
                    + "uuid TEXT PRIMARY KEY, "
                    + "toggle BOOL NOT NULL DEFAULT FALSE, "
                    + "toggle_sound BOOL NOT NULL DEFAULT FALSE)");
        } catch (SQLException e) {
            plugin.getLogger().severe("[Announcements] Failed to initialize announcements.db: " + e.getMessage());
        }
    }

    private Connection openConnection() throws SQLException {
        Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
        try (Statement st = conn.createStatement()) {
            st.execute("PRAGMA busy_timeout = 5000;");
        }
        return conn;
    }

    public void reload() {
        stopTasks();
        announcements.clear();
        customPlaceholders.clear();

        File mainFile = new File(plugin.getDataFolder(), "announcements_config.yml");
        File annFile = new File(plugin.getDataFolder(), "announcements.yml");
        File phFile = new File(plugin.getDataFolder(), "announcement_placeholders.yml");
        File langFile = new File(plugin.getDataFolder(), "announcement_language.yml");

        migrateLegacyFile(mainFile, "Infiniteannouncements/config.yml");
        migrateLegacyFile(annFile, "Infiniteannouncements/announcements.yml");
        migrateLegacyFile(phFile, "Infiniteannouncements/placeholders.yml");
        migrateLegacyFile(langFile, "Infiniteannouncements/language.yml");

        ensureDefaultMainConfig(mainFile);
        ensureDefaultLanguage(langFile);
        if (!annFile.exists()) {
            YamlConfiguration def = new YamlConfiguration();
            def.createSection("Announcements");
            try { def.save(annFile); } catch (IOException ignored) {}
        }
        if (!phFile.exists()) {
            YamlConfiguration def = new YamlConfiguration();
            def.createSection("Placeholders");
            try { def.save(phFile); } catch (IOException ignored) {}
        }

        mainConfig = YamlConfiguration.loadConfiguration(mainFile);
        announcementsConfig = YamlConfiguration.loadConfiguration(annFile);
        placeholdersConfig = YamlConfiguration.loadConfiguration(phFile);
        languageConfig = YamlConfiguration.loadConfiguration(langFile);

        loadPlaceholders();
        loadAnnouncements();
        plugin.getLogger().info("[Announcements] Loaded " + announcements.size() + " scheduled announcements.");
    }

    private void ensureDefaultMainConfig(File file) {
        if (file.exists()) return;
        YamlConfiguration def = new YamlConfiguration();
        def.set("announcement.enable", true);
        def.set("announcement.random", false);
        def.set("announcement.interval", 600);
        try { def.save(file); } catch (IOException ignored) {}
    }

    private void ensureDefaultLanguage(File file) {
        if (file.exists()) return;
        YamlConfiguration def = new YamlConfiguration();
        def.set("messages.prefix", "");
        def.set("messages.true", "True");
        def.set("messages.false", "False");
        def.set("messages.player-not-found", "&cPlayer &e%player% &cnot found.");
        def.set("messages.invalid-usage", "&cInvalid usage! &7Command: &e%command%");
        def.set("command.no-permission", "&cYou do not have permission to do that.");
        def.set("command.reload", "&aAnnouncements reloaded.");
        def.set("command.toggle-on", "");
        def.set("command.toggle-off", "");
        def.set("command.toggle-sound-on", "");
        def.set("command.toggle-sound-off", "");
        try { def.save(file); } catch (IOException ignored) {}
    }

    private void loadPlaceholders() {
        ConfigurationSection sec = placeholdersConfig.getConfigurationSection("Placeholders");
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            ConfigurationSection sub = sec.getConfigurationSection(key);
            if (sub == null) continue;
            String text = sub.getString("Text", "");
            String hover = sub.getString("Hover", "");
            String clickType = sub.getString("Click.Type", "");
            String clickContent = sub.getString("Click.Content", "");
            customPlaceholders.put("%%" + key + "%%", new CustomPlaceholder("%%" + key + "%%", text, hover, clickType, clickContent));
        }
    }

    private void loadAnnouncements() {
        ConfigurationSection root = announcementsConfig.getConfigurationSection("Announcements");
        if (root == null) return;

        List<AnnouncementEntry> eligible = new ArrayList<>();
        for (String id : root.getKeys(false)) {
            ConfigurationSection sec = root.getConfigurationSection(id);
            if (sec == null) continue;
            int interval = sec.getInt("interval", 30);
            List<String> worlds = sec.getStringList("worlds");
            String permission = sec.getString("permission", null);
            if (permission != null && permission.isEmpty()) permission = null;
            String sound = sec.getString("sound", null);
            if (sound != null && sound.isEmpty()) sound = null;
            float volume = (float) sec.getDouble("volume", 1.0);
            float pitch = (float) sec.getDouble("pitch", 1.0);
            List<String> lines = sec.getStringList("lines");
            String typeStr = sec.getString("type", "CHAT").toUpperCase(Locale.ROOT);
            String bbColor = sec.getString("bossbar.color", "RED");
            String bbStyle = sec.getString("bossbar.style", "PROGRESS");
            float bbProgress = 1.0f;
            try { bbProgress = Float.parseFloat(sec.getString("bossbar.progress", "1.0")); } catch (Exception ignored) {}
            bbProgress = Math.max(0.0f, Math.min(1.0f, bbProgress));
            int bbTime = Math.max(1, Math.min(60, sec.getInt("bossbar.interval", 5)));
            Instant expiresAt = parseExpiry(sec.getString("expires-at", null), id);
            boolean bypassIgnore = sec.getBoolean("bypass-ignore", false);

            AnnouncementEntry entry = new AnnouncementEntry(id, interval, worlds, permission, sound, volume, pitch,
                    lines, typeStr, bbColor, bbStyle, bbProgress, bbTime, expiresAt, bypassIgnore);
            announcements.add(entry);
            if (interval >= 1 && !entry.isExpired()) {
                eligible.add(entry);
            }
        }

        boolean globalMode = mainConfig.getBoolean("announcement.enable", true);
        if (!globalMode) {
            for (AnnouncementEntry entry : eligible) {
                long periodTicks = entry.interval * 20L;
                BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
                    if (!entry.isExpired()) {
                        broadcast(entry);
                    }
                }, periodTicks, periodTicks);
                tasks.add(task);
            }
            return;
        }

        if (eligible.isEmpty()) return;

        boolean randomOrder = mainConfig.getBoolean("announcement.random", false);
        if (mainConfig.isConfigurationSection("announcement.interval")) {
            ConfigurationSection groups = mainConfig.getConfigurationSection("announcement.interval");
            if (groups != null) {
                for (String groupId : groups.getKeys(false)) {
                    int secInterval = Math.max(1, groups.getInt(groupId + ".interval", 600));
                    List<AnnouncementEntry> groupList = new ArrayList<>();
                    for (String annId : groups.getStringList(groupId + ".announcement")) {
                        findById(annId).ifPresent(groupList::add);
                    }
                    scheduleGroup(groupList, secInterval, randomOrder);
                }
            }
        } else {
            int secInterval = Math.max(1, mainConfig.getInt("announcement.interval", 600));
            scheduleGroup(eligible, secInterval, randomOrder);
        }
    }

    private void scheduleGroup(List<AnnouncementEntry> list, int intervalSeconds, boolean randomOrder) {
        if (list.isEmpty()) return;
        int[] index = new int[]{-1};
        long ticks = intervalSeconds * 20L;
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (Bukkit.getOnlinePlayers().isEmpty()) return;
            if (randomOrder) {
                List<AnnouncementEntry> active = new ArrayList<>(list.size());
                for (AnnouncementEntry e : list) {
                    if (!e.isExpired()) active.add(e);
                }
                if (active.isEmpty()) return;
                broadcast(active.get(random.nextInt(active.size())));
            } else {
                int size = list.size();
                for (int tries = 0; tries < size; tries++) {
                    index[0] = (index[0] + 1) % size;
                    AnnouncementEntry candidate = list.get(index[0]);
                    if (!candidate.isExpired()) {
                        broadcast(candidate);
                        return;
                    }
                }
            }
        }, ticks, ticks);
        tasks.add(task);
    }

    private Instant parseExpiry(String raw, String id) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim();
        try {
            return Instant.parse(s);
        } catch (Exception ignored) {}
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (Exception ignored) {}
        try {
            return LocalDateTime.parse(s).atZone(ZoneId.systemDefault()).toInstant();
        } catch (Exception ignored) {}
        try {
            return LocalDate.parse(s).atStartOfDay(ZoneId.systemDefault()).toInstant();
        } catch (Exception ignored) {}
        plugin.getLogger().warning("[Announcements] Could not parse expires-at '" + s + "' for announcement " + id);
        return null;
    }

    public void stopTasks() {
        for (BukkitTask task : tasks) {
            try { task.cancel(); } catch (Throwable ignored) {}
        }
        tasks.clear();
        clearAllBossBars();
    }

    public void shutdown() {
        stopTasks();
        announcementMuted.clear();
        soundMuted.clear();
    }

    private void clearBossBars(UUID uuid) {
        List<ActiveBossBar> bars = activeBossBars.remove(uuid);
        if (bars == null) return;
        Player player = Bukkit.getPlayer(uuid);
        synchronized (bars) {
            for (ActiveBossBar active : bars) {
                try {
                    if (active.hideTask != null) active.hideTask.cancel();
                } catch (Throwable ignored) {}
                if (player != null && player.isOnline()) {
                    try {
                        player.hideBossBar(active.bar);
                    } catch (Throwable ignored) {}
                }
            }
            bars.clear();
        }
    }

    private void clearAllBossBars() {
        for (UUID uuid : new ArrayList<>(activeBossBars.keySet())) {
            clearBossBars(uuid);
        }
        activeBossBars.clear();
    }

    public List<AnnouncementEntry> getAnnouncements() {
        return Collections.unmodifiableList(announcements);
    }

    public Optional<AnnouncementEntry> findById(String id) {
        for (AnnouncementEntry entry : announcements) {
            if (entry.id.equalsIgnoreCase(id)) return Optional.of(entry);
        }
        return Optional.empty();
    }

    public void broadcast(AnnouncementEntry entry) {
        if (entry == null || entry.isExpired()) return;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (entry.permission != null && !player.hasPermission(entry.permission)) continue;
            if (!entry.worlds.isEmpty() && !entry.worlds.contains(player.getWorld().getName())) continue;
            if (!entry.bypassIgnore && isAnnouncementMuted(player.getUniqueId())) continue;
            sendToPlayer(player, entry);
        }
    }

    public void sendToPlayer(Player player, AnnouncementEntry entry) {
        if (entry.sound != null && !isSoundMuted(player.getUniqueId())) {
            playSound(player, entry.sound, entry.volume, entry.pitch);
        }
        switch (entry.type) {
            case "ACTIONBAR" -> {
                if (!entry.lines.isEmpty()) {
                    Component comp = renderLine(player, entry.lines.get(0));
                    player.sendActionBar(comp);
                }
            }
            case "BOSSBAR" -> {
                if (!entry.lines.isEmpty()) {
                    BossBar.Color color;
                    BossBar.Overlay overlay;
                    try { color = BossBar.Color.valueOf(entry.bossBarColor.toUpperCase(Locale.ROOT)); }
                    catch (IllegalArgumentException e) { color = BossBar.Color.RED; }
                    try { overlay = BossBar.Overlay.valueOf(entry.bossBarStyle.toUpperCase(Locale.ROOT)); }
                    catch (IllegalArgumentException e) { overlay = BossBar.Overlay.PROGRESS; }
                    BossBar bar = BossBar.bossBar(renderLine(player, entry.lines.get(0)), entry.bossBarProgress, color, overlay);
                    player.showBossBar(bar);
                    UUID playerId = player.getUniqueId();
                    List<ActiveBossBar> playerBars = activeBossBars.computeIfAbsent(playerId, k -> Collections.synchronizedList(new ArrayList<>()));
                    ActiveBossBar[] holder = new ActiveBossBar[1];
                    BukkitTask hideTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (holder[0] != null) {
                            playerBars.remove(holder[0]);
                            if (playerBars.isEmpty()) {
                                activeBossBars.remove(playerId, playerBars);
                            }
                        }
                        if (player.isOnline()) {
                            player.hideBossBar(bar);
                        }
                    }, entry.bossBarTime * 20L);
                    holder[0] = new ActiveBossBar(bar, hideTask);
                    playerBars.add(holder[0]);
                }
            }
            case "TITLE" -> {
                Component title = entry.lines.isEmpty() ? Component.empty() : renderLine(player, entry.lines.get(0));
                Component subtitle = entry.lines.size() > 1 ? renderLine(player, entry.lines.get(1)) : Component.empty();
                player.showTitle(Title.title(title, subtitle));
            }
            default -> {
                for (String rawLine : entry.lines) {
                    player.sendMessage(renderLine(player, rawLine));
                }
            }
        }
    }

    private Component renderLine(Player player, String rawLine) {
        String line = rawLine == null ? "" : rawLine;
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            line = PlaceholderAPI.setPlaceholders(player, line);
        }

        boolean center = line.contains("<center>") && line.contains("</center>");
        if (center) {
            line = line.replace("<center>", "").replace("</center>", "");
        }

        Component comp = FormatUtil.format(line);

        for (CustomPlaceholder ph : customPlaceholders.values()) {
            if (!line.contains(ph.token)) continue;
            Component phComp = FormatUtil.format(ph.text);
            if (ph.hover != null && !ph.hover.isEmpty()) {
                phComp = phComp.hoverEvent(HoverEvent.showText(FormatUtil.format(ph.hover)));
            }
            if (ph.clickType != null && !ph.clickType.isEmpty() && ph.clickContent != null) {
                phComp = switch (ph.clickType.toUpperCase(Locale.ROOT)) {
                    case "RUN_COMMAND" -> phComp.clickEvent(ClickEvent.runCommand(ph.clickContent));
                    case "SUGGEST_COMMAND" -> phComp.clickEvent(ClickEvent.suggestCommand(ph.clickContent));
                    case "OPEN_URL" -> phComp.clickEvent(ClickEvent.openUrl(ph.clickContent));
                    case "COPY_TO_CLIPBOARD" -> phComp.clickEvent(ClickEvent.copyToClipboard(ph.clickContent));
                    default -> phComp;
                };
            }
            Component finalPhComp = phComp;
            comp = comp.replaceText(TextReplacementConfig.builder().matchLiteral(ph.token).replacement(finalPhComp).build());
        }

        comp = SpriteUtil.applyEmojisAndSprites(comp, 16);

        if (center) {
            String plain = PlainTextComponentSerializer.plainText().serialize(comp);
            int padSpaces = Math.max(0, (53 - plain.length()) / 2);
            if (padSpaces > 0) {
                comp = Component.text(" ".repeat(padSpaces)).append(comp);
            }
        }
        return comp;
    }

    private void playSound(Player player, String soundName, float volume, float pitch) {
        if (soundName == null || soundName.isBlank()) return;
        try {
            String trimmed = soundName.trim();
            Sound resolved = resolveSound(trimmed);
            if (resolved != null) {
                player.playSound(player.getLocation(), resolved, volume, pitch);
            } else {
                // Fallback for custom resource-pack sound keys
                player.playSound(player.getLocation(), trimmed.toLowerCase(Locale.ROOT), volume, pitch);
            }
        } catch (Throwable ignored) {
        }
    }

    private Sound resolveSound(String soundName) {
        String lower = soundName.toLowerCase(Locale.ROOT);
        if (lower.contains(":")) {
            NamespacedKey key = NamespacedKey.fromString(lower);
            return key != null ? Registry.SOUNDS.get(key) : null;
        }
        if (lower.contains(".")) {
            return Registry.SOUNDS.get(NamespacedKey.minecraft(lower));
        }

        // Exact registry lookup for legacy uppercase enum names (e.g. ENTITY_EXPERIENCE_ORB_PICKUP -> entity.experience_orb.pickup)
        Sound cached = getLegacySoundMap().get(soundName.toUpperCase(Locale.ROOT));
        if (cached != null) return cached;

        Sound direct = Registry.SOUNDS.get(NamespacedKey.minecraft(lower));
        if (direct != null) return direct;

        return Registry.SOUNDS.get(NamespacedKey.minecraft(lower.replace('_', '.')));
    }

    private Map<String, Sound> getLegacySoundMap() {
        Map<String, Sound> map = this.legacySoundCache;
        if (map != null) return map;

        Map<String, Sound> built = new HashMap<>();
        for (Sound sound : Registry.SOUNDS) {
            NamespacedKey key = Registry.SOUNDS.getKey(sound);
            if (key != null && NamespacedKey.MINECRAFT.equals(key.getNamespace())) {
                String enumStyle = key.getKey().replace('.', '_').toUpperCase(Locale.ROOT);
                built.putIfAbsent(enumStyle, sound);
            }
        }
        this.legacySoundCache = built;
        return built;
    }

    // -------------------------------------------------------------------------
    // Per-player toggle persistence (exact InfiniteAnnouncements DB schema)
    // -------------------------------------------------------------------------

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        loadPlayerPreferences(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        clearBossBars(id);
        announcementMuted.remove(id);
        soundMuted.remove(id);
    }

    private void loadPlayerPreferences(UUID uuid) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try (Connection conn = openConnection();
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT toggle, toggle_sound FROM infiniteannouncements_player_preference WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        announcementMuted.put(uuid, rs.getBoolean("toggle"));
                        soundMuted.put(uuid, rs.getBoolean("toggle_sound"));
                    } else {
                        announcementMuted.put(uuid, false);
                        soundMuted.put(uuid, false);
                    }
                }
            } catch (SQLException e) {
                plugin.getLogger().warning("[Announcements] Failed loading preferences for " + uuid + ": " + e.getMessage());
            }
        });
    }

    public boolean isAnnouncementMuted(UUID uuid) {
        return announcementMuted.getOrDefault(uuid, false);
    }

    public boolean isSoundMuted(UUID uuid) {
        return soundMuted.getOrDefault(uuid, false);
    }

    public boolean toggleAnnouncement(UUID uuid) {
        boolean newMuted = !isAnnouncementMuted(uuid);
        announcementMuted.put(uuid, newMuted);
        savePreferenceAsync(uuid, newMuted, isSoundMuted(uuid));
        return newMuted;
    }

    public boolean toggleSound(UUID uuid) {
        boolean newMuted = !isSoundMuted(uuid);
        soundMuted.put(uuid, newMuted);
        savePreferenceAsync(uuid, isAnnouncementMuted(uuid), newMuted);
        return newMuted;
    }

    private void savePreferenceAsync(UUID uuid, boolean muted, boolean soundOff) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try (Connection conn = openConnection();
                 PreparedStatement ps = conn.prepareStatement(
                         "INSERT INTO infiniteannouncements_player_preference (uuid, toggle, toggle_sound) VALUES (?, ?, ?) "
                                 + "ON CONFLICT(uuid) DO UPDATE SET toggle = excluded.toggle, toggle_sound = excluded.toggle_sound")) {
                ps.setString(1, uuid.toString());
                ps.setBoolean(2, muted);
                ps.setBoolean(3, soundOff);
                ps.executeUpdate();
            } catch (SQLException e) {
                plugin.getLogger().warning("[Announcements] Failed saving preferences for " + uuid + ": " + e.getMessage());
            }
        });
    }

    public String getLang(String path, String def) {
        return languageConfig != null ? languageConfig.getString(path, def) : def;
    }

    private record ActiveBossBar(BossBar bar, BukkitTask hideTask) {}

    public record CustomPlaceholder(String token, String text, String hover, String clickType, String clickContent) {}

    public record AnnouncementEntry(
            String id,
            int interval,
            List<String> worlds,
            String permission,
            String sound,
            float volume,
            float pitch,
            List<String> lines,
            String type,
            String bossBarColor,
            String bossBarStyle,
            float bossBarProgress,
            int bossBarTime,
            Instant expiresAt,
            boolean bypassIgnore
    ) {
        public boolean isExpired() {
            return expiresAt != null && Instant.now().isAfter(expiresAt);
        }
    }
}
