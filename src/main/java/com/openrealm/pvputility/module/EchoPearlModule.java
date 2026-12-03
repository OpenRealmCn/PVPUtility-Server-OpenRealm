package com.openrealm.pvputility.module;

import com.openrealm.pvputility.PVPUtilityPlugin;
import com.openrealm.pvputility.api.AbstractUtilityItemModule;
import com.openrealm.pvputility.compat.LocationSnapUtil;
import com.openrealm.pvputility.compat.ServerVersionCompat;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 回响珍珠 (Outility:echo_pearl)
 * <p>
 * Reuses Minecraft's native Ender Pearl flight logic while 100% cancelling vanilla teleportation
 * across Spigot 1.8.8 (where {@link PlayerTeleportEvent} fires BEFORE {@link ProjectileHitEvent})
 * as well as 1.20.1 and 26.3 (where {@link ProjectileHitEvent} fires before {@link PlayerTeleportEvent}).
 * <p>
 * When the pearl hits a block or entity (or reaches configured max range in mid-air), immediately
 * spawns a 1.5s fake-player afterimage with the caster's real username and skin.
 */
public class EchoPearlModule extends AbstractUtilityItemModule {

    public static final String MODULE_KEY = "echo_pearl";
    private static final long TELEPORT_SUPPRESS_WINDOW_MS = 500L;
    private static final long IMPACT_DAMAGE_SUPPRESS_MS = 500L;

    private double maxDistance = 24.0D;
    private int afterimageDurationTicks = 30;
    private double viewDistance = 64.0D;
    private boolean trailParticles = true;
    private String throwSound = "ENTITY_ENDER_PEARL_THROW";
    private String landSound = "ENTITY_ENDERMAN_TELEPORT";
    private boolean hideNametag = false;
    private int snapSearchRadius = 2;

    // Using HashMap instead of ConcurrentHashMap since all access happens on the main thread (Bukkit scheduler)
    private final Map<UUID, TrackedEchoPearl> activePearls = new HashMap<>();
    private final Map<UUID, Long> suppressTeleportUntil = new HashMap<>();
    private final Map<UUID, Long> recentlyResolvedPearls = new HashMap<>();
    private BukkitTask trackerTask;

    public EchoPearlModule(PVPUtilityPlugin plugin) {
        super(plugin, MODULE_KEY);
    }

    @Override
    protected void loadSettings(ConfigurationSection settings) {
        if (settings == null) {
            return;
        }
        // Validate and clamp configuration values to safe ranges
        this.maxDistance = Math.max(0.0D, Math.min(128.0D, settings.getDouble("max-distance", 24.0D)));
        this.afterimageDurationTicks = Math.max(1, Math.min(600, settings.getInt("afterimage-duration-ticks", 30)));
        this.viewDistance = Math.max(16.0D, Math.min(256.0D, settings.getDouble("view-distance", 64.0D)));
        this.trailParticles = settings.getBoolean("trail-particles", true);
        this.throwSound = settings.getString("throw-sound", "ENTITY_ENDER_PEARL_THROW");
        this.landSound = settings.getString("land-sound", "ENTITY_ENDERMAN_TELEPORT");
        this.hideNametag = settings.getBoolean("hide-nametag", false);
        this.snapSearchRadius = Math.max(1, Math.min(10, settings.getInt("snap-search-radius", 2)));
    }

    @Override
    public void onEnable() {
        super.onEnable();
        startTrackerTask();
    }

    @Override
    public void onDisable() {
        if (trackerTask != null) {
            trackerTask.cancel();
            trackerTask = null;
        }
        for (TrackedEchoPearl tracked : activePearls.values()) {
            if (tracked.pearl != null && tracked.pearl.isValid()) {
                tracked.pearl.remove();
            }
        }
        activePearls.clear();
        suppressTeleportUntil.clear();
        recentlyResolvedPearls.clear();
    }

