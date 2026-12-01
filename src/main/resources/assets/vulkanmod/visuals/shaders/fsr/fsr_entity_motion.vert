#version 450 core
//FSR upscaling (2026-12-02, phase 4): the moved entities' triangles (FsrMotionCapture.pair) drawn over FSR's motion vectors
// (FsrEntityMotion). Each corner comes with its clip position now and a frame ago, both through the unjittered projections; it is
// rasterised where vanilla drew it, so this frame's jitter is added back (the projection's NDC offset, TaaJitter).

layout(location = 0) in vec4 ClipNow;
layout(location = 1) in vec4 ClipBefore;

//xy this frame's jitter (NDC), zw the projection's m22 and m32 (a fragment's view distance is m32 / (depth + m22))
layout(location = 0) uniform vec4 motionParams;

layout(location = 0) out vec4 clipNow;
layout(location = 1) out vec4 clipBefore;
layout(location = 2) flat out vec2 depthCoefficients;

void main() {
    clipNow = ClipNow;
    clipBefore = ClipBefore;
    depthCoefficients = motionParams.zw;
    gl_Position = vec4(ClipNow.xy + motionParams.xy*ClipNow.w, ClipNow.zw);
}
