package com.openrealm.pvputility.compat;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;

import java.util.Locale;

/**
 * Cross-version location utilities for:
 * <ul>
 *     <li>Detecting whether a player destination is blocked by solid blocks (Memory Echo)</li>
 *     <li>Resolving Echo Pearl afterimage locations (hover in open air, snap to nearest standable surface if inside blocks)</li>
 * </ul>
 */
public final class LocationSnapUtil {

    private LocationSnapUtil() {
    }

    /**
     * Determines whether a block obstructs a player's hitbox across Minecraft 1.8.8 ~ 26.3.
     */
    public static boolean isBlockingBlock(Block block) {
        if (block == null) {
            return false;
        }
        return isBlockingMaterial(block.getType());
    }

    /**
     * Determines whether a material blocks player occupancy/breathability.
     * Filters out non-full passable blocks whose legacy {@link Material#isSolid()} may return true.
     */
    public static boolean isBlockingMaterial(Material material) {
        if (material == null || material == Material.AIR) {
            return false;
        }
        String name = material.name().toUpperCase(Locale.ROOT);
        if (name.endsWith("_AIR")
                || name.equals("WATER")
                || name.equals("STATIONARY_WATER")
                || name.equals("LAVA")
                || name.equals("STATIONARY_LAVA")
                || name.equals("SNOW")
                || name.equals("FIRE")
                || name.equals("SOUL_FIRE")
                || name.equals("PORTAL")
                || name.equals("NETHER_PORTAL")
                || name.equals("END_PORTAL")
                || name.equals("WEB")
                || name.equals("COBWEB")
                || name.equals("LADDER")
                || name.equals("VINE")
                || name.equals("LEVER")
                || name.equals("TRIPWIRE")
                || name.equals("TRIPWIRE_HOOK")
                || name.equals("STRING")
                || name.equals("REDSTONE_WIRE")
                || name.equals("SUGAR_CANE")
                || name.equals("SUGAR_CANE_BLOCK")
                || name.contains("SIGN")
                || name.contains("BANNER")
                || name.contains("PRESSURE_PLATE")
                || name.contains("_PLATE")
                || name.contains("CARPET")
                || name.contains("BUTTON")
                || name.contains("TORCH")
                || name.contains("RAIL")
                || name.contains("FLOWER")
                || name.contains("SAPLING")
                || name.contains("GRASS")
                || name.contains("FERN")
                || name.contains("TULIP")
                || name.contains("POPPY")
                || name.contains("DANDELION")
                || name.contains("CORAL")
                || name.contains("KELP")
                || name.contains("SEAGRASS")
                || name.contains("BUSH")
                || name.contains("MUSHROOM")) {
            // Note: GRASS_BLOCK / MUSHROOM_STEM / *_MUSHROOM_BLOCK / CORAL_BLOCK / HAY_BLOCK are solid full blocks
            if (name.equals("GRASS_BLOCK")
                    || name.equals("GRASS") // 1.8 GRASS is the full grass block! (LONG_GRASS is tall grass)
                    || name.endsWith("_BLOCK")
                    || name.endsWith("_STEM")) {
                return true;
            }
            return false;
        }
        return material.isSolid();
    }

