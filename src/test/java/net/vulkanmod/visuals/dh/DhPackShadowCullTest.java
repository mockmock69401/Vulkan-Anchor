package net.vulkanmod.visuals.dh;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 2026-12-10 (dh_shadow): which LOD boxes reach a shader pack's shadow square (DhExtension.inLightSquare). */
class DhPackShadowCullTest {
    /** A 160-block shadow distance seen from straight above (the light looking down -y). */
    private static Matrix4f lightFromAbove() {
        Matrix4f projection = new Matrix4f().setOrtho(-160, 160, -160, 160, 0.05f, 256, false);
        Matrix4f view = new Matrix4f().lookAt(0, 100, 0, 0, 0, 0, 0, 0, -1);
        return projection.mul(view);
    }

    @Test
    void boxInsideTheSquareCasts() {
        assertTrue(DhExtension.inLightSquare(lightFromAbove(), new float[]{10, -5, 10, 74, 30, 74}));
    }

    @Test
    void boxOverlappingTheEdgeCasts() {
        assertTrue(DhExtension.inLightSquare(lightFromAbove(), new float[]{150, 0, -20, 214, 40, 44}));
    }

    @Test
    void boxPastOneSideIsLeftOut() {
        assertFalse(DhExtension.inLightSquare(lightFromAbove(), new float[]{170, 0, 0, 234, 40, 64}));
        assertFalse(DhExtension.inLightSquare(lightFromAbove(), new float[]{-300, 0, -300, -236, 40, -236}));
    }

    @Test
    void depthAlongTheLightDoesNotLeaveABoxOut() {
        // Far above and below the box's near and far planes: the pass clips it, the cull keeps it
        assertTrue(DhExtension.inLightSquare(lightFromAbove(), new float[]{0, 500, 0, 64, 600, 64}));
        assertTrue(DhExtension.inLightSquare(lightFromAbove(), new float[]{0, -600, 0, 64, -500, 64}));
    }
}
