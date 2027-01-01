package ever.green;

import ever.green.util.FormatUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Emojis implements Listener {

    private static final Pattern URL_PATTERN = Pattern.compile(
            "(?i)\\b(?:https?://|www\\.)[-a-zA-Z0-9+&@#/%?=~_|!:,.;]*[-a-zA-Z0-9+&@#/%=~_|]"
    );

    private final JavaPlugin plugin;
    private final File file;

    private volatile List<Rule> rules = List.of();
    private volatile Map<String, String> tokenToOutput = Map.of();

    // Private message commands (/msg, /r, /tell, /pm, /whisper, etc.) are handled by PrivateMessageListener
    // with full colors, hover text, and Minecraft 26.x Adventure sprites.
    private final Set<String> messageCommands = Set.of(
            "/me", "/eme", "/action", "/broadcast", "/ebroadcast", "/bc", "/ebc"
    );

    public Emojis(JavaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "emojis.yml");
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        String commandLine = event.getMessage();
        String[] parts = commandLine.split(" ", 2);
        if (parts.length < 2) return;

        String cmd = parts[0].toLowerCase();
        if (messageCommands.contains(cmd)) {
            String newArguments = plain(parts[1]);
            event.setMessage(parts[0] + " " + newArguments);
        }
    }

    public void reload() {
        ensureFile();
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = cfg.getConfigurationSection("emojis");
        if (root == null) {
            rules = List.of();
            tokenToOutput = Map.of();
            return;
        }

        Map<String, String> map = new LinkedHashMap<>();
        List<Rule> tmp = new ArrayList<>();

        for (String output : root.getKeys(false)) {
            Object raw = root.get(output);
            if (raw instanceof String s) {
                String token = s.trim();
                if (!token.isEmpty() && !map.containsKey(token)) {
                    map.put(token, output);
                    tmp.add(createRule(token, output));
                }
            } else if (raw instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof String s2) {
                        String token = s2.trim();
                        if (!token.isEmpty() && !map.containsKey(token)) {
                            map.put(token, output);
                            tmp.add(createRule(token, output));
                        }
                    }
                }
            }
        }

        tmp.sort(Comparator.comparingInt((Rule r) -> r.token.length()).reversed());
        rules = List.copyOf(tmp);
        tokenToOutput = Collections.unmodifiableMap(new LinkedHashMap<>(map));
    }

    private Rule createRule(String token, String output) {
        String cleanOutput = stripColors(output);
        Component displayComp = buildOutputComponent(output);
        Component hoverComp = Component.text(token + " » " + cleanOutput, NamedTextColor.WHITE);
        Component hoverDisplayComp = displayComp.hoverEvent(HoverEvent.showText(hoverComp));
        return new Rule(token, output, cleanOutput, displayComp, hoverDisplayComp);
    }

    private Component buildOutputComponent(String output) {
        if (output == null || output.isEmpty()) return Component.empty();
        // If output contains formatting codes, format them; otherwise return literal text so special chars like ' or < never break MiniMessage
        if (output.indexOf('&') >= 0 || output.indexOf('§') >= 0 || (output.indexOf('<') >= 0 && output.indexOf('>') > output.indexOf('<'))) {
            return FormatUtil.format(output);
        }
        return Component.text(output);
    }

    public String plain(String input) {
        if (input == null || input.isEmpty()) return input;
        String out = input;
        for (Rule r : rules) {
            out = out.replace(r.token, r.cleanOutput);
        }
        return out;
    }

    /**
     * Applies emoji replacements directly onto an Adventure Component tree.
     * Safely handles single quotes (:angy:), legacy hex colors (:fire_og:), and angle brackets (</3, <3),
     * while skipping clickable URL components and URL text spans.
     */
    public Component applyEmojis(Component input) {
        return applyEmojis(input, true);
    }

    public Component applyEmojis(Component input, boolean withHover) {
        if (input == null) return Component.empty();
        List<Rule> currentRules = this.rules;
        if (currentRules.isEmpty()) return input;
        return applyEmojisRecursive(input, currentRules, withHover);
    }

    private Component applyEmojisRecursive(Component comp, List<Rule> currentRules, boolean withHover) {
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
                Component replaced = applyEmojisRecursive(child, currentRules, withHover);
                if (replaced != child) childChanged = true;
                newChildren.add(replaced);
            }
            if (!childChanged) newChildren = null;
        }

        if (comp instanceof TextComponent tc) {
            String content = tc.content();
            if (!content.isEmpty()) {
                List<Component> parts = replaceInText(content, currentRules, withHover);
                if (parts != null) {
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

    private List<Component> replaceInText(String text, List<Rule> currentRules, boolean withHover) {
        List<int[]> urlSpans = findUrlSpans(text);
        List<Component> parts = null;
        int len = text.length();
        int i = 0;
        int segmentStart = 0;

        while (i < len) {
            int urlEnd = urlEndAt(urlSpans, i);
            if (urlEnd > i) {
                i = urlEnd;
                continue;
            }

            Rule matched = null;
            for (Rule r : currentRules) {
                int tokenLen = r.token.length();
                if (i + tokenLen <= len && text.regionMatches(i, r.token, 0, tokenLen)
                        && !overlapsAny(urlSpans, i, i + tokenLen)) {
                    matched = r;
                    break;
                }
            }

            if (matched != null) {
                if (parts == null) parts = new ArrayList<>();
                if (i > segmentStart) {
                    parts.add(Component.text(text.substring(segmentStart, i)));
                }
                parts.add(withHover ? matched.hoverComponent : matched.displayComponent);
                i += matched.token.length();
                segmentStart = i;
            } else {
                i++;
            }
        }

        if (parts == null) return null;
        if (segmentStart < len) {
            parts.add(Component.text(text.substring(segmentStart)));
        }
        return parts;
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

    private static int urlEndAt(List<int[]> spans, int pos) {
        for (int[] span : spans) {
            if (pos >= span[0] && pos < span[1]) return span[1];
        }
        return -1;
    }

    private static boolean overlapsAny(List<int[]> spans, int start, int end) {
        for (int[] span : spans) {
            if (start < span[1] && end > span[0]) return true;
        }
        return false;
    }

    /**
     * Backwards-compatible MiniMessage string helper with proper escaping of single quotes,
     * angle brackets, and hex colors inside hover tags.
     */
    public String processToMiniMessage(String input) {
        if (input == null || input.isEmpty() || rules.isEmpty()) return input;

        String out = input;
        for (Rule r : rules) {
            String escapedToken = FormatUtil.escapeMiniMessage(r.token);
            String searchToken = out.contains(escapedToken) ? escapedToken : r.token;
            if (out.contains(searchToken)) {
                String hoverText = FormatUtil.escapeMiniMessage(r.token + " » " + r.cleanOutput)
                        .replace("\\", "\\\\")
                        .replace("'", "\\'");
                // Convert &#RRGGBB inside output directly to <#RRGGBB> (without <reset> which would close <hover>)
                String safeOut = r.output.replaceAll("(?i)[&§]#([a-f0-9]{6})", "<#$1>");
                String hover = "<white>" + hoverText + "</white>";
                String replacement = "<hover:show_text:'" + hover + "'>" + safeOut + "</hover>";
                out = out.replace(searchToken, replacement);
            }
        }
        return out;
    }

    public record EmojiEntry(String token, String output, String cleanOutput) {}

    public List<EmojiEntry> getEntries() {
        List<EmojiEntry> list = new ArrayList<>();
        for (Map.Entry<String, String> e : tokenToOutput.entrySet()) {
            list.add(new EmojiEntry(e.getKey(), e.getValue(), stripColors(e.getValue())));
        }
        return list;
    }

    private String stripColors(String s) {
        if (s == null) return "";
        return s.replaceAll("(?i)[&§][0-9A-FK-ORa-fk-or]", "").replaceAll("(?i)[&§]#[A-F0-9]{6}", "");
    }

    private void ensureFile() {
        if (!plugin.getDataFolder().exists()) plugin.getDataFolder().mkdirs();
        if (file.exists()) return;
        if (plugin.getResource("emojis.yml") != null) {
            plugin.saveResource("emojis.yml", false);
            return;
        }
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("emojis.🐦", List.of(":bird:"));
        try { cfg.save(file); } catch (IOException ignored) {}
    }

    private static final class Rule {
        private final String token;
        private final String output;
        private final String cleanOutput;
        private final Component displayComponent;
        private final Component hoverComponent;

        private Rule(String token, String output, String cleanOutput, Component displayComponent, Component hoverComponent) {
            this.token = token;
            this.output = output;
            this.cleanOutput = cleanOutput;
            this.displayComponent = displayComponent;
            this.hoverComponent = hoverComponent;
        }
    }
}