    @Override
    public void onPlayerCleanup(Player player) {
        if (player == null) {
            return;
        }
        suppressTeleportUntil.remove(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (!isTriggeredRightClick(event)) {
            return;
        }
        // Cancel vanilla right-click to prevent unmanaged vanilla pearl throw & cooldown conflicts
        event.setCancelled(true);

        Player player = event.getPlayer();
        consumeUsedItem(event);

        // Reuse Minecraft's native Ender Pearl flight physics & projectile visuals
        EnderPearl pearl = player.launchProjectile(EnderPearl.class);
        Location launchOrigin = player.getEyeLocation().clone();

        TrackedEchoPearl tracked = new TrackedEchoPearl(
                pearl,
                player.getUniqueId(),
                launchOrigin,
                player.getLocation().getYaw(),
                maxDistance);
        activePearls.put(pearl.getUniqueId(), tracked);

        // Real throw sound + launch particles audible/visible to all nearby players
        ServerVersionCompat.playSound(player.getLocation(), throwSound, 0.7F, 0.4F / (0.4F + 0.8F));
        ServerVersionCompat.spawnPortalParticles(launchOrigin, 10, 0.15, 0.15, 0.15, 0.05);
    }

    /**
     * Handles both 1.8.8 (where PlayerTeleportEvent fires BEFORE ProjectileHitEvent!)
     * and 1.20.1/26.3 (where ProjectileHitEvent fires BEFORE PlayerTeleportEvent).
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPearlTeleport(PlayerTeleportEvent event) {
        if (event.getCause() != PlayerTeleportEvent.TeleportCause.ENDER_PEARL) {
            return;
        }
        UUID shooterId = event.getPlayer().getUniqueId();
        long now = System.currentTimeMillis();

        // Case A (1.20.1 / 26.3): ProjectileHitEvent already fired and recorded suppression
        Long suppressedUntil = suppressTeleportUntil.get(shooterId);
        if (suppressedUntil != null && now <= suppressedUntil) {
            event.setCancelled(true);
            suppressTeleportUntil.remove(shooterId);
            return;
        }

        // Case B (Spigot 1.8.8 / 1.8.9): PlayerTeleportEvent fires BEFORE ProjectileHitEvent!
        TrackedEchoPearl matched = findClosestActivePearl(shooterId, event.getTo());
        if (matched != null) {
            event.setCancelled(true);
            if (matched.tryResolve()) {
                UUID pearlId = matched.pearl.getUniqueId();
                activePearls.remove(pearlId);
                recentlyResolvedPearls.put(pearlId, now + IMPACT_DAMAGE_SUPPRESS_MS);

                Location hitLoc = event.getTo() != null ? event.getTo().clone() : matched.pearl.getLocation().clone();
                Vector velocity = matched.pearl.getVelocity().clone();
                matched.pearl.remove();

                triggerAfterimage(matched, hitLoc, velocity, true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onProjectileHit(ProjectileHitEvent event) {
        Entity entity = event.getEntity();
        UUID pearlId = entity.getUniqueId();
        TrackedEchoPearl tracked = activePearls.remove(pearlId);
        if (tracked == null) {
            return;
        }

        long now = System.currentTimeMillis();
        // Always set teleport suppression for 1.20.1 / 26.3 where PlayerTeleportEvent follows ProjectileHitEvent
        suppressTeleportUntil.put(tracked.shooterId, now + TELEPORT_SUPPRESS_WINDOW_MS);
        recentlyResolvedPearls.put(pearlId, now + IMPACT_DAMAGE_SUPPRESS_MS);

        if (!tracked.tryResolve()) {
            // Already resolved inside onPearlTeleport (1.8.8 path)
            return;
        }

        Location hitLoc = entity.getLocation().clone();
        Vector velocity = entity.getVelocity().clone();
        entity.remove();

        triggerAfterimage(tracked, hitLoc, velocity, true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPearlImpactDamage(EntityDamageByEntityEvent event) {
        UUID damagerId = event.getDamager().getUniqueId();
        if (activePearls.containsKey(damagerId)) {
            event.setCancelled(true);
            return;
        }
        Long until = recentlyResolvedPearls.get(damagerId);
        if (until != null && System.currentTimeMillis() <= until) {
            event.setCancelled(true);
        }
    }

    private TrackedEchoPearl findClosestActivePearl(UUID shooterId, Location targetLoc) {
        TrackedEchoPearl best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (TrackedEchoPearl candidate : activePearls.values()) {
            if (!candidate.shooterId.equals(shooterId)) {
                continue;
            }
            if (targetLoc == null || candidate.pearl == null || candidate.pearl.getWorld() == null
                    || !candidate.pearl.getWorld().equals(targetLoc.getWorld())) {
                if (best == null) {
                    best = candidate;
                }
                continue;
            }
            double distSq = candidate.pearl.getLocation().distanceSquared(targetLoc);
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                best = candidate;
            }
        }
        return best;
    }

    private void startTrackerTask() {
        if (trackerTask != null) {
            trackerTask.cancel();
        }
        trackerTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickActivePearls, 1L, 1L);
    }

    private void tickActivePearls() {
        long now = System.currentTimeMillis();
        if (!recentlyResolvedPearls.isEmpty()) {
            recentlyResolvedPearls.entrySet().removeIf(entry -> now > entry.getValue());
        }
        if (activePearls.isEmpty()) {
            return;
        }

        Iterator<Map.Entry<UUID, TrackedEchoPearl>> iterator = activePearls.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, TrackedEchoPearl> entry = iterator.next();
            TrackedEchoPearl tracked = entry.getValue();
            EnderPearl pearl = tracked.pearl;

            if (pearl == null || !pearl.isValid() || pearl.isDead()) {
                iterator.remove();
                continue;
            }

            Location currentLoc = pearl.getLocation();
            if (currentLoc.getWorld() == null || !currentLoc.getWorld().equals(tracked.origin.getWorld())) {
                pearl.remove();
                iterator.remove();
                continue;
            }

            if (trailParticles) {
                ServerVersionCompat.spawnPortalParticles(currentLoc, 2, 0.05, 0.05, 0.05, 0.01);
            }

            if (tracked.maxDistance > 0.0D) {
                double distanceSq = currentLoc.distanceSquared(tracked.origin);
                double maxDistSq = tracked.maxDistance * tracked.maxDistance;
                if (distanceSq >= maxDistSq && tracked.tryResolve()) {
                    // Reached max range in open air -> remove pearl and spawn hovering afterimage
                    iterator.remove();
                    Location airLoc = currentLoc.clone();
                    Vector velocity = pearl.getVelocity().clone();
                    pearl.remove();
                    triggerAfterimage(tracked, airLoc, velocity, false);
                }
            }
        }
    }

    private void triggerAfterimage(TrackedEchoPearl tracked, Location rawLoc, Vector velocity, boolean fromBlockHit) {
        Player shooter = Bukkit.getPlayer(tracked.shooterId);
        if (shooter == null || !shooter.isOnline()) {
            return;
        }

        Location spawnLoc = LocationSnapUtil.resolveAfterimageLocation(
                rawLoc,
                velocity,
                tracked.shooterYaw,
                fromBlockHit,
                snapSearchRadius);

        // Authentic ender pearl arrival sound & portal particle burst
        ServerVersionCompat.playSound(spawnLoc, landSound, 1.0F, 1.0F);
        ServerVersionCompat.spawnPortalParticles(spawnLoc.clone().add(0.0, 1.0, 0.0), 32, 0.35, 0.7, 0.35, 0.12);

        plugin.getFakePlayerService().spawnAfterimage(
                shooter,
                spawnLoc,
                afterimageDurationTicks,
                viewDistance,
                hideNametag);
    }

    private static final class TrackedEchoPearl {
        private final EnderPearl pearl;
        private final UUID shooterId;
        private final Location origin;
        private final float shooterYaw;
        private final double maxDistance;
        private final AtomicBoolean resolved = new AtomicBoolean(false);

        private TrackedEchoPearl(EnderPearl pearl, UUID shooterId, Location origin, float shooterYaw, double maxDistance) {
            this.pearl = pearl;
            this.shooterId = shooterId;
            this.origin = origin;
            this.shooterYaw = shooterYaw;
            this.maxDistance = maxDistance;
        }

        private boolean tryResolve() {
            return resolved.compareAndSet(false, true);
        }
    }
}
