package ever.green;

import ever.green.announcements.AutoAnnouncementManager;
import ever.green.announcements.InfiniteAnnouncementsCommand;
import ever.green.announcements.InfiniteAnnouncementsPapi;
import ever.green.command.AnnounceCommand;
import ever.green.command.ChatCommand;
import ever.green.command.ChannelCommand;
import ever.green.command.SpritesCommand;
import ever.green.hook.DiscordSRVHook;
import ever.green.hook.PapiExpansion;
import ever.green.listener.*;
import ever.green.manager.ActiveMessageManager;
import ever.green.manager.ChannelManager;
import ever.green.manager.ChatTriggerManager;
import ever.green.manager.WarpChatLinkManager;
import ever.green.util.FormatUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandMap;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;

public class Chat extends JavaPlugin {

    private static Chat instance;
    private FileConfiguration messagesConfig;
    private File messagesFile;

    private ChannelManager channelManager;
    private ActiveMessageManager activeMessageManager;
    private AutoAnnouncementManager autoAnnouncementManager;
    private DiscordSRVHook discordHook;
    private Emojis emojiManager;
    private ChatTriggerManager chatTriggerManager;
    private ConnectionListener connectionListener;
    private ChatListener chatListener;
    private SpriteListener spriteListener;
    private WarpChatLinkManager warpChatLinkManager;
    private PapiExpansion papiExpansion;
    private InfiniteAnnouncementsPapi announcementsPapi;

    @Override
    public void onEnable() {
        instance = this;

        saveDefaultConfig();
        createMessagesConfig();

        this.channelManager = new ChannelManager(this);
        for (org.bukkit.entity.Player online : getServer().getOnlinePlayers()) {
            this.channelManager.initializePlayer(online);
        }
        this.activeMessageManager = new ActiveMessageManager(this);
        this.autoAnnouncementManager = new AutoAnnouncementManager(this);
        this.discordHook = new DiscordSRVHook(this);

        this.emojiManager = new Emojis(this);
        this.emojiManager.reload();
        this.chatTriggerManager = new ChatTriggerManager(this);

        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            this.papiExpansion = new PapiExpansion(this);
            this.papiExpansion.register();
            this.announcementsPapi = new InfiniteAnnouncementsPapi(this.autoAnnouncementManager);
            this.announcementsPapi.register();
        }

        this.connectionListener = new ConnectionListener(this);
        this.chatListener = new ChatListener(this);

        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(this.connectionListener, this);
        pm.registerEvents(this.chatListener, this);
        pm.registerEvents(new SystemListener(this), this);
        pm.registerEvents(new SleepListener(this), this);
        this.spriteListener = new SpriteListener(this);
        pm.registerEvents(this.spriteListener, this);
        this.warpChatLinkManager = new WarpChatLinkManager(this);
        pm.registerEvents(this.autoAnnouncementManager, this);
        if (pm.isPluginEnabled("Essentials")) {
            pm.registerEvents(new PrivateMessageListener(this), this);
        }

        getCommand("evergreenchat").setExecutor(new ChatCommand(this));

        AnnounceCommand announceCommand = new AnnounceCommand(this);
        getCommand("messagechat").setExecutor(announceCommand);
        getCommand("messageactionbar").setExecutor(announceCommand);
        getCommand("messagebossbar").setExecutor(announceCommand);
        getCommand("dismiss").setExecutor(announceCommand);

        InfiniteAnnouncementsCommand iaCmd = new InfiniteAnnouncementsCommand(this, this.autoAnnouncementManager);
        var iaPluginCmd = getCommand("infiniteannouncements");
        if (iaPluginCmd != null) {
            iaPluginCmd.setExecutor(iaCmd);
            iaPluginCmd.setTabCompleter(iaCmd);
        }

        SpritesCommand spritesCommand = new SpritesCommand(this);
        var emojisCmd = getCommand("emojis");
        if (emojisCmd != null) {
            emojisCmd.setExecutor(spritesCommand);
            emojisCmd.setTabCompleter(spritesCommand);
        }

