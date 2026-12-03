package com.openrealm.pvputility.module;

import com.cryptomorin.xseries.XPotion;
import com.openrealm.pvputility.PVPUtilityPlugin;
import com.openrealm.pvputility.api.AbstractUtilityItemModule;
import com.openrealm.pvputility.compat.ServerVersionCompat;
import com.openrealm.pvputility.compat.TrueDamageUtil;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 噬主之刃 (Outility:parasite_blade)
 * <p>
 * Default 20 durability iron sword (configurable) that ignores the target's Resistance potion effect:
 * on melee hit against another player, deals +2 true damage (1 heart) ignoring armor, protection, and
 * Resistance, and deals 1 true damage (0.5 heart) to the wielder without knockback.
 * Uses a 0.25s internal cooldown to guard against 1.8.9 invulnerability-frame duplicate triggers.
 */
public class ParasiteBladeModule extends AbstractUtilityItemModule {

    public static final String MODULE_KEY = "parasite_blade";

    private double targetTrueDamage = 2.0D;
    private double selfTrueDamage = 1.0D;
    private long internalCooldownMs = 250L;
    private boolean pierceAbsorption = true;
    private boolean playersOnly = true;
    private boolean ignoreResistance = true;

    private final Map<String, Long> lastTriggerByPair = new ConcurrentHashMap<>();
    private final Set<Integer> resistanceStrippedEvents = ConcurrentHashMap.newKeySet();

    public ParasiteBladeModule(PVPUtilityPlugin plugin) {
        super(plugin, MODULE_KEY);
    }

    @Override
    protected void loadSettings(ConfigurationSection settings) {
        if (settings == null) {
            return;
        }
        this.targetTrueDamage = settings.getDouble("target-true-damage", 2.0D);
        this.selfTrueDamage = settings.getDouble("self-true-damage", 1.0D);
        this.internalCooldownMs = settings.getLong("internal-cooldown-ms", 250L);
        this.pierceAbsorption = settings.getBoolean("pierce-absorption", true);
        this.playersOnly = settings.getBoolean("players-only", true);
        this.ignoreResistance = settings.getBoolean("ignore-resistance", true);
    }

    @Override
    public void onDisable() {
        lastTriggerByPair.clear();
        resistanceStrippedEvents.clear();
    }

    @Override
    public void onPlayerCleanup(Player player) {
        if (player == null) {
            return;
        }
        String id = player.getUniqueId().toString();
        Iterator<Map.Entry<String, Long>> it = lastTriggerByPair.entrySet().iterator();
        while (it.hasNext()) {
            String key = it.next().getKey();
            if (key.startsWith(id) || key.endsWith(id)) {
                it.remove();
            }
        }
    }

    /**
     * Pure cooldown check & update helper (also unit-tested directly).
     */
    public static boolean tryAcquirePairCooldown(
            Map<String, Long> store,
            UUID attackerId,
            UUID targetId,
            long nowMillis,
            long cooldownMs) {
        if (cooldownMs <= 0L) {
            return true;
        }
        String pairKey = attackerId.toString() + ":" + targetId.toString();
        Long previous = store.get(pairKey);
        if (previous != null && (nowMillis - previous) < cooldownMs) {
            return false;
        }
        store.put(pairKey, nowMillis);
        return true;
    }

    /**
     * Pure fallback helper computing how much vanilla melee damage was removed by Resistance
     * if the server implementation did not allow zeroing {@code DamageModifier.RESISTANCE}.
     *
     * @param finalDamage     remaining vanilla damage after Resistance
     * @param baseDamage      raw base event damage
     * @param resistanceLevel 1-based Resistance level (1 = 20%, 4 = 80%, 5+ = 100%)
     */
    public static double computeResistanceCompensation(double finalDamage, double baseDamage, int resistanceLevel) {
        if (resistanceLevel <= 0) {
            return 0.0D;
        }
        if (resistanceLevel >= 5) {
            return Math.max(0.0D, baseDamage - finalDamage);
        }
        double keptFraction = 1.0D - (0.20D * resistanceLevel);
        if (keptFraction <= 0.0D) {
            return Math.max(0.0D, baseDamage - finalDamage);
        }
        double preResistance = finalDamage / keptFraction;
        return Math.max(0.0D, preResistance - finalDamage);
    }

