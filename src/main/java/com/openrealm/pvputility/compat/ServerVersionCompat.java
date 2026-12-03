package com.openrealm.pvputility.compat;

import com.cryptomorin.xseries.XPotion;
import com.cryptomorin.xseries.XSound;
import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Cross-version Spigot/Paper helper bridging API differences across 1.8.8 (1.8.9), 1.20.1, and 26.3:
 * <ul>
 *     <li>Dual-hand interaction detection and item consumption (1.8 single-hand vs 1.9+ EquipmentSlot)</li>
 *     <li>World minimum build height (0 on 1.8~1.16 vs -64 on 1.17+ via {@code World#getMinHeight})</li>
 *     <li>Cross-version sounds ({@link XSound}), potion types ({@link XPotion}), and particles (1.9+ reflection + 1.8 fallback)</li>
 * </ul>
 */
public final class ServerVersionCompat {

    private static final Logger LOGGER = Logger.getLogger(ServerVersionCompat.class.getName());
    private static boolean initialized;
    private static Method interactGetHandMethod;
    private static Method invGetMainHandMethod;
    private static Method invSetMainHandMethod;
    private static Method invGetOffHandMethod;
    private static Method invSetOffHandMethod;
    private static Method worldGetMinHeightMethod;
    private static Method worldSpawnParticleMethod;
    private static Class<?> bukkitParticleClass;

    private ServerVersionCompat() {
    }

    private static void ensureInitialized() {
        if (initialized) {
            return;
        }
        initialized = true;

        // Detect dual-hand support (1.9+)
        try {
            interactGetHandMethod = PlayerInteractEvent.class.getMethod("getHand");
            LOGGER.fine("Dual-hand support detected (1.9+)");
        } catch (Throwable e) {
            interactGetHandMethod = null;
            LOGGER.fine("Single-hand mode (1.8.x): " + e.getMessage());
        }

        // Detect main/off hand inventory methods (1.9+)
        try {
            invGetMainHandMethod = PlayerInventory.class.getMethod("getItemInMainHand");
            invSetMainHandMethod = PlayerInventory.class.getMethod("setItemInMainHand", ItemStack.class);
            invGetOffHandMethod = PlayerInventory.class.getMethod("getItemInOffHand");
            invSetOffHandMethod = PlayerInventory.class.getMethod("setItemInOffHand", ItemStack.class);
            LOGGER.fine("Main/off hand inventory methods available (1.9+)");
        } catch (Throwable e) {
            invGetMainHandMethod = null;
            invSetMainHandMethod = null;
            invGetOffHandMethod = null;
            invSetOffHandMethod = null;
            LOGGER.fine("Legacy inventory methods only (1.8.x): " + e.getMessage());
        }

        // Detect world min height method (1.17+)
        try {
            worldGetMinHeightMethod = World.class.getMethod("getMinHeight");
            LOGGER.fine("World.getMinHeight() available (1.17+)");
        } catch (Throwable e) {
            worldGetMinHeightMethod = null;
            LOGGER.fine("World min height defaulting to 0 (pre-1.17): " + e.getMessage());
        }

        // Detect modern particle API (1.9+)
        try {
            bukkitParticleClass = Class.forName("org.bukkit.Particle");
            worldSpawnParticleMethod = World.class.getMethod(
                    "spawnParticle",
                    bukkitParticleClass,
                    Location.class,
                    int.class,
                    double.class,
                    double.class,
                    double.class,
                    double.class);
            LOGGER.fine("Modern Particle API available (1.9+)");
        } catch (Throwable e) {
            bukkitParticleClass = null;
            worldSpawnParticleMethod = null;
            LOGGER.fine("Using legacy Effect API for particles (1.8.x): " + e.getMessage());
        }

        LOGGER.info("ServerVersionCompat initialized: " +
                (hasOffHand() ? "Dual-hand" : "Single-hand") +
                ", " + (worldGetMinHeightMethod != null ? "1.17+ world height" : "legacy world height") +
                ", " + (bukkitParticleClass != null ? "modern particles" : "legacy particles"));
    }

    /**
     * Returns whether the server supports an off-hand slot (Minecraft 1.9+).
     */
    public static boolean hasOffHand() {
        ensureInitialized();
        return invGetOffHandMethod != null;
    }

    /**
     * Returns whether this interaction event was triggered by the off-hand (always {@code false} on 1.8.x).
     */
    public static boolean isOffHandEvent(PlayerInteractEvent event) {
        ensureInitialized();
        if (interactGetHandMethod == null) {
            return false;
        }
        try {
            Object slot = interactGetHandMethod.invoke(event);
            return slot != null && "OFF_HAND".equals(slot.toString());
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Gets the {@link ItemStack} currently held in the player's main hand (1.8 ~ 26.3 safe).
     */
    @SuppressWarnings("deprecation")
    public static ItemStack getMainHandItem(Player player) {
        ensureInitialized();
        if (invGetMainHandMethod != null) {
            try {
                return (ItemStack) invGetMainHandMethod.invoke(player.getInventory());
            } catch (Throwable ignored) {
            }
        }
        return player.getItemInHand();
    }

    /**
     * Gets the {@link ItemStack} currently held in the player's off-hand, or {@code null} on 1.8.x.
     */
    public static ItemStack getOffHandItem(Player player) {
        ensureInitialized();
        if (invGetOffHandMethod != null) {
            try {
                return (ItemStack) invGetOffHandMethod.invoke(player.getInventory());
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /**
     * Gets the item used in a {@link PlayerInteractEvent}, accurately distinguishing main hand and off-hand on 1.9+.
     */
    public static ItemStack getUsedItem(PlayerInteractEvent event) {
        if (isOffHandEvent(event)) {
            return getOffHandItem(event.getPlayer());
        }
        ItemStack fromEvent = event.getItem();
        return fromEvent != null ? fromEvent : getMainHandItem(event.getPlayer());
    }

    /**
     * Consumes exactly 1 item from the hand that triggered {@code event} and refreshes inventory.
     */
    @SuppressWarnings("deprecation")
    public static void consumeOneFromEventHand(PlayerInteractEvent event) {
        ensureInitialized();
        Player player = event.getPlayer();
        boolean offHand = isOffHandEvent(event);
        ItemStack current = offHand ? getOffHandItem(player) : getMainHandItem(player);
        if (current == null || current.getType() == Material.AIR) {
            return;
        }
        int nextAmount = current.getAmount() - 1;
        ItemStack updated = nextAmount > 0 ? current.clone() : null;
        if (updated != null) {
            updated.setAmount(nextAmount);
        }

        if (offHand && invSetOffHandMethod != null) {
            try {
                invSetOffHandMethod.invoke(player.getInventory(), updated);
            } catch (Throwable ignored) {
            }
        } else if (invSetMainHandMethod != null) {
            try {
                invSetMainHandMethod.invoke(player.getInventory(), updated);
            } catch (Throwable ignored) {
            }
        } else {
            player.setItemInHand(updated);
        }
        player.updateInventory();
    }

    /**
     * Returns the world's minimum build height ({@code 0} on 1.8~1.16, {@code -64} on 1.17+ Overworld).
     */
    public static int getMinWorldHeight(World world) {
        ensureInitialized();
        if (world == null) {
            return 0;
        }
        if (worldGetMinHeightMethod != null) {
            try {
                return ((Number) worldGetMinHeightMethod.invoke(world)).intValue();
            } catch (Throwable ignored) {
            }
        }
        return 0;
    }

    /**
     * Plays a cross-version sound at a world location audible to nearby players.
     */
    public static void playSound(Location location, String soundName, float volume, float pitch) {
        if (location == null || location.getWorld() == null || soundName == null || soundName.trim().isEmpty()) {
            return;
        }
        Optional<XSound> matched = XSound.of(soundName.trim());
        if (matched.isPresent()) {
            matched.get().play(location, volume, pitch);
        }
    }

    /**
     * Plays a cross-version sound privately to a single player.
     */
    public static void playSound(Player player, String soundName, float volume, float pitch) {
        if (player == null || soundName == null || soundName.trim().isEmpty()) {
            return;
        }
        Optional<XSound> matched = XSound.of(soundName.trim());
        if (matched.isPresent()) {
            matched.get().play(player, volume, pitch);
        }
    }

    /**
     * Applies a cross-version potion effect (handles {@code INCREASE_DAMAGE} vs {@code STRENGTH} on 1.20.5+ / 26.3).
     *
     * @param level 1-based potion level (e.g. 2 for Speed II)
     */
    public static void applyPotion(Player player, String xPotionName, int durationTicks, int level) {
        applyPotion(player, xPotionName, durationTicks, level, true);
    }

    /**
     * Applies a cross-version potion effect with configurable particle visibility.
     */
    public static void applyPotion(Player player, String xPotionName, int durationTicks, int level, boolean showParticles) {
        if (player == null || xPotionName == null || durationTicks <= 0 || level <= 0) {
            return;
        }
        Optional<XPotion> matched = XPotion.of(xPotionName.trim());
        if (!matched.isPresent()) {
            return;
        }
        PotionEffectType type = matched.get().getPotionEffectType();
        if (type == null) {
            return;
        }
        PotionEffect effect = new PotionEffect(type, durationTicks, Math.max(0, level - 1), false, showParticles);
        player.addPotionEffect(effect, true);
    }

    /**
     * Spawns Ender/Portal particles at a location across 1.8.8 ~ 1.20.1 ~ 26.3.
     */
    public static void spawnPortalParticles(Location location, int count, double spreadX, double spreadY, double spreadZ, double speed) {
        ensureInitialized();
        if (location == null || location.getWorld() == null) {
            return;
        }
        World world = location.getWorld();
        if (trySpawnModernParticle(world, location, count, spreadX, spreadY, spreadZ, speed, "PORTAL")) {
            return;
        }
        // 1.8.8 fallback via Spigot Effect API
        try {
            world.spigot().playEffect(
                    location,
                    Effect.PORTAL,
                    0,
                    0,
                    (float) spreadX,
                    (float) spreadY,
                    (float) spreadZ,
                    (float) speed,
                    count,
                    64);
        } catch (Throwable ignored) {
            world.playEffect(location, Effect.ENDER_SIGNAL, 0);
        }
    }

    /**
     * Spawns dark/witch magic particles for feedback (1.8.8 ~ 1.20.1 ~ 26.3).
     */
    public static void spawnDarkBurstParticles(Location location, int count) {
        ensureInitialized();
        if (location == null || location.getWorld() == null) {
            return;
        }
        World world = location.getWorld();
        // 1.20.5+ / 26.3 uses WITCH; 1.9 ~ 1.20.4 uses SPELL_WITCH
        if (trySpawnModernParticle(world, location, count, 0.35, 0.5, 0.35, 0.05, "WITCH", "SPELL_WITCH")) {
            return;
        }
        try {
            world.spigot().playEffect(location, Effect.WITCH_MAGIC, 0, 0, 0.35F, 0.5F, 0.35F, 0.05F, count, 48);
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean trySpawnModernParticle(
            World world,
            Location location,
            int count,
            double spreadX,
            double spreadY,
            double spreadZ,
            double speed,
            String... particleNames) {
        if (bukkitParticleClass == null || worldSpawnParticleMethod == null) {
            return false;
        }
        for (String name : particleNames) {
            try {
                Object particle = Enum.valueOf((Class<? extends Enum>) bukkitParticleClass, name);
                worldSpawnParticleMethod.invoke(world, particle, location, count, spreadX, spreadY, spreadZ, speed);
                return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }
}
