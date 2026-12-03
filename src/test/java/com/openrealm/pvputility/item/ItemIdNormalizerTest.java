package com.openrealm.pvputility.item;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ItemIdNormalizerTest {

    @Test
    void normalizeIdAppliesOutilityPrefix() {
        assertEquals("Outility:echo_pearl", ItemNbtService.normalizeId("Outility", "echo_pearl"));
        assertEquals("Outility:pain_contract", ItemNbtService.normalizeId("Outility", "PAIN_CONTRACT"));
        assertEquals("Outility:parasite_blade", ItemNbtService.normalizeId("", "parasite_blade"));
    }

    @Test
    void extractModuleKeyMatchesPrefixCaseInsensitively() {
        assertEquals("echo_pearl", ItemNbtService.extractModuleKey("Outility:echo_pearl", "Outility"));
        assertEquals("silent_cloak", ItemNbtService.extractModuleKey("outility:silent_cloak", "Outility"));
        assertEquals("memory_echo", ItemNbtService.extractModuleKey("OUTILITY:MEMORY_ECHO", "Outility"));
    }

    @Test
    void extractModuleKeyRejectsForeignPrefixOrMalformedIds() {
        assertNull(ItemNbtService.extractModuleKey("other:echo_pearl", "Outility"));
        assertNull(ItemNbtService.extractModuleKey("echo_pearl", "Outility"));
        assertNull(ItemNbtService.extractModuleKey("", "Outility"));
        assertNull(ItemNbtService.extractModuleKey(null, "Outility"));
    }
}