    /**
     * Runs before MONITOR so we can strip {@link EntityDamageEvent.DamageModifier#RESISTANCE}
     * cleanly on Spigot 1.8.8 and 1.20.1, making the Parasite Blade immune to the target's Resistance.
     */
    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMeleeStripResistance(EntityDamageByEntityEvent event) {
        if (!isEnabled() || !ignoreResistance) {
            return;
        }
        Player target = validateValidPlayerHit(event);
        if (target == null) {
            return;
        }
        if (getResistanceLevel(target) <= 0) {
            return;
        }

        try {
            if (event.isApplicable(EntityDamageEvent.DamageModifier.RESISTANCE)
                    && event.getDamage(EntityDamageEvent.DamageModifier.RESISTANCE) < -1.0E-6) {
                event.setDamage(EntityDamageEvent.DamageModifier.RESISTANCE, 0.0D);
                resistanceStrippedEvents.add(System.identityHashCode(event));
            }
        } catch (Throwable ignored) {
            // Modern Paper / 26.3 fallback handled in MONITOR
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMeleeHit(EntityDamageByEntityEvent event) {
        boolean alreadyStrippedResistance = resistanceStrippedEvents.remove(System.identityHashCode(event));
        if (!isEnabled()) {
            return;
        }
        Player target = validateValidPlayerHit(event);
        if (target == null) {
            return;
        }
        Player attacker = (Player) event.getDamager();

        // Guard against 1.8.9 invulnerability frame re-trigger anomalies
        if (event.getDamage() <= 0.0D) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!tryAcquirePairCooldown(lastTriggerByPair, attacker.getUniqueId(), target.getUniqueId(), now, internalCooldownMs)) {
            return;
        }

        double bonusTrueDamage = targetTrueDamage;
        if (ignoreResistance && !alreadyStrippedResistance) {
            int resLevel = getResistanceLevel(target);
            if (resLevel > 0) {
                bonusTrueDamage += computeResistanceCompensation(event.getFinalDamage(), event.getDamage(), resLevel);
            }
        }

        // Apply bonus true damage (+2 + any unstripped Resistance compensation) ignoring armor, protection & Resistance
        TrueDamageUtil.applyBonusTrueDamageDuringMelee(
                target,
                bonusTrueDamage,
                event.getFinalDamage(),
                pierceAbsorption);

        // Apply 1 true self-damage to attacker (ignoring armor & protection, zero knockback)
        TrueDamageUtil.applySelfTrueDamage(attacker, selfTrueDamage, pierceAbsorption);
    }

    private Player validateValidPlayerHit(EntityDamageByEntityEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) {
            return null;
        }
        Entity damagerEntity = event.getDamager();
        if (!(damagerEntity instanceof Player)) {
            return null;
        }
        Entity victimEntity = event.getEntity();
        if (playersOnly && !(victimEntity instanceof Player)) {
            return null;
        }
        if (!(victimEntity instanceof Player)) {
            return null;
        }

        Player attacker = (Player) damagerEntity;
        Player target = (Player) victimEntity;
        if (attacker.getUniqueId().equals(target.getUniqueId())) {
            return null;
        }
        if (target.hasMetadata("NPC") || target.isDead()) {
            return null;
        }

        ItemStack held = ServerVersionCompat.getMainHandItem(attacker);
        if (!isMatchingItem(held)) {
            return null;
        }
        return target;
    }

    private int getResistanceLevel(Player target) {
        Optional<XPotion> matched = XPotion.of("RESISTANCE");
        if (!matched.isPresent()) {
            return 0;
        }
        PotionEffectType resistanceType = matched.get().getPotionEffectType();
        if (resistanceType == null || !target.hasPotionEffect(resistanceType)) {
            return 0;
        }
        for (PotionEffect effect : target.getActivePotionEffects()) {
            if (effect.getType().equals(resistanceType)) {
                return effect.getAmplifier() + 1;
            }
        }
        return 0;
    }
}
