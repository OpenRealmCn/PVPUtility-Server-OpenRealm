package com.openrealm.pvputility.api;

import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;

/**
 * Contract for a modular PVP utility item.
 * <p>
 * To add a new utility tool in the future, implement this interface (or extend
 * {@link AbstractUtilityItemModule}), add its configuration section under {@code modules.<key>}
 * in {@code config.yml}, and register it in {@code ModuleManager}.
 */
public interface UtilityItemModule extends Listener {

    /**
     * Unique module key used in config.yml and /pvputil give (e.g. "echo_pearl").
     */
    String getKey();

    /**
     * Full custom NBT ID including configured prefix (e.g. "Outility:echo_pearl").
     */
    String getNbtId();

    /**
     * Display name of the item for listings and feedback messages.
     */
    String getDisplayName();

    /**
     * Whether this module is enabled in config.yml.
     */
    boolean isEnabled();

    /**
     * Creates an {@link ItemStack} representing this utility item with NBT ID, name, and lore.
     */
    ItemStack createItem(int amount);

    /**
     * Called when the module is enabled (plugin startup or reload).
     */
    void onEnable();

    /**
     * Called when the module is disabled (plugin shutdown or before reload).
     */
    void onDisable();

    /**
     * Called when config.yml is reloaded.
     */
    void onReload();

    /**
     * Called when a player quits or needs transient state cleanup.
     */
    default void onPlayerCleanup(Player player) {
    }
}
