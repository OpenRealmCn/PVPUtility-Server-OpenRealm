package com.openrealm.pvputility.module;

import com.openrealm.pvputility.PVPUtilityPlugin;
import com.openrealm.pvputility.api.AbstractUtilityItemModule;
import com.openrealm.pvputility.compat.ServerVersionCompat;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 静默斗篷 (Outility:silent_cloak)
 * <p>
 * Right-click chainmail chestplate to consume (without equipping it) and gain 6s INVISIBILITY
 * plus PacketEvents equipment hiding (armor & held items hidden from other players).
 * Throughout the entire 6s duration:
 * <ul>
 *     <li>Direct melee attack damage is cancelled.</li>
 *     <li>Projectile damage (arrows, snowballs, eggs, etc.) is cancelled.</li>
 *     <li>Potion damage is NOT cancelled.</li>
 *     <li>Placing/breaking blocks, bridging, opening chests, and using other items remain allowed.</li>
 * </ul>
 */
public class SilentCloakModule extends AbstractUtilityItemModule {

    public static final String MODULE_KEY = "silent_cloak";

    private int durationTicks = 120;
    private boolean antiEspVanish = true;
    private boolean hideEquipment = true;
    private boolean allowPotionDamage = true;
    private String useSound = "ENTITY_ILLUSIONER_MIRROR_MOVE";
    private String endSound = "ENTITY_ENDERMAN_TELEPORT";
    private String blockedAttackMessage = "";

    // Using HashMap instead of ConcurrentHashMap since all access happens on the main thread
    private final Map<UUID, Long> cloakUntilMillis = new HashMap<>();
    private final Map<UUID, BukkitTask> expireTasks = new HashMap<>();

    public SilentCloakModule(PVPUtilityPlugin plugin) {
        super(plugin, MODULE_KEY);
    }

    @Override
    protected void loadSettings(ConfigurationSection settings) {
        if (settings == null) {
            return;
        }
        // Validate and clamp configuration values to safe ranges
        this.durationTicks = Math.max(1, Math.min(6000, settings.getInt("duration-ticks", 120)));
        this.antiEspVanish = settings.getBoolean("anti-esp-vanish", true);
        this.hideEquipment = settings.getBoolean("hide-equipment", true);
        this.allowPotionDamage = settings.getBoolean("allow-potion-damage", true);
        this.useSound = settings.getString("use-sound", "ENTITY_ILLUSIONER_MIRROR_MOVE");
        this.endSound = settings.getString("end-sound", "ENTITY_ENDERMAN_TELEPORT");
        this.blockedAttackMessage = settings.getString("blocked-attack-message", "");
    }

