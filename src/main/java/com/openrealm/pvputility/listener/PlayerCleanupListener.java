package com.openrealm.pvputility.listener;

import com.openrealm.pvputility.module.ModuleManager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Handles player disconnection cleanup for all utility modules.
 * <p>
 * Separated from the main plugin class to follow single-responsibility principle.
 */
public class PlayerCleanupListener implements Listener {

    private final ModuleManager moduleManager;

    public PlayerCleanupListener(ModuleManager moduleManager) {
        this.moduleManager = moduleManager;
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        if (moduleManager != null) {
            moduleManager.cleanupPlayer(event.getPlayer());
        }
    }
}
