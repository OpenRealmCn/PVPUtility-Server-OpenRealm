package com.openrealm.pvputility.item;

import com.cryptomorin.xseries.XMaterial;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * Factory for building configured custom utility {@link ItemStack}s across Minecraft 1.8.8 ~ 26.3.
 */
public class CustomItemFactory {

    private static boolean damageableResolved;
    private static Class<?> damageableMetaClass;
    private static Method setDamageMethod;

    private final ItemNbtService nbtService;
    private final Logger logger;

    public CustomItemFactory(ItemNbtService nbtService, Logger logger) {
        this.nbtService = nbtService;
        this.logger = logger;
    }

    /**
     * Pure helper computing the Minecraft damage value needed so an item with {@code maxDurability}
     * has exactly {@code remainingDurability} uses left (e.g., Iron Sword 250 max -> 20 remaining = damage 230).
     */
    public static int computeDamageForRemainingDurability(int maxDurability, int remainingDurability) {
        if (maxDurability <= 0 || remainingDurability <= 0) {
            return 0;
        }
        int clamped = Math.min(remainingDurability, maxDurability);
        return Math.max(0, maxDurability - clamped);
    }

    public ItemStack buildItem(String moduleKey, String fullNbtId, ConfigurationSection itemSection, int amount) {
        String materialName = itemSection != null ? itemSection.getString("material", "STONE") : "STONE";
        ItemStack stack = createMaterialStack(materialName, moduleKey);
        stack.setAmount(Math.max(1, Math.min(64, amount)));

        int configuredRemainingDurability = itemSection != null ? itemSection.getInt("durability", -1) : -1;
        int maxDurability = stack.getType().getMaxDurability();

        ItemMeta meta = stack.getItemMeta();
        if (meta != null && itemSection != null) {
            String displayName = itemSection.getString("display-name");
            if (displayName != null) {
                meta.setDisplayName(ChatColor.translateAlternateColorCodes('&', displayName));
            }
            List<String> rawLore = itemSection.getStringList("lore");
            if (!rawLore.isEmpty()) {
                List<String> coloredLore = new ArrayList<>(rawLore.size());
                for (String line : rawLore) {
                    coloredLore.add(ChatColor.translateAlternateColorCodes('&', line));
                }
                meta.setLore(coloredLore);
            }

            if (configuredRemainingDurability > 0 && maxDurability > 0) {
                int damage = computeDamageForRemainingDurability(maxDurability, configuredRemainingDurability);
                if (!trySetModernDamage(meta, damage)) {
                    applyLegacyDurability(stack, damage);
                }
            }

            stack.setItemMeta(meta);
        }

        // On 1.8.8, setDurability must also be ensured after setItemMeta
        if (configuredRemainingDurability > 0 && maxDurability > 0 && !hasModernDamageable()) {
            int damage = computeDamageForRemainingDurability(maxDurability, configuredRemainingDurability);
            applyLegacyDurability(stack, damage);
        }

        nbtService.writeItemId(stack, fullNbtId);
        return stack;
    }

    private static void resolveDamageable() {
        if (damageableResolved) {
            return;
        }
        damageableResolved = true;
        try {
            damageableMetaClass = Class.forName("org.bukkit.inventory.meta.Damageable");
            setDamageMethod = damageableMetaClass.getMethod("setDamage", int.class);
        } catch (Throwable ignored) {
            damageableMetaClass = null;
            setDamageMethod = null;
        }
    }

    private static boolean hasModernDamageable() {
        resolveDamageable();
        return damageableMetaClass != null && setDamageMethod != null;
    }

    private static boolean trySetModernDamage(ItemMeta meta, int damage) {
        resolveDamageable();
        if (damageableMetaClass == null || setDamageMethod == null || !damageableMetaClass.isInstance(meta)) {
            return false;
        }
        try {
            setDamageMethod.invoke(meta, damage);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private static void applyLegacyDurability(ItemStack stack, int damage) {
        stack.setDurability((short) damage);
    }

    private ItemStack createMaterialStack(String materialName, String moduleKey) {
        if (materialName != null) {
            Optional<XMaterial> matched = XMaterial.matchXMaterial(materialName);
            if (matched.isPresent()) {
                ItemStack parsed = matched.get().parseItem();
                if (parsed != null) {
                    return parsed;
                }
            }
            Material direct = Material.matchMaterial(materialName);
            if (direct != null) {
                return new ItemStack(direct);
            }
        }
        logger.warning("Could not resolve material '" + materialName + "' for module '" + moduleKey + "', falling back to STONE.");
        return new ItemStack(Material.STONE);
    }
}
