package com.openrealm.pvputility.compat;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LocationSnapUtilTest {

    @Test
    void blockingMaterialFiltersPassableBlocksAndKeepsFullBlocks() {
        assertTrue(LocationSnapUtil.isBlockingMaterial(Material.STONE));
        assertTrue(LocationSnapUtil.isBlockingMaterial(Material.GRASS)); // 1.8 full grass block
        assertTrue(LocationSnapUtil.isBlockingMaterial(Material.WOOD));
        assertFalse(LocationSnapUtil.isBlockingMaterial(Material.AIR));
        assertFalse(LocationSnapUtil.isBlockingMaterial(Material.WATER));
        assertFalse(LocationSnapUtil.isBlockingMaterial(Material.TORCH));
        assertFalse(LocationSnapUtil.isBlockingMaterial(Material.SIGN_POST));
        assertFalse(LocationSnapUtil.isBlockingMaterial(Material.CARPET));
        assertFalse(LocationSnapUtil.isBlockingMaterial(Material.LONG_GRASS));
    }

    @Test
    void locationBlockedDetectsFeetOrHeadObstruction() {
        Map<String, Material> blocks = new HashMap<>();
        blocks.put("10,64,10", Material.STONE);
        World world = mockWorld(blocks);

        assertTrue(LocationSnapUtil.isLocationBlocked(new Location(world, 10.5, 64.0, 10.5)));
        assertTrue(LocationSnapUtil.isLocationBlocked(new Location(world, 10.5, 63.0, 10.5))); // head at y=64
        assertFalse(LocationSnapUtil.isLocationBlocked(new Location(world, 10.5, 65.0, 10.5)));
    }

    @Test
    void afterimageHoversInOpenAirAtMaxRange() {
        World world = mockWorld(new HashMap<>());
        Location airPoint = new Location(world, 5.2, 80.7, -3.4);

        Location resolved = LocationSnapUtil.resolveAfterimageLocation(
                airPoint, new Vector(1, 0, 0), 90.0F, false, 2);

        assertEquals(5.2, resolved.getX(), 1e-6);
        assertEquals(80.7, resolved.getY(), 1e-6);
        assertEquals(-3.4, resolved.getZ(), 1e-6);
        assertEquals(90.0F, resolved.getYaw(), 1e-6);
    }

    @Test
    void afterimageSnapsToNearestStandableSurfaceWhenInsideSolidBlock() {
        Map<String, Material> blocks = new HashMap<>();
        // Floor at y=63, solid wall at (0, 64, 0)
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                blocks.put(x + ",63," + z, Material.STONE);
            }
        }
        blocks.put("0,64,0", Material.STONE);
        World world = mockWorld(blocks);

        Location insideWall = new Location(world, 0.5, 64.2, 0.5);
        Location resolved = LocationSnapUtil.resolveAfterimageLocation(
                insideWall, new Vector(1, 0, 0), 45.0F, true, 2);

        assertFalse(LocationSnapUtil.isLocationBlocked(resolved));
        assertTrue(LocationSnapUtil.isStandable(world, resolved.getBlockX(), resolved.getBlockY(), resolved.getBlockZ()));
    }

    private World mockWorld(Map<String, Material> blockMap) {
        World world = mock(World.class);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(invocation -> {
            int x = invocation.getArgument(0);
            int y = invocation.getArgument(1);
            int z = invocation.getArgument(2);
            Material mat = blockMap.getOrDefault(x + "," + y + "," + z, Material.AIR);
            Block block = mock(Block.class);
            when(block.getType()).thenReturn(mat);
            return block;
        });
        return world;
    }
}
