#version 450 core
//FSR upscaling (2026-12-01, phase 1): FSR's display-size output (display values in a float image) over the swapchain image, before
// the hand and the GUI (FsrUpscale.drawOutput), randomly rounded to its 8 bits by the Output Dither setting's mode (dither.glsl; 0 when
// the post-process did not draw the frame: vanilla's colour is copied as it is). The world's colour reaches FSR undithered, so this is
// the only rounding.
layout(binding = 0) uniform sampler2D upscaledTex;
layout(location = 0) uniform vec4 blitParams;//x the dither mode
#import <vulkanmod:visuals/post/dither.glsl>

out vec4 colour;

void main() {
    vec3 c = texelFetch(upscaledTex, ivec2(gl_FragCoord.xy), 0).rgb;
    colour = vec4(clamp(ditherOutput(c, gl_FragCoord.xy, blitParams.x), 0.0, 1.0), 1.0);
}
