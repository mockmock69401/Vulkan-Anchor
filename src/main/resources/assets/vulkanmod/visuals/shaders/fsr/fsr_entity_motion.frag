#version 450 core
//FSR upscaling (2026-12-02, phase 4): an entity's own motion where it is the visible surface (FsrEntityMotion). The fragment counts
// only where its view distance matches the main depth's (the entity was drawn there and nothing nearer covers it); there it replaces
// the camera motion fsr_inputs.comp wrote with the corner's own: previous UV minus current UV (FSR's UV: top-left origin, v down), as
// fsr_inputs.comp's fsrMotion.

layout(binding = 0) uniform sampler2D mainDepth;

layout(location = 0) in vec4 clipNow;
layout(location = 1) in vec4 clipBefore;
layout(location = 2) flat in vec2 depthCoefficients;

layout(location = 0) out vec2 motion;

//A fragment matches the main depth within this many blocks plus this share of its distance: above the rounding of re-rasterised
// corners and of the depth (about 0.003 blocks at 50, 0.05 at 200), below the gap to a fence or grass in front (2026-12-02 review: 1%
// let surfaces half a block before a mob at 50 blocks take its motion)
const float MATCH_BLOCKS = 0.01;
const float MATCH_SHARE = 0.002;

float viewDistance(float depth) {
    return depthCoefficients.y/(depth + depthCoefficients.x);
}

vec2 fsrUv(vec4 clip) {
    return vec2(clip.x/clip.w*0.5 + 0.5, 0.5 - clip.y/clip.w*0.5);
}

void main() {
    float scene = viewDistance(texelFetch(mainDepth, ivec2(gl_FragCoord.xy), 0).r);
    float own = viewDistance(gl_FragCoord.z);
    if (!(abs(own - scene) <= MATCH_BLOCKS + MATCH_SHARE*scene) || clipNow.w <= 0.0 || clipBefore.w <= 0.0) {
        discard;
    }
    motion = fsrUv(clipBefore) - fsrUv(clipNow);
}
