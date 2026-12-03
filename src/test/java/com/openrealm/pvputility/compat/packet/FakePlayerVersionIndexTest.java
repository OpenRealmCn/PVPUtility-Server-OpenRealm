package com.openrealm.pvputility.compat.packet;

import com.github.retrooper.packetevents.manager.server.ServerVersion;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FakePlayerVersionIndexTest {

    @Test
    void skinLayerMetadataIndexMatchesTargetVersions() {
        assertEquals(10, FakePlayerService.resolveSkinLayerMetadataIndex(ServerVersion.V_1_8_8));
        assertEquals(13, FakePlayerService.resolveSkinLayerMetadataIndex(ServerVersion.V_1_12_2));
        assertEquals(15, FakePlayerService.resolveSkinLayerMetadataIndex(ServerVersion.V_1_14_4));
        assertEquals(16, FakePlayerService.resolveSkinLayerMetadataIndex(ServerVersion.V_1_16_5));
        assertEquals(17, FakePlayerService.resolveSkinLayerMetadataIndex(ServerVersion.V_1_20_1));
        assertEquals(17, FakePlayerService.resolveSkinLayerMetadataIndex(ServerVersion.V_1_21_8));
        assertEquals(16, FakePlayerService.resolveSkinLayerMetadataIndex(ServerVersion.V_1_21_9));
        assertEquals(16, FakePlayerService.resolveSkinLayerMetadataIndex(ServerVersion.V_26_3));
    }
}
