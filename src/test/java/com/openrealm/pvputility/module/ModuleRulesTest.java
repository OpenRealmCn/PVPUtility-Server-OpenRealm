package com.openrealm.pvputility.module;

import org.bukkit.entity.Arrow;
import org.bukkit.entity.Egg;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.entity.EntityDamageEvent;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class ModuleRulesTest {

    @Test
    void painContractRejectsAtOrBelowThreeHearts() {
        assertFalse(PainContractModule.canActivate(6.0D, 6.0D));
        assertFalse(PainContractModule.canActivate(4.0D, 6.0D));
        assertTrue(PainContractModule.canActivate(6.5D, 6.0D));
        assertTrue(PainContractModule.canActivate(20.0D, 6.0D));
    }

    @Test
    void parasiteBladeEnforces250msInternalCooldownPerPair() {
        Map<String, Long> store = new HashMap<>();
        UUID attacker = UUID.randomUUID();
        UUID targetA = UUID.randomUUID();
        UUID targetB = UUID.randomUUID();

        assertTrue(ParasiteBladeModule.tryAcquirePairCooldown(store, attacker, targetA, 1000L, 250L));
        // Within 0.25s window -> rejected (guards 1.8.9 invulnerability frame duplicates)
        assertFalse(ParasiteBladeModule.tryAcquirePairCooldown(store, attacker, targetA, 1100L, 250L));
        assertFalse(ParasiteBladeModule.tryAcquirePairCooldown(store, attacker, targetA, 1249L, 250L));
        // Different target is independent
        assertTrue(ParasiteBladeModule.tryAcquirePairCooldown(store, attacker, targetB, 1100L, 250L));
        // At/after 250ms -> allowed again
        assertTrue(ParasiteBladeModule.tryAcquirePairCooldown(store, attacker, targetA, 1250L, 250L));
    }

    @Test
    void silentCloakBlocksMeleeAndProjectilesButAllowsPotions() {
        Player player = mock(Player.class);
        Arrow arrow = mock(Arrow.class);
        Snowball snowball = mock(Snowball.class);
        Egg egg = mock(Egg.class);
        ThrownPotion potion = mock(ThrownPotion.class);

        assertTrue(SilentCloakModule.shouldCancelCloakedDamage(player, EntityDamageEvent.DamageCause.ENTITY_ATTACK, true));
        assertTrue(SilentCloakModule.shouldCancelCloakedDamage(arrow, EntityDamageEvent.DamageCause.PROJECTILE, true));
        assertTrue(SilentCloakModule.shouldCancelCloakedDamage(snowball, EntityDamageEvent.DamageCause.PROJECTILE, true));
        assertTrue(SilentCloakModule.shouldCancelCloakedDamage(egg, EntityDamageEvent.DamageCause.PROJECTILE, true));

        // Potion / magic / poison damage must NOT be cancelled
        assertFalse(SilentCloakModule.shouldCancelCloakedDamage(potion, EntityDamageEvent.DamageCause.MAGIC, true));
        assertFalse(SilentCloakModule.shouldCancelCloakedDamage(potion, EntityDamageEvent.DamageCause.PROJECTILE, true));
        assertFalse(SilentCloakModule.shouldCancelCloakedDamage(player, EntityDamageEvent.DamageCause.POISON, true));
        assertFalse(SilentCloakModule.shouldCancelCloakedDamage(player, EntityDamageEvent.DamageCause.WITHER, true));
    }

    @Test
    void silentCloakTracksExactSixSecondWindow() {
        Map<UUID, Long> store = new HashMap<>();
        UUID id = UUID.randomUUID();
        store.put(id, 16000L);

        assertTrue(SilentCloakModule.isCloakedAt(store, id, 10000L));
        assertTrue(SilentCloakModule.isCloakedAt(store, id, 15999L));
        assertFalse(SilentCloakModule.isCloakedAt(store, id, 16000L));
    }

    @Test
    void memoryEchoCooldownAndCrossVersionVoidCheck() {
        Map<UUID, Long> cooldowns = new HashMap<>();
        UUID id = UUID.randomUUID();
        cooldowns.put(id, 40000L);

        assertEquals(30000L, MemoryEchoModule.getRemainingCooldownMs(cooldowns, id, 10000L));
        assertEquals(0L, MemoryEchoModule.getRemainingCooldownMs(cooldowns, id, 40000L));

        // 1.8.8 Overworld minHeight = 0
        assertTrue(MemoryEchoModule.isInVoid(-0.1D, 0));
        assertFalse(MemoryEchoModule.isInVoid(0.0D, 0));

        // 1.20.1 / 26.3 Overworld minHeight = -64
        assertFalse(MemoryEchoModule.isInVoid(-10.0D, -64));
        assertTrue(MemoryEchoModule.isInVoid(-64.5D, -64));
    }

    @Test
    void memoryEchoParticleWindowsMatch1sStartAnd1_5sPreReturn() {
        int delay = 80;       // 4.0s
        int startTicks = 20;  // first 1.0s
        int preReturn = 30;   // final 1.5s (from tick 50 to 80)

        // Start 1.0s window: 0 <= t < 20
        assertTrue(MemoryEchoModule.shouldShowReturnParticles(0, delay, startTicks, preReturn));
        assertTrue(MemoryEchoModule.shouldShowReturnParticles(18, delay, startTicks, preReturn));

        // Middle quiet window: 20 <= t < 50
        assertFalse(MemoryEchoModule.shouldShowReturnParticles(20, delay, startTicks, preReturn));
        assertFalse(MemoryEchoModule.shouldShowReturnParticles(48, delay, startTicks, preReturn));

        // Pre-return 1.5s window: 50 <= t <= 80
        assertTrue(MemoryEchoModule.shouldShowReturnParticles(50, delay, startTicks, preReturn));
        assertTrue(MemoryEchoModule.shouldShowReturnParticles(70, delay, startTicks, preReturn));
        assertTrue(MemoryEchoModule.shouldShowReturnParticles(80, delay, startTicks, preReturn));
    }

    @Test
    void parasiteBladeDurabilityAndResistanceCompensationAreExact() {
        // Iron sword max durability = 250; 20 remaining uses => damage = 230
        assertEquals(230, com.openrealm.pvputility.item.CustomItemFactory.computeDamageForRemainingDurability(250, 20));
        assertEquals(0, com.openrealm.pvputility.item.CustomItemFactory.computeDamageForRemainingDurability(250, 250));
        assertEquals(0, com.openrealm.pvputility.item.CustomItemFactory.computeDamageForRemainingDurability(250, 999));

        // Resistance I (20% cut): 4.0 post-resistance came from 5.0 -> missing 1.0
        assertEquals(1.0D, ParasiteBladeModule.computeResistanceCompensation(4.0D, 6.0D, 1), 1e-6);
        // Resistance II (40% cut): 3.0 post-resistance came from 5.0 -> missing 2.0
        assertEquals(2.0D, ParasiteBladeModule.computeResistanceCompensation(3.0D, 6.0D, 2), 1e-6);
        // Resistance V (100% cut): 0.0 post-resistance -> restores full base damage 6.0
        assertEquals(6.0D, ParasiteBladeModule.computeResistanceCompensation(0.0D, 6.0D, 5), 1e-6);
    }
}
