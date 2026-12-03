package com.openrealm.pvputility.item;

import de.tr7zw.changeme.nbtapi.NBT;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Cross-version custom NBT ID service supporting Spigot/Paper 1.8.8 ~ 1.20.1 ~ 26.3.
 * <p>
 * Uses shaded {@code Item-NBT-API} (automatically mapping to root NBT on 1.8~1.20.4 and
 * {@code minecraft:custom_data} component on 1.20.5~26.3) and additionally mirrors the ID
 * into Bukkit's {@code PersistentDataContainer} on 1.14+ servers via reflection.
 */
public class ItemNbtService {

    private final Plugin plugin;
    private String primaryKey;
    private String prefix;
    private List<String> fallbackReadKeys;

    private boolean nbtApiReady;
    private boolean pdcResolved;
    private Method getPdcMethod;
    private Method pdcGetMethod;
    private Method pdcSetMethod;
    private Constructor<?> namespacedKeyCtor;
    private Object stringDataType;

    public ItemNbtService(Plugin plugin) {
        this.plugin = plugin;
        this.primaryKey = "id";
        this.prefix = "Outility";
        this.fallbackReadKeys = Collections.singletonList("id");
    }

    /**
     * Preloads NBT-API early during plugin enable to validate runtime server compatibility.
     */
    public boolean initialize() {
        try {
            this.nbtApiReady = NBT.preloadApi();
        } catch (Throwable t) {
            plugin.getLogger().warning("Item-NBT-API preload failed: " + t.getMessage());
            this.nbtApiReady = false;
        }
        resolvePdcReflection();
        return this.nbtApiReady || getPdcMethod != null;
    }

    public void reloadConfig(String key, String prefix, List<String> fallbackKeys) {
        this.primaryKey = (key == null || key.trim().isEmpty()) ? "id" : key.trim();
        this.prefix = (prefix == null || prefix.trim().isEmpty()) ? "Outility" : prefix.trim();
        List<String> keys = new ArrayList<>();
        keys.add(this.primaryKey);
        if (fallbackKeys != null) {
            for (String candidate : fallbackKeys) {
                if (candidate != null && !candidate.trim().isEmpty() && !keys.contains(candidate.trim())) {
                    keys.add(candidate.trim());
                }
            }
        }
        this.fallbackReadKeys = Collections.unmodifiableList(keys);
    }

    public String getPrimaryKey() {
        return primaryKey;
    }

    public String getPrefix() {
        return prefix;
    }

    /**
     * Builds the full namespaced NBT ID for a module key, e.g. {@code Outility:echo_pearl}.
     */
    public String buildFullId(String moduleKey) {
        return normalizeId(prefix, moduleKey);
    }

    /**
     * Pure helper for constructing {@code <prefix>:<key>}.
     */
    public static String normalizeId(String prefix, String moduleKey) {
        String cleanPrefix = (prefix == null || prefix.trim().isEmpty()) ? "Outility" : prefix.trim();
        String cleanKey = (moduleKey == null) ? "" : moduleKey.trim().toLowerCase(Locale.ROOT);
        return cleanPrefix + ":" + cleanKey;
    }

    /**
     * Pure helper to extract the module key from a stored ID string.
     * Matches configured prefix case-insensitively (e.g. {@code Outility:echo_pearl} or {@code outility:echo_pearl}).
     */
    public static String extractModuleKey(String rawId, String configuredPrefix) {
        if (rawId == null || rawId.trim().isEmpty()) {
            return null;
        }
        String trimmed = rawId.trim();
        int colon = trimmed.indexOf(':');
        if (colon < 0) {
            return null;
        }
        String foundPrefix = trimmed.substring(0, colon);
        String keyPart = trimmed.substring(colon + 1).toLowerCase(Locale.ROOT);
        if (configuredPrefix != null && foundPrefix.equalsIgnoreCase(configuredPrefix.trim())) {
            return keyPart;
        }
        return null;
    }

    /**
     * Writes the custom NBT ID onto the given {@link ItemStack} (mutating in-place).
     */
    public void writeItemId(ItemStack item, String fullId) {
        if (item == null || item.getType() == Material.AIR || fullId == null || fullId.isEmpty()) {
            return;
        }
        if (nbtApiReady) {
            NBT.modify(item, nbt -> {
                nbt.setString(primaryKey, fullId);
            });
        }
        writePdcIdIfSupported(item, fullId);
    }

    /**
     * Reads the raw custom NBT ID string from an {@link ItemStack}, or {@code null} if absent.
     */
    public String readRawItemId(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return null;
        }
        if (nbtApiReady) {
            String fromNbt = NBT.get(item, nbt -> {
                for (String key : fallbackReadKeys) {
                    if (nbt.hasTag(key)) {
                        String val = nbt.getString(key);
                        if (val != null && !val.isEmpty()) {
                            return val;
                        }
                    }
                }
                return null;
            });
            if (fromNbt != null && !fromNbt.isEmpty()) {
                return fromNbt;
            }
        }
        return readPdcIdIfSupported(item);
    }

    /**
     * Extracts the module key (e.g. {@code echo_pearl}) if this item belongs to this plugin.
     */
    public String readModuleKey(ItemStack item) {
        return extractModuleKey(readRawItemId(item), prefix);
    }

    /**
     * Returns {@code true} if the item carries the NBT ID corresponding to {@code moduleKey}.
     */
    public boolean matchesKey(ItemStack item, String moduleKey) {
        if (moduleKey == null) {
            return false;
        }
        String found = readModuleKey(item);
        return found != null && found.equalsIgnoreCase(moduleKey);
    }

    private void resolvePdcReflection() {
        if (pdcResolved) {
            return;
        }
        pdcResolved = true;
        try {
            Class<?> pdcClass = Class.forName("org.bukkit.persistence.PersistentDataContainer");
            Class<?> pdtClass = Class.forName("org.bukkit.persistence.PersistentDataType");
            Class<?> nskClass = Class.forName("org.bukkit.NamespacedKey");
            getPdcMethod = ItemMeta.class.getMethod("getPersistentDataContainer");
            pdcGetMethod = pdcClass.getMethod("get", nskClass, pdtClass);
            pdcSetMethod = pdcClass.getMethod("set", nskClass, pdtClass, Object.class);
            namespacedKeyCtor = nskClass.getConstructor(String.class, String.class);
            stringDataType = pdtClass.getField("STRING").get(null);
        } catch (Throwable ignored) {
            // Expected on 1.8.8 ~ 1.13.2
            getPdcMethod = null;
        }
    }

    private Object createPdcKey() throws Exception {
        // Minecraft NamespacedKey namespace must be strictly lowercase [a-z0-9._-]
        String namespace = prefix.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "");
        if (namespace.isEmpty()) {
            namespace = "outility";
        }
        return namespacedKeyCtor.newInstance(namespace, "id");
    }

    private void writePdcIdIfSupported(ItemStack item, String fullId) {
        if (getPdcMethod == null) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        try {
            Object pdc = getPdcMethod.invoke(meta);
            Object key = createPdcKey();
            pdcSetMethod.invoke(pdc, key, stringDataType, fullId);
            item.setItemMeta(meta);
        } catch (Throwable ignored) {
        }
    }

    private String readPdcIdIfSupported(ItemStack item) {
        if (getPdcMethod == null || !item.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return null;
        }
        try {
            Object pdc = getPdcMethod.invoke(meta);
            Object key = createPdcKey();
            Object val = pdcGetMethod.invoke(pdc, key, stringDataType);
            return val instanceof String ? (String) val : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
