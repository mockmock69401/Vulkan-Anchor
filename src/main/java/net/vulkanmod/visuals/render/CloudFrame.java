package net.vulkanmod.visuals.render;

/**
 * P7h design 3.3: vanilla's cloud layer this frame: the dimension's cloud height, the camera on the cloud map (CloudMath.offset),
 * getCloudColor. 2026-11-28: drift the wind's drift alone (PaintedClouds.drift: the painted clouds move with it, never with the camera).
 */
public record CloudFrame(float height, float offsetX, float offsetZ, float[] colour, float drift) {
    public CloudFrame(float height, float offsetX, float offsetZ, float[] colour) {
        this(height, offsetX, offsetZ, colour, 0);
    }
}