    @Override
    public void onDisable() {
        for (BukkitTask task : expireTasks.values()) {
            task.cancel();
        }
        expireTasks.clear();
        for (UUID uuid : cloakUntilMillis.keySet()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                plugin.getEquipmentHideService().unhidePlayer(player);
            } else {
                plugin.getEquipmentHideService().removePlayerId(uuid);
            }
        }
        cloakUntilMillis.clear();
    }

    @Override
    public void onPlayerCleanup(Player player) {
        if (player != null) {
            endCloak(player, false);
        }
    }

    /**
     * Pure rule check for whether a player is currently inside their Silent Cloak window.
     */
    public static boolean isCloakedAt(Map<UUID, Long> store, UUID playerId, long nowMillis) {
        Long until = store.get(playerId);
        return until != null && nowMillis < until;
    }

    /**
     * Pure rule check determining whether a damage source caused by a cloaked player must be cancelled.
     * Melee and non-potion projectiles are cancelled; potion / magic / area cloud damage is allowed.
     */
    public static boolean shouldCancelCloakedDamage(
            Entity damager,
            EntityDamageEvent.DamageCause cause,
            boolean allowPotionDamage) {
        if (allowPotionDamage) {
            if (cause == EntityDamageEvent.DamageCause.MAGIC
                    || cause == EntityDamageEvent.DamageCause.POISON
                    || cause == EntityDamageEvent.DamageCause.WITHER) {
                return false;
            }
            if (damager instanceof ThrownPotion) {
                return false;
            }
            // AreaEffectCloud (1.9+) detected by class simple name so 1.8.8 compiles cleanly
            if (damager != null && "AreaEffectCloud".equals(damager.getClass().getSimpleName())) {
                return false;
            }
        }
        if (damager instanceof Player) {
            return true;
        }
        if (damager instanceof Projectile) {
            return true;
        }
        return false;
    }

    public boolean isCloaked(UUID playerId) {
        return isCloakedAt(cloakUntilMillis, playerId, System.currentTimeMillis());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (!isTriggeredRightClick(event)) {
            return;
        }
        // Cancel immediately to prevent equipping the chainmail chestplate into armor slot
        event.setCancelled(true);

        Player player = event.getPlayer();
        consumeUsedItem(event);
        activateCloak(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        if (!isEnabled()) {
            return;
        }
        Player attacker = resolveAttacker(event.getDamager());
        if (attacker == null || !isCloaked(attacker.getUniqueId())) {
            return;
        }
        if (shouldCancelCloakedDamage(event.getDamager(), event.getCause(), allowPotionDamage)) {
            event.setCancelled(true);
            sendMessage(attacker, blockedAttackMessage);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        endCloak(event.getEntity(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        endCloak(event.getPlayer(), false);
    }

    private void activateCloak(Player player) {
        UUID uuid = player.getUniqueId();
        long durationMs = durationTicks * 50L;
        long expireAt = System.currentTimeMillis() + durationMs;
        cloakUntilMillis.put(uuid, expireAt);

        BukkitTask existing = expireTasks.remove(uuid);
        if (existing != null) {
            existing.cancel();
        }

        // Apply 6s particle-free INVISIBILITY so the caster sees self-invisibility without potion particles
        ServerVersionCompat.applyPotion(player, "INVISIBILITY", durationTicks, 1, false);

        // Full packet-level anti-ESP vanish (destroys entity on other clients + blocks all sync packets)
        if (antiEspVanish) {
            plugin.getEquipmentHideService().hidePlayer(player, true);
        } else if (hideEquipment) {
            plugin.getEquipmentHideService().hidePlayer(player, false);
        }

        // Play activation feedback privately to the caster so opponents cannot triangulate position
        ServerVersionCompat.playSound(player, useSound, 0.8F, 1.2F);

        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Long recordedExpire = cloakUntilMillis.get(uuid);
            if (recordedExpire != null && recordedExpire == expireAt) {
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) {
                    endCloak(online, true);
                } else {
                    cloakUntilMillis.remove(uuid);
                    expireTasks.remove(uuid);
                    plugin.getEquipmentHideService().removePlayerId(uuid);
                }
            }
        }, durationTicks);
        expireTasks.put(uuid, task);
    }

    private void endCloak(Player player, boolean playEndEffect) {
        UUID uuid = player.getUniqueId();
        boolean wasCloaked = cloakUntilMillis.remove(uuid) != null;
        BukkitTask task = expireTasks.remove(uuid);
        if (task != null) {
            task.cancel();
        }
        // Clear invisibility potion right before respawning entity so observers receive clean non-invisible metadata
        if (wasCloaked && player.isOnline()) {
            player.removePotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY);
        }
        plugin.getEquipmentHideService().unhidePlayer(player);
        if (wasCloaked && playEndEffect && player.isOnline() && !player.isDead()) {
            ServerVersionCompat.playSound(player, endSound, 0.5F, 1.4F);
        }
    }

    private Player resolveAttacker(Entity damager) {
        if (damager instanceof Player) {
            return (Player) damager;
        }
        if (damager instanceof Projectile) {
            ProjectileSource shooter = ((Projectile) damager).getShooter();
            if (shooter instanceof Player) {
                return (Player) shooter;
            }
        }
        return null;
    }
}
