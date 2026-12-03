package com.openrealm.pvputility.module;

import com.openrealm.pvputility.PVPUtilityPlugin;
import com.openrealm.pvputility.api.AbstractUtilityItemModule;
import com.openrealm.pvputility.compat.LocationSnapUtil;
import com.openrealm.pvputility.compat.ServerVersionCompat;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 记忆残影 (Outility:memory_echo)
 * <p>
 * Right-click to consume (default 0s cooldown, but cannot be used again while a recall is active)
 * and record current location. After 4s, forcibly teleports back.
 * Particle visibility schedule at the return point (visible to nearby players):
 * <ul>
 *     <li>Initial 1.0s (20 ticks) right when activated (0.0s ~ 1.0s)</li>
 *     <li>Final 1.5s (30 ticks) leading up to the recall (2.5s ~ 4.0s)</li>
 * </ul>
 * Cancelled if the player dies, quits, or falls into the void.
 * If the return location is blocked by solid blocks, the player dies immediately.
 */
public class MemoryEchoModule extends AbstractUtilityItemModule {

    public static final String MODULE_KEY = "memory_echo";
    private static final int CHECK_INTERVAL_TICKS = 2;

    private int recallDelayTicks = 80;
    private int startParticleTicks = 20;
    private int preReturnParticleTicks = 30;
    private int warningBeforeTicks = 10;
    private int cooldownSeconds = 0;
    private boolean preventOverlap = true;
    private boolean killOnBlocked = true;
    private String recordSound = "BLOCK_ENCHANTMENT_TABLE_USE";
    private String warningSound = "ENTITY_ENDERMAN_TELEPORT";
    private String teleportSound = "ENTITY_ENDERMAN_TELEPORT";
    private String cooldownMessage = "&c记忆残影冷却中，还需 &e%seconds% &c秒。";
    private String alreadyActiveMessage = "&c你已经有一个正在生效的记忆残影！";
    private String recordedMessage = "&d已记录当前位置，&e4 &d秒后将强制回归！";
    private String voidCancelMessage = "&c你掉入了虚空，记忆残影已失效。";
    private String blockedDeathMessage = "&c你的回归点被方块堵住，记忆残影撕裂了你的躯体！";

    private final Map<UUID, Long> cooldownUntilMillis = new ConcurrentHashMap<>();
    private final Map<UUID, ActiveRecall> activeRecalls = new ConcurrentHashMap<>();

    public MemoryEchoModule(PVPUtilityPlugin plugin) {
        super(plugin, MODULE_KEY);
    }

    @Override
    protected void loadSettings(ConfigurationSection settings) {
        if (settings == null) {
            return;
        }
        this.recallDelayTicks = Math.max(2, settings.getInt("recall-delay-ticks", 80));
        this.startParticleTicks = Math.max(0, settings.getInt("start-particle-ticks", 20));
        this.preReturnParticleTicks = Math.max(0, settings.getInt("pre-return-particle-ticks", 30));
        this.warningBeforeTicks = Math.max(0, settings.getInt("warning-before-ticks", 10));
        this.cooldownSeconds = Math.max(0, settings.getInt("cooldown-seconds", 0));
        this.preventOverlap = settings.getBoolean("prevent-overlap", true);
        this.killOnBlocked = settings.getBoolean("kill-on-blocked", true);
        this.recordSound = settings.getString("record-sound", "BLOCK_ENCHANTMENT_TABLE_USE");
        this.warningSound = settings.getString("warning-sound", "ENTITY_ENDERMAN_TELEPORT");
        this.teleportSound = settings.getString("teleport-sound", "ENTITY_ENDERMAN_TELEPORT");
        this.cooldownMessage = settings.getString("cooldown-message", "&c记忆残影冷却中，还需 &e%seconds% &c秒。");
        this.alreadyActiveMessage = settings.getString("already-active-message", "&c你已经有一个正在生效的记忆残影！");
        this.recordedMessage = settings.getString("recorded-message", "&d已记录当前位置，&e4 &d秒后将强制回归！");
        this.voidCancelMessage = settings.getString("void-cancel-message", "&c你掉入了虚空，记忆残影已失效。");
        this.blockedDeathMessage = settings.getString("blocked-death-message", "&c你的回归点被方块堵住，记忆残影撕裂了你的躯体！");
    }