    /**
     * Checks whether the 2-block player space at {@code loc} (feet and head) is blocked by any solid block.
     */
    public static boolean isLocationBlocked(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return false;
        }
        World world = loc.getWorld();
        int bx = loc.getBlockX();
        int by = loc.getBlockY();
        int bz = loc.getBlockZ();
        Block feet = world.getBlockAt(bx, by, bz);
        Block head = world.getBlockAt(bx, by + 1, bz);
        return isBlockingBlock(feet) || isBlockingBlock(head);
    }

    /**
     * Checks whether a block coordinate (x, y, z) is a valid standable position:
     * feet and head are non-blocking, and the block directly below is blocking.
     */
    public static boolean isStandable(World world, int x, int y, int z) {
        if (world == null) {
            return false;
        }
        return !isBlockingBlock(world.getBlockAt(x, y, z))
                && !isBlockingBlock(world.getBlockAt(x, y + 1, z))
                && isBlockingBlock(world.getBlockAt(x, y - 1, z));
    }

    /**
     * Resolves the spawn location for the Echo Pearl afterimage:
     * <ul>
     *     <li>If the pearl stopped in open air (e.g. reached max 24-block range), the afterimage hovers right there.</li>
     *     <li>If the pearl impacted a block or ended up inside a solid block, snaps to the nearest standable surface
     *     within {@code searchRadius}; if no ground is nearby (e.g. wall over void), snaps to nearest 2-block open space.</li>
     * </ul>
     */
    public static Location resolveAfterimageLocation(
            Location rawLocation,
            Vector velocity,
            float yaw,
            boolean fromBlockHit,
            int searchRadius) {
        if (rawLocation == null || rawLocation.getWorld() == null) {
            return rawLocation;
        }

        World world = rawLocation.getWorld();
        Location base = rawLocation.clone();
        base.setYaw(yaw);
        base.setPitch(0.0F);

        // Case 1: Stopped mid-air at max range (not inside a block) -> hover at exact air location
        if (!fromBlockHit && !isLocationBlocked(base)) {
            return base;
        }

        // Case 2: Hit a block or clipped inside a block -> step slightly backwards along flight vector first
        Location candidate = base.clone();
        if (isLocationBlocked(candidate) && velocity != null && velocity.lengthSquared() > 1.0E-6) {
            Vector back = velocity.clone().normalize().multiply(-0.25);
            for (int step = 1; step <= 4; step++) {
                Location stepped = base.clone().add(back.clone().multiply(step));
                if (!isLocationBlocked(stepped)) {
                    candidate = stepped;
                    break;
                }
            }
        }

        // If candidate is right above a solid floor and clear, snap neatly to the floor surface
        if (!isLocationBlocked(candidate)) {
            int cx = candidate.getBlockX();
            int cy = candidate.getBlockY();
            int cz = candidate.getBlockZ();
            if (isBlockingBlock(world.getBlockAt(cx, cy - 1, cz))) {
                candidate.setY(cy);
                return candidate;
            }
            // Also check 1 block lower (pearl hit side near floor edge)
            if (fromBlockHit && isStandable(world, cx, cy - 1, cz)) {
                candidate.setY(cy - 1);
                return candidate;
            }
            if (!fromBlockHit) {
                return candidate;
            }
        }

        // Search nearby blocks for the closest standable surface
        int radius = Math.max(1, searchRadius);
        int originX = candidate.getBlockX();
        int originY = candidate.getBlockY();
        int originZ = candidate.getBlockZ();

        Location bestStandable = null;
        double bestStandableDistSq = Double.MAX_VALUE;
        Location bestOpenAir = null;
        double bestOpenAirDistSq = Double.MAX_VALUE;

        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    int tx = originX + dx;
                    int ty = originY + dy;
                    int tz = originZ + dz;
                    boolean feetClear = !isBlockingBlock(world.getBlockAt(tx, ty, tz));
                    boolean headClear = !isBlockingBlock(world.getBlockAt(tx, ty + 1, tz));
                    if (!feetClear || !headClear) {
                        continue;
                    }

                    double cx = tx + 0.5;
                    double cy = ty;
                    double cz = tz + 0.5;
                    double distSq = distanceSquared(cx, cy, cz, base.getX(), base.getY(), base.getZ());

                    if (isBlockingBlock(world.getBlockAt(tx, ty - 1, tz))) {
                        if (distSq < bestStandableDistSq) {
                            bestStandableDistSq = distSq;
                            bestStandable = new Location(world, cx, cy, cz, yaw, 0.0F);
                        }
                    } else if (distSq < bestOpenAirDistSq) {
                        bestOpenAirDistSq = distSq;
                        bestOpenAir = new Location(world, cx, cy, cz, yaw, 0.0F);
                    }
                }
            }
        }

        if (bestStandable != null) {
            return bestStandable;
        }
        if (!isLocationBlocked(candidate)) {
            return candidate;
        }
        if (bestOpenAir != null) {
            return bestOpenAir;
        }
        return base;
    }

    private static double distanceSquared(double x1, double y1, double z1, double x2, double y2, double z2) {
        double dx = x1 - x2;
        double dy = y1 - y2;
        double dz = z1 - z2;
        return dx * dx + dy * dy + dz * dz;
    }
}
