package ever.green.announcements;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * 1:1 PlaceholderAPI expansion preserving %infiniteannouncements_toggle_announcement%
 * and %infiniteannouncements_toggle_sound% for Guide/toggle.yml and all menus.
 */
public class InfiniteAnnouncementsPapi extends PlaceholderExpansion {

    private final AutoAnnouncementManager manager;

    public InfiniteAnnouncementsPapi(AutoAnnouncementManager manager) {
        this.manager = manager;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "infiniteannouncements";
    }

    @Override
    public @NotNull String getAuthor() {
        return "Evergreen";
    }

    @Override
    public @NotNull String getVersion() {
        return "1.0.0";
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public boolean canRegister() {
        return true;
    }

    @Override
    public String onPlaceholderRequest(Player player, @NotNull String identifier) {
        if (player == null) return null;
        if (identifier.startsWith("toggle_")) {
            if (identifier.endsWith("announcement")) {
                return manager.isAnnouncementMuted(player.getUniqueId())
                        ? manager.getLang("messages.true", "True")
                        : manager.getLang("messages.false", "False");
            }
            if (identifier.endsWith("sound")) {
                return manager.isSoundMuted(player.getUniqueId())
                        ? manager.getLang("messages.true", "True")
                        : manager.getLang("messages.false", "False");
            }
        }
        return null;
    }
}
