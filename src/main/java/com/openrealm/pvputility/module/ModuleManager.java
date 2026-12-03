package com.openrealm.pvputility.module;

import com.openrealm.pvputility.PVPUtilityPlugin;
import com.openrealm.pvputility.api.UtilityItemModule;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Central registry and lifecycle controller for all modular PVP utility items.
 * <p>
 * Adding a new utility tool only requires implementing {@link UtilityItemModule}
 * and calling {@link #registerModule(UtilityItemModule)}.
 */
public class ModuleManager {

    private final PVPUtilityPlugin plugin;
    private final Map<String, UtilityItemModule> modules = new LinkedHashMap<>();

    public ModuleManager(PVPUtilityPlugin plugin) {
        this.plugin = plugin;
    }

    public void registerModule(UtilityItemModule module) {
        if (module == null) {
            return;
        }
        String key = module.getKey().toLowerCase(Locale.ROOT);
        modules.put(key, module);
    }

    public void enableAll() {
        for (UtilityItemModule module : modules.values()) {
            module.onEnable();
            Bukkit.getPluginManager().registerEvents(module, plugin);
        }
    }

    public void disableAll() {
        for (UtilityItemModule module : modules.values()) {
            HandlerList.unregisterAll(module);
            try {
                module.onDisable();
            } catch (Throwable t) {
                plugin.getLogger().warning("Error disabling module '" + module.getKey() + "': " + t.getMessage());
            }
        }
    }

    public void reloadAll() {
        for (UtilityItemModule module : modules.values()) {
            module.onReload();
        }
    }

    public void cleanupPlayer(Player player) {
        for (UtilityItemModule module : modules.values()) {
            module.onPlayerCleanup(player);
        }
    }

    public UtilityItemModule getByKey(String key) {
        if (key == null) {
            return null;
        }
        String normalized = key.trim().toLowerCase(Locale.ROOT);
        UtilityItemModule direct = modules.get(normalized);
        if (direct != null) {
            return direct;
        }
        // Also allow looking up by full NBT ID like "Outility:echo_pearl"
        int colon = normalized.indexOf(':');
        if (colon >= 0 && colon + 1 < normalized.length()) {
            return modules.get(normalized.substring(colon + 1));
        }
        return null;
    }

    public UtilityItemModule getByItem(ItemStack item) {
        String key = plugin.getItemNbtService().readModuleKey(item);
        return key != null ? modules.get(key.toLowerCase(Locale.ROOT)) : null;
    }

    public Collection<UtilityItemModule> getAllModules() {
        return Collections.unmodifiableCollection(modules.values());
    }

    public Collection<String> getModuleKeys() {
        return Collections.unmodifiableSet(modules.keySet());
    }
}
