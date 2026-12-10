package net.vulkanmod.visuals.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 2026-12-10: which of the shadow pass's attachments a pack's dh_shadow writes (PackShadow.Lods.writes). */
class DhShadowTargetsTest {
    @Test
    void theSameTargetsWriteEveryAttachment() {
        assertEquals(2, PackShadow.Lods.writes(new int[]{0, 1}, new int[]{0, 1}));
    }

    @Test
    void fewerTargetsInOrderWriteTheFirstAndKeepTheRest() {
        // Noble: dh_shadow writes shadowcolor0, its shadow program 0 and 1
        assertEquals(1, PackShadow.Lods.writes(new int[]{0}, new int[]{0, 1}));
        assertEquals(0, PackShadow.Lods.writes(new int[0], new int[]{0, 1}));
    }

    @Test
    void targetsOutOfTheShadowProgramsOrderAreRefused() {
        assertEquals(-1, PackShadow.Lods.writes(new int[]{1}, new int[]{0, 1}));
        assertEquals(-1, PackShadow.Lods.writes(new int[]{0, 2}, new int[]{0, 1}));
        assertEquals(-1, PackShadow.Lods.writes(new int[]{0}, new int[0]));
    }
}
