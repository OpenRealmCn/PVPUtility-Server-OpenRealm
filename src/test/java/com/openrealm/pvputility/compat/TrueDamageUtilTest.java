package com.openrealm.pvputility.compat;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TrueDamageUtilTest {

    @Test
    void selfTrueDamageSubtractsDirectlyAndClampsAtZero() {
        Player player = mock(Player.class);
        when(player.isDead()).thenReturn(false);
        when(player.getHealth()).thenReturn(10.0D);

        TrueDamageUtil.applySelfTrueDamage(player, 4.0D, true);
        verify(player).setHealth(6.0D);

        Player lowHp = mock(Player.class);
        when(lowHp.isDead()).thenReturn(false);
        when(lowHp.getHealth()).thenReturn(0.5D);

        TrueDamageUtil.applySelfTrueDamage(lowHp, 1.0D, true);
        verify(lowHp).setHealth(0.0D);
    }

    @Test
    void meleeBonusTrueDamagePreSubtractsNormalHit() {
        Player target = mock(Player.class);
        when(target.isDead()).thenReturn(false);
        when(target.getHealth()).thenReturn(14.0D);

        TrueDamageUtil.applyBonusTrueDamageDuringMelee(target, 2.0D, 3.0D, true);
        // 14 - 2 = 12, then vanilla subtracts 3 -> final 9 HP
        verify(target).setHealth(12.0D);
    }

    @Test
    void meleeBonusTrueDamagePreservesKillerAttributionOnLethalHit() {
        Player target = mock(Player.class);
        when(target.isDead()).thenReturn(false);
        when(target.getHealth()).thenReturn(1.5D);

        // True damage (2.0) alone exceeds current HP (1.5), but pending vanilla damage (1.0) > 0:
        // sets HP to 0.001 so Bukkit's pending vanilla melee damage finishes the kill with killer intact.
        TrueDamageUtil.applyBonusTrueDamageDuringMelee(target, 2.0D, 1.0D, true);
        verify(target).setHealth(0.001D);
    }

    @Test
    void meleeBonusTrueDamageKillsDirectlyWhenVanillaDamageIsZero() {
        Player target = mock(Player.class);
        when(target.isDead()).thenReturn(false);
        when(target.getHealth()).thenReturn(1.5D);

        TrueDamageUtil.applyBonusTrueDamageDuringMelee(target, 2.0D, 0.0D, true);
        verify(target).setHealth(0.0D);
    }

    @Test
    void computePostDamageHealthHandlesEdgeValues() {
        assertEquals(6.0D, TrueDamageUtil.computePostDamageHealth(10.0D, 4.0D), 1e-6);
        assertEquals(0.0D, TrueDamageUtil.computePostDamageHealth(2.0D, 5.0D), 1e-6);
        assertEquals(10.0D, TrueDamageUtil.computePostDamageHealth(10.0D, 0.0D), 1e-6);
    }
}
