package com.openrealm.pvputility.api;

import com.openrealm.pvputility.PVPUtilityPlugin;
import com.openrealm.pvputility.compat.ServerVersionCompat;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * Base class for modular utility items providing shared config loading,
 * NBT item matching, hand-safe consumption, and messaging helpers.
 */
public abstract class AbstractUtilityItemModule implements UtilityItemModule {

    protected final PVPUtilityPlugin plugin;
    private final String key;
    private boolean enabled;

    protected AbstractUtilityItemModule(PVPUtilityPlugin plugin, String key) {
        this.plugin = plugin;
        this.key = key;
    }

    @Override
    public String getKey() {
        return key;
    }

    @Override
    public String getNbtId() {
        return plugin.getItemNbtService().buildFullId(key);
    }

    @Override
    public String getDisplayName() {
        ConfigurationSection itemSection = getItemSection();
        if (itemSection != null) {
            return colorize(itemSection.getString("display-name", key));
        }
        return key;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public ItemStack createItem(int amount) {
        return plugin.getCustomItemFactory().buildItem(key, getNbtId(), getItemSection(), amount);
    }

    @Override
    public void onEnable() {
        reloadBaseConfig();
        loadSettings(getSettingsSection());
    }

    @Override
    public void onDisable() {
        // Subclasses override to cancel scheduled tasks and clear runtime state
    }

    @Override
    public void onReload() {
        reloadBaseConfig();
        loadSettings(getSettingsSection());
    }

    protected void reloadBaseConfig() {
        ConfigurationSection section = getModuleSection();
        this.enabled = section == null || section.getBoolean("enabled", true);
    }

    /**
     * Subclasses load their module-specific settings from {@code modules.<key>.settings}.
     */
    protected abstract void loadSettings(ConfigurationSection settings);

    protected ConfigurationSection getModuleSection() {
        return plugin.getConfig().getConfigurationSection("modules." + key);
    }

    protected ConfigurationSection getItemSection() {
        ConfigurationSection moduleSection = getModuleSection();
        return moduleSection != null ? moduleSection.getConfigurationSection("item") : null;
    }

    protected ConfigurationSection getSettingsSection() {
        ConfigurationSection moduleSection = getModuleSection();
        return moduleSection != null ? moduleSection.getConfigurationSection("settings") : null;
    }

    protected boolean isMatchingItem(ItemStack item) {
        return plugin.getItemNbtService().matchesKey(item, key);
    }

    protected boolean isRightClick(Action action) {
        return action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK;
    }

    /**
     * Checks whether the interact event was triggered with this module's item,
     * respecting 1.8 (single hand) and 1.9+ (main/off hand).
     */
    protected boolean isTriggeredRightClick(PlayerInteractEvent event) {
        if (!isEnabled() || !isRightClick(event.getAction())) {
            return false;
        }
        ItemStack used = ServerVersionCompat.getUsedItem(event);
        return isMatchingItem(used);
    }

    /**
     * Consumes one item from the hand that triggered the interaction, honoring creative config.
     */
    protected void consumeUsedItem(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        boolean consumeInCreative = plugin.getConfig().getBoolean("general.consume-in-creative", false);
        if (player.getGameMode() == GameMode.CREATIVE && !consumeInCreative) {
            return;
        }
        ServerVersionCompat.consumeOneFromEventHand(event);
    }

    protected void sendMessage(Player player, String rawMessage) {
        if (rawMessage == null || rawMessage.trim().isEmpty()) {
            return;
        }
        player.sendMessage(colorize(rawMessage));
    }

    protected String colorize(String text) {
        return text == null ? "" : ChatColor.translateAlternateColorCodes('&', text);
    }

    protected List<String> getStringList(ConfigurationSection section, String path) {
        return section != null ? section.getStringList(path) : java.util.Collections.emptyList();
    }
}