        // Inject config commands natively into the server
        registerDynamicCommands();

        getLogger().info("EvergreenChat has been successfully enabled! Glorp");
    }

    @Override
    public void onDisable() {
        if (autoAnnouncementManager != null) {
            try { autoAnnouncementManager.shutdown(); } catch (Throwable t) { getLogger().warning("Error shutting down announcements: " + t.getMessage()); }
        }
        if (activeMessageManager != null) {
            try { activeMessageManager.shutdown(); } catch (Throwable t) { getLogger().warning("Error shutting down active messages: " + t.getMessage()); }
        }
        if (channelManager != null) {
            try { channelManager.saveData(); } catch (Throwable t) { getLogger().warning("Error saving channel data: " + t.getMessage()); }
        }
        if (spriteListener != null) {
            try { spriteListener.shutdown(); } catch (Throwable ignored) {}
        }
        if (warpChatLinkManager != null) {
            try { warpChatLinkManager.shutdown(); } catch (Throwable ignored) {}
        }
        if (discordHook != null) {
            try { discordHook.unregister(); } catch (Throwable t) { getLogger().warning("Error unregistering DiscordSRV hook: " + t.getMessage()); }
        }
        if (papiExpansion != null) {
            try { papiExpansion.unregister(); } catch (Throwable ignored) {}
        }
        if (announcementsPapi != null) {
            try { announcementsPapi.unregister(); } catch (Throwable ignored) {}
        }
        getLogger().info("EvergreenChat is shutting down.");
    }

    private void registerDynamicCommands() {
        CommandMap commandMap = getServer().getCommandMap();

        // Register Party Commands
        for (String alias : getConfig().getStringList("channels.party.commands")) {
            commandMap.register("evergreenchat", new ChannelCommand(alias, "party"));
        }

        // Register Channel Commands
        for (String channel : channelManager.getAvailableChannels()) {
            for (String alias : getConfig().getStringList("channels.list." + channel + ".commands")) {
                commandMap.register("evergreenchat", new ChannelCommand(alias, channel));
            }
        }
    }

    public static Chat getInstance() { return instance; }

    public ChannelManager getChannelManager() { return channelManager; }
    public ActiveMessageManager getActiveMessageManager() { return activeMessageManager; }
    public DiscordSRVHook getDiscordHook() { return discordHook; }
    public Emojis getEmojiManager() { return emojiManager; }
    public ChatTriggerManager getChatTriggerManager() { return chatTriggerManager; }
    public ConnectionListener getConnectionListener() { return connectionListener; }
    public ChatListener getChatListener() { return chatListener; }
    public WarpChatLinkManager getWarpChatLinkManager() { return warpChatLinkManager; }
    public FileConfiguration getMessagesConfig() { return messagesConfig; }

    public void reloadConfigs() {
        reloadConfig();
        messagesConfig = YamlConfiguration.loadConfiguration(messagesFile);
        if (emojiManager != null) emojiManager.reload();
        if (chatTriggerManager != null) chatTriggerManager.reload();
        if (autoAnnouncementManager != null) autoAnnouncementManager.reload();
        if (warpChatLinkManager != null) warpChatLinkManager.syncAllCompletions();
        registerDynamicCommands(); // Re-register commands if config changes!
    }

    private void createMessagesConfig() {
        messagesFile = new File(getDataFolder(), "messages.yml");
        if (!messagesFile.exists()) {
            messagesFile.getParentFile().mkdirs();
            saveResource("messages.yml", false);
        }
        messagesConfig = YamlConfiguration.loadConfiguration(messagesFile);
    }

    public Component getMsg(String path) {
        return FormatUtil.format(getRawMsg(path));
    }

    public String getRawMsg(String path) {
        String prefix = messagesConfig.getString("prefix", "");
        String raw = messagesConfig.getString(path, "&cMessage missing: " + path);
        return raw.replace("{prefix}", prefix);
    }
}