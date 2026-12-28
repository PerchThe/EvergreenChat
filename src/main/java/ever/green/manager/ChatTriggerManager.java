package ever.green.manager;

import ever.green.Chat;
import ever.green.util.FormatUtil;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public class ChatTriggerManager {

    private static final Pattern QUESTION_INTENT = Pattern.compile(
            "(?i)\\b(how do i|how do you|how to|how can i|how i|is there a way|is there any way|is there a command|" +
            "any way to|can i |can you |anyone know|does anyone know|where do i|what'?s the command|whats the command|" +
            "why can'?t i|why cant i|forgot how|help me|how does)\\b|\\?"
    );

    private record Trigger(String id, Pattern pattern, boolean requireQuestion, List<String> responseLines) {}

    private final Chat plugin;
    private final List<Trigger> triggers = new ArrayList<>();
    private final Map<String, Long> cooldowns = new ConcurrentHashMap<>();
    private boolean enabled = true;
    private long cooldownMillis = 90_000L;

    public ChatTriggerManager(Chat plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        triggers.clear();
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("chat_triggers");
        if (sec == null) {
            enabled = false;
            return;
        }
        enabled = sec.getBoolean("enabled", true);
        cooldownMillis = Math.max(5L, sec.getLong("cooldown_seconds", 90L)) * 1000L;

        ConfigurationSection entries = sec.getConfigurationSection("triggers");
        if (entries == null) return;

        for (String key : entries.getKeys(false)) {
            ConfigurationSection entry = entries.getConfigurationSection(key);
            if (entry == null || !entry.getBoolean("enabled", true)) continue;
            String regex = entry.getString("pattern");
            if (regex == null || regex.isBlank()) continue;
            List<String> lines = entry.getStringList("messages");
            if (lines.isEmpty()) {
                String single = entry.getString("message");
                if (single != null && !single.isBlank()) {
                    lines = List.of(single);
                }
            }
            if (lines.isEmpty()) continue;

            boolean reqQ = entry.getBoolean("require_question", true);
            try {
                Pattern compiled = Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
                triggers.add(new Trigger(key, compiled, reqQ, lines));
            } catch (Exception e) {
                plugin.getLogger().warning("Invalid chat_triggers regex for '" + key + "': " + e.getMessage());
            }
        }
        plugin.getLogger().info("Loaded " + triggers.size() + " chat help triggers.");
    }

    public void clearPlayer(UUID uuid) {
        if (uuid == null) return;
        String prefix = uuid + ":";
        cooldowns.keySet().removeIf(k -> k.startsWith(prefix));
    }

    public void checkAndRespond(Player player, String rawMessage, String channelName) {
        if (!enabled || triggers.isEmpty() || player == null || rawMessage == null) return;
        // Only trigger in Global or Local chat (never Staff or Party)
        if ("staff".equalsIgnoreCase(channelName) || "party".equalsIgnoreCase(channelName)) return;
        if (rawMessage.length() < 8 || rawMessage.length() > 220) return;

        boolean looksLikeQuestion = QUESTION_INTENT.matcher(rawMessage).find();
        long now = System.currentTimeMillis();

        for (Trigger trigger : triggers) {
            if (trigger.requireQuestion() && !looksLikeQuestion) continue;
            if (!trigger.pattern().matcher(rawMessage).find()) continue;

            String cdKey = player.getUniqueId() + ":" + trigger.id();
            Long last = cooldowns.get(cdKey);
            if (last != null && now - last < cooldownMillis) {
                return;
            }
            cooldowns.put(cdKey, now);

            List<String> lines = trigger.responseLines();
            // Delay 4 ticks so the private hint appears cleanly right below their own chat line
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!player.isOnline()) return;
                for (String line : lines) {
                    player.sendMessage(FormatUtil.format(line));
                }
            }, 4L);
            return; // At most 1 tip per message
        }
    }
}
