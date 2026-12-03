package com.openrealm.pvputility.compat;

import org.bukkit.entity.Player;

import java.lang.reflect.Method;

/**
 * Cross-version true damage utility that completely bypasses armor, protection enchantments,
 * resistance potions, and knockback while preserving kill attribution on melee attacks.
 */
public final class TrueDamageUtil {

    private static final double EPSILON = 0.001D;

    private static Method getAbsorptionMethod;
    private static Method setAbsorptionMethod;
    private static boolean absorptionResolved;

    private TrueDamageUtil() {
    }

    /**
     * Pure calculation of resulting health after applying true damage.
     */
    public static double computePostDamageHealth(double currentHealth, double damage) {
        if (damage <= 0.0D) {
            return currentHealth;
        }
        return Math.max(0.0D, currentHealth - damage);
    }

    /**
     * Applies true self-damage directly to a player with zero knockback, ignoring armor and protection.
     */
    public static void applySelfTrueDamage(Player player, double damage, boolean pierceAbsorption) {
        if (player == null || player.isDead() || damage <= 0.0D) {
            return;
        }
        double remaining = reduceAbsorptionIfConfigured(player, damage, pierceAbsorption);
        if (remaining <= 0.0D) {
            return;
        }
        double nextHealth = computePostDamageHealth(player.getHealth(), remaining);
        player.setHealth(nextHealth);
    }

    /**
     * Applies bonus true damage to a melee target during {@code EntityDamageByEntityEvent} (MONITOR).
     * <p>
     * Because Bukkit subtracts {@code pendingVanillaFinalDamage} immediately after event handlers finish,
     * pre-subtracting {@code bonusDamage} via {@link Player#setHealth(double)} produces exact combined damage
     * ({@code vanilla + trueDamage}) AND keeps the attacking player as the official killer when lethal.
     */
    public static void applyBonusTrueDamageDuringMelee(
            Player target,
            double bonusDamage,
            double pendingVanillaFinalDamage,
            boolean pierceAbsorption) {
        if (target == null || target.isDead() || bonusDamage <= 0.0D) {
            return;
        }
        double remaining = reduceAbsorptionIfConfigured(target, bonusDamage, pierceAbsorption);
        if (remaining <= 0.0D) {
            return;
        }

        double currentHealth = target.getHealth();
        if (currentHealth <= 0.0D) {
            return;
        }

        double preVanillaHealth = currentHealth - remaining;
        if (preVanillaHealth > EPSILON) {
            // Normal case: reduce health before vanilla damage applies; if vanilla finishes them off, killer is preserved
            target.setHealth(preVanillaHealth);
        } else if (pendingVanillaFinalDamage > EPSILON) {
            // True damage alone would be lethal; leave 0.001 HP so the pending vanilla hit completes the kill
            // with full Bukkit killer attribution and death message
            target.setHealth(Math.min(currentHealth, EPSILON));
        } else {
            // Vanilla hit dealt 0 damage (e.g., resistance), so true damage finishes the kill directly
            target.setHealth(0.0D);
        }
    }

    private static double reduceAbsorptionIfConfigured(Player player, double damage, boolean pierceAbsorption) {
        if (pierceAbsorption) {
            return damage;
        }
        resolveAbsorptionMethods();
        if (getAbsorptionMethod == null || setAbsorptionMethod == null) {
            return damage;
        }
        try {
            double absorption = ((Number) getAbsorptionMethod.invoke(player)).doubleValue();
            if (absorption <= 0.0D) {
                return damage;
            }
            double absorbed = Math.min(absorption, damage);
            setAbsorptionMethod.invoke(player, Math.max(0.0D, absorption - absorbed));
            return damage - absorbed;
        } catch (Throwable ignored) {
            return damage;
        }
    }

    private static void resolveAbsorptionMethods() {
        if (absorptionResolved) {
            return;
        }
        absorptionResolved = true;
        try {
            Class<?> damageableClass = Class.forName("org.bukkit.entity.Damageable");
            getAbsorptionMethod = damageableClass.getMethod("getAbsorptionAmount");
            setAbsorptionMethod = damageableClass.getMethod("setAbsorptionAmount", double.class);
        } catch (Throwable ignored) {
            getAbsorptionMethod = null;
            setAbsorptionMethod = null;
        }
    }
}