    @Override
    public void onDisable() {
        for (ActiveRecall recall : activeRecalls.values()) {
            recall.cancelTask();
        }
        activeRecalls.clear();
        cooldownUntilMillis.clear();
    }

    @Override
    public void onPlayerCleanup(Player player) {
        if (player != null) {
            cancelRecall(player.getUniqueId());
        }
    }

    /**
     * Pure cooldown calculation: returns remaining milliseconds (> 0 if still cooling down).
     */
    public static long getRemainingCooldownMs(Map<UUID, Long> store, UUID playerId, long nowMillis) {
        Long until = store.get(playerId);
        if (until == null) {
            return 0L;
        }
        long remaining = until - nowMillis;
        return Math.max(0L, remaining);
    }

    /**
     * Pure void-fall check comparing Y against the world's minimum build height (0 on 1.8, -64 on 1.17+).
     */
    public static boolean isInVoid(double playerY, int worldMinHeight) {
        return playerY < worldMinHeight;
    }

    /**
     * Pure schedule helper for Memory Echo return-point particles:
     * displays during the first {@code startParticleTicks} (default 1.0s = 20 ticks)
     * and during the last {@code preReturnParticleTicks} before teleport (default 1.5s = 30 ticks).
     */
    public static boolean shouldShowReturnParticles(
            int elapsedTicks,
            int recallDelayTicks,
            int startParticleTicks,
            int preReturnParticleTicks) {
        if (elapsedTicks < 0 || elapsedTicks > recallDelayTicks) {
            return false;
        }
        boolean inStartWindow = startParticleTicks > 0 && elapsedTicks < startParticleTicks;
        int preReturnStart = Math.max(0, recallDelayTicks - preReturnParticleTicks);
        boolean inPreReturnWindow = preReturnParticleTicks > 0 && elapsedTicks >= preReturnStart;
        return inStartWindow || inPreReturnWindow;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (!isTriggeredRightClick(event)) {
            return;
        }
        // Always cancel vanilla Eye of Ender launch
        event.setCancelled(true);

        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        // Disallow re-use while a recall is currently active
        if (preventOverlap && activeRecalls.containsKey(uuid)) {
            sendMessage(player, alreadyActiveMessage);
            return;
        }

        long now = System.currentTimeMillis();
        if (cooldownSeconds > 0) {
            long remainingMs = getRemainingCooldownMs(cooldownUntilMillis, uuid, now);
            if (remainingMs > 0L) {
                long remainingSeconds = (long) Math.ceil(remainingMs / 1000.0D);
                sendMessage(player, cooldownMessage.replace("%seconds%", String.valueOf(remainingSeconds)));
                return;
            }
        }

        consumeUsedItem(event);
        if (cooldownSeconds > 0) {
            cooldownUntilMillis.put(uuid, now + cooldownSeconds * 1000L);
        }

        // Cancel any previous recall if overlap is explicitly allowed
        cancelRecall(uuid);

        Location savedLocation = player.getLocation().clone();
        ServerVersionCompat.playSound(player.getLocation(), recordSound, 0.9F, 1.3F);
        if (startParticleTicks > 0) {
            ServerVersionCompat.spawnPortalParticles(savedLocation.clone().add(0.0, 1.0, 0.0), 20, 0.35, 0.7, 0.35, 0.08);
        }
        sendMessage(player, recordedMessage);

        startRecallTask(player, savedLocation);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        cancelRecall(event.getEntity().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        cancelRecall(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVoidDamage(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.VOID) {
            return;
        }
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getEntity();
        if (cancelRecall(player.getUniqueId())) {
            sendMessage(player, voidCancelMessage);
        }
    }

    private void startRecallTask(Player player, Location savedLocation) {
        final UUID uuid = player.getUniqueId();
        final int warningTick = Math.max(0, recallDelayTicks - warningBeforeTicks);

        final ActiveRecall recall = new ActiveRecall(uuid, savedLocation);
        activeRecalls.put(uuid, recall);

        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            private int elapsedTicks = CHECK_INTERVAL_TICKS;
            private boolean warningSoundPlayed = false;

            @Override
            public void run() {
                if (activeRecalls.get(uuid) != recall) {
                    recall.cancelTask();
                    return;
                }

                Player online = Bukkit.getPlayer(uuid);
                if (online == null || !online.isOnline() || online.isDead()) {
                    cancelRecall(uuid);
                    return;
                }

                World currentWorld = online.getWorld();
                if (savedLocation.getWorld() == null || !currentWorld.equals(savedLocation.getWorld())) {
                    cancelRecall(uuid);
                    return;
                }

                int minY = ServerVersionCompat.getMinWorldHeight(currentWorld);
                if (isInVoid(online.getLocation().getY(), minY)) {
                    cancelRecall(uuid);
                    sendMessage(online, voidCancelMessage);
                    return;
                }

                // Continuous return-point particles: first 1.0s (start) AND final 1.5s before return
                if (shouldShowReturnParticles(elapsedTicks, recallDelayTicks, startParticleTicks, preReturnParticleTicks)) {
                    Location effectLoc = savedLocation.clone().add(0.0, 1.0, 0.0);
                    ServerVersionCompat.spawnPortalParticles(effectLoc, 16, 0.35, 0.75, 0.35, 0.10);
                }

                // Pre-teleport audio warning visible/audible to nearby opponents
                if (!warningSoundPlayed && elapsedTicks >= warningTick && elapsedTicks < recallDelayTicks) {
                    warningSoundPlayed = true;
                    ServerVersionCompat.playSound(savedLocation, warningSound, 1.2F, 0.7F);
                }

                if (elapsedTicks >= recallDelayTicks) {
                    cancelRecall(uuid);
                    executeRecall(online, savedLocation);
                    return;
                }

                elapsedTicks += CHECK_INTERVAL_TICKS;
            }
        }, CHECK_INTERVAL_TICKS, CHECK_INTERVAL_TICKS);

        recall.setTask(task);
    }

    private void executeRecall(Player player, Location savedLocation) {
        if (!player.isOnline() || player.isDead()) {
            return;
        }
        if (killOnBlocked && LocationSnapUtil.isLocationBlocked(savedLocation)) {
            player.teleport(savedLocation);
            sendMessage(player, blockedDeathMessage);
            ServerVersionCompat.playSound(savedLocation, teleportSound, 1.0F, 0.5F);
            ServerVersionCompat.spawnPortalParticles(savedLocation.clone().add(0.0, 1.0, 0.0), 40, 0.35, 0.6, 0.35, 0.1);
            player.setHealth(0.0D);
            return;
        }

        player.teleport(savedLocation);
        ServerVersionCompat.playSound(savedLocation, teleportSound, 1.0F, 1.0F);
        ServerVersionCompat.spawnPortalParticles(savedLocation.clone().add(0.0, 1.0, 0.0), 35, 0.35, 0.7, 0.35, 0.1);
    }

    private boolean cancelRecall(UUID uuid) {
        ActiveRecall removed = activeRecalls.remove(uuid);
        if (removed != null) {
            removed.cancelTask();
            return true;
        }
        return false;
    }

    private static final class ActiveRecall {
        private final UUID playerId;
        private final Location returnLocation;
        private BukkitTask task;

        private ActiveRecall(UUID playerId, Location returnLocation) {
            this.playerId = playerId;
            this.returnLocation = returnLocation;
        }

        private void setTask(BukkitTask task) {
            this.task = task;
        }

        private void cancelTask() {
            if (task != null) {
                task.cancel();
                task = null;
            }
        }
    }
}
