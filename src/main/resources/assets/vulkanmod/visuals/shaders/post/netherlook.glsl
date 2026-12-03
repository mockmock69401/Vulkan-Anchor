//2026-11-24 (the user's six Anime Nether references: "작은 불꽃은 어두운 빨간색으로", "큰 불꽃의 몸통은 노란색이면서 테두리는 하얀색, 더 겉은
// 옅은 파란색으로", "용암 느낌도 그라데이션으로 살리는 게 좋아보임 ... 애니메이션 프리셋의 네더에서만"): the Nether's fire and lava under the
// Anime palette (scene_copy.comp endLightParams.w, DimensionUniforms.netherLook; Default and Horror keep them as they were). The small
// flames' dark red is the particles' (ParticleLook.NETHER_ANIME). Imported after lighting.glsl (the marks), postmath.glsl, viewpos.glsl and galaxy.glsl;
// reads the composite's mainColour, mainDepth and invView for the lava's shore.
//
//2026-11-25 (the user, of the thin rims around every shore and pillar: "테두리를 기준으로 잡지 말고 ... 얼룩처럼 나타났다 사라지게"): the
// flame's look no longer looks at where it ends; it takes noise fixed in the world that drifts with time, so its blue comes and goes.
// (The lava's blue blotches of that day, gathered on its shore, gave way to the rift's edge on 2026-12-02, below.)
//
// FIRE (FoliageMarker.FIRE_ALPHA: fire and a lit campfire's flames; not the soul fire's, which keeps its own blue): cel-shaded. Its texels take a flat body (FIRE_BODY, the
// brighter ones FIRE_CORE), and blotches of sky blue pass over it (FIRE_BLOTCH_*). Each keeps the glow's brightness the
// composite gave it (its luminance), so the bloom spreads it as before.
//
// LAVA (EMISSIVE_FLUID_ALPHA), every face. 2026-12-02 (the user, with a video of a glowing rift in a night sky: "네더에서의 용암 얼룩을
// 영상과 같이 표현했으면 좋겠어. 이펙트만 참고하고 색은 용암에 어울리는 색으로 바꿔줘. 기존 용암 텍스쳐는 숨김처리 하고 흐르는 듯한 이펙트로
// 대체해줘"): the cyan blotches on the shore became the rift's torn, glowing edge, and a pool the long silky streaks inside the rift.
// Nothing follows a texel any more: the light is the plain glow of lava's mean texel (netherLavaPlain), the colour a heat ramp (HEAT_*)
// from a crimson trough through orange and gold to a white-hot core, so darker goes toward red as a cooling body's glow does, never olive.
//  - A pool's top flows. Its current runs along the level lines of a stream function psi: a fixed world slope across FLOW_X/FLOW_Z plus a
//    slow noise MEANDER_BLOCKS high, so a lake flows mostly one way and bends where the noise does. A linear function plus bounded noise
//    keeps its scale thousands of blocks out; nothing turns about the world's origin. The soft bands (BAND_*), filaments (FILAMENT_*) and
//    finer threads (THREAD_*) are functions of psi, so they lie along the current however it bends, waved by a warp that drifts with the
//    main current (WARP_*). Their light along each streak (ENVELOPE_*) is read where the lava came from, in two phases of FLOW_PERIOD
//    crossfaded (a flow map), so a bending current never stretches it; psi does not change along the current, so the streaks themselves
//    stay put through the crossfade and never show double.
//  - Its shore takes the rift's edge: a white-hot core line against the shore (EDGE_CORE_*, hotter than the ramp's white: HEAT_OVER, so
//    it blooms), a hot halo just inside it (EDGE_HALO_*) and a glow cooling from orange to red into the lava (EDGE_REACH, EDGE_HOT,
//    EDGE_COOL), torn by noise along it (EDGE_JAG_*), with chips breaking off (FLECK_*) and pulses running along it with the current
//    (PULSE_*). netherShore finds the shore to a pixel: rings of taps tell which way it lies, short searches along that way where it
//    starts; where only the far ring sees the shore, along the axis its taps share (a channel's two banks). A narrow channel keeps the
//    glow in proportion to its width (EDGE_NARROW_SHARE). Neither a pillar in front of the lava nor the face of one standing in it is a
//    shore, only that face's foot (SHORE_COVER_*, SHORE_RISE); nor is a particle over the lava (SHORE_BEYOND), a pixel with nothing
//    drawn or a Distant Horizons LOD past vanilla's distance.
//    Only a top takes the edge: a bottom, seen from under a lava ceiling, flows without one.
//  - A fall's faces take the same streaks running down (FALL_SPEED), so it meets its pool without a seam, but not the edge: its outline is
//    where it meets air or more lava, not a shore, and a column a block wide would be all edge.
//  - Detail fades where it would be narrower than a few pixels (DETAIL_*, a grazing face's footprint stretched), so far lava keeps its
//    mean light without shimmering.

const float NETHER_FIRE_CORE_R = 255.0;
const float NETHER_FIRE_CORE_G = 200.0;
const float NETHER_FIRE_CORE_B = 40.0;
const float NETHER_FIRE_BODY_R = 255.0;
const float NETHER_FIRE_BODY_G = 132.0;
const float NETHER_FIRE_BODY_B = 16.0;
//The texel brightness (largest channel of vanilla's colour) where the body turns to the core, and the band's softness
const float NETHER_FIRE_CORE_AT = 0.82;
const float NETHER_FIRE_SOFT = 0.04;
//The blotches on a flame: sky blue (BLUE_*), LIGHT times the glow's luminance there; their edge narrow
// (FROM .. TO), so a blotch does not fade through a greyish white
const float NETHER_FIRE_BLUE_R = 80.0;
const float NETHER_FIRE_BLUE_G = 175.0;
const float NETHER_FIRE_BLUE_B = 255.0;
const float NETHER_FIRE_BLOTCH_LIGHT = 0.75;
const float NETHER_FIRE_BLOTCH_SCALE = 1.6;
const float NETHER_FIRE_BLOTCH_SPEED = 1.2;
const float NETHER_FIRE_BLOTCH_FROM = 0.58;
const float NETHER_FIRE_BLOTCH_TO = 0.66;
const float NETHER_FIRE_BLOTCH_MOST = 0.6;
//2026-11-25 (the user: "일반 불은 끝 부분이 회색으로 보이고 있어 ... 일반불에 흰색 느낌을 줄여줘"): over a flame's dim tips the blue's light
// fell to a grey, so a blotch shows only where the texel is bright (from BRIGHT_FROM to BRIGHT_TO), and has no white heart
const float NETHER_FIRE_BLOTCH_BRIGHT_FROM = 0.7;
const float NETHER_FIRE_BLOTCH_BRIGHT_TO = 0.92;

//Vanilla lava's mean texel (lava_still.png, display values): its plain glow lights the look, so the look's light never follows a texel
const float NETHER_LAVA_PLAIN_R = 212.0;
const float NETHER_LAVA_PLAIN_G = 90.0;
const float NETHER_LAVA_PLAIN_B = 18.0;
//The heat ramp: each stop's hue (display), its LIGHT (times the plain glow's luminance) and the heat it sits at (AT). The hues are deep
// in red because the tone curve's shoulder turns a bright red-orange to gold and white: at exposure 100 they show a crimson trough
// (DEEP), red, orange, gold, a pale yellow (PALE) and a white-gold core (WHITE)
const float NETHER_HEAT_DEEP_R = 255.0;
const float NETHER_HEAT_DEEP_G = 41.0;
const float NETHER_HEAT_DEEP_B = 22.0;
const float NETHER_HEAT_DEEP_LIGHT = 0.09;
const float NETHER_HEAT_RED_R = 255.0;
const float NETHER_HEAT_RED_G = 54.0;
const float NETHER_HEAT_RED_B = 8.0;
const float NETHER_HEAT_RED_LIGHT = 0.32;
const float NETHER_HEAT_RED_AT = 0.2;
const float NETHER_HEAT_ORANGE_R = 255.0;
const float NETHER_HEAT_ORANGE_G = 67.0;
const float NETHER_HEAT_ORANGE_B = 6.0;
const float NETHER_HEAT_ORANGE_LIGHT = 0.7;
const float NETHER_HEAT_ORANGE_AT = 0.45;
const float NETHER_HEAT_GOLD_R = 255.0;
const float NETHER_HEAT_GOLD_G = 81.0;
const float NETHER_HEAT_GOLD_B = 16.0;
const float NETHER_HEAT_GOLD_LIGHT = 1.22;
const float NETHER_HEAT_GOLD_AT = 0.65;
const float NETHER_HEAT_PALE_R = 255.0;
const float NETHER_HEAT_PALE_G = 100.0;
const float NETHER_HEAT_PALE_B = 37.0;
const float NETHER_HEAT_PALE_LIGHT = 1.63;
const float NETHER_HEAT_PALE_AT = 0.82;
const float NETHER_HEAT_WHITE_R = 255.0;
const float NETHER_HEAT_WHITE_G = 117.0;
const float NETHER_HEAT_WHITE_B = 47.0;
const float NETHER_HEAT_WHITE_LIGHT = 2.41;
//The edge's core line runs past the white stop, up to OVER times the pale-to-white step: hotter than any streak, so it blooms
const float NETHER_HEAT_OVER = 1.6;
//The body's heat: LAVA_HEAT on average, which puts its light near 0.75 of the plain glow (2026-11-25: at vanilla lava's full light a
// warm yellow washed to a pale greenish one). The soft bands add BAND_HEAT across their range, the swell SWELL_HEAT, the envelope
// ENVELOPE_HEAT, the filaments FILAMENT_HEAT and the threads THREAD_HEAT at their peak, less their mean (FILAMENT_MEAN of a peak) so
// that fading them keeps the light; bands faded far away give BAND_FADE_LIFT back, as a convex ramp's mean lies above its value at the
// mean heat
const float NETHER_LAVA_HEAT = 0.43;
const float NETHER_BAND_HEAT = 0.5;
const float NETHER_SWELL_HEAT = 0.12;
const float NETHER_ENVELOPE_HEAT = 0.2;
const float NETHER_FILAMENT_HEAT = 0.4;
const float NETHER_THREAD_HEAT = 0.2;
const float NETHER_FILAMENT_MEAN = 0.16;
const float NETHER_BAND_FADE_LIFT = 0.025;
//The current: the stream function's world slope (a unit vector across the main current, which runs along (-FLOW_Z, FLOW_X)), its
// meander (a noise MEANDER_BLOCKS high with cells MEANDER_SIZE blocks wide, drifting MEANDER_SPEED cells a second), the flow's speed
// (blocks a second) and the stream function's slope under which the flow slows in proportion (the eddy's still heart)
const float NETHER_FLOW_X = 0.6;
const float NETHER_FLOW_Z = 0.8;
const float NETHER_MEANDER_BLOCKS = 26.0;
const float NETHER_MEANDER_SIZE = 36.0;
const float NETHER_MEANDER_SPEED = 0.004;
const float NETHER_FLOW_SPEED = 0.45;
const float NETHER_FLOW_SLOW = 0.6;
//The flow map: a phase's seconds (a whole number of them in the time's 25600 s wrap, though the drift and every noise's time still jump
// there once in about seven hours, as the other looks' do), the phase's shift per block across the current
// (neighbouring streaks do not fade together) and each new cycle's jump through the envelope's noise (no cycle repeats the last)
const float NETHER_FLOW_PERIOD = 4.0;
const float NETHER_FLOW_PHASE_ACROSS = 0.15;
const float NETHER_FLOW_JUMP = 0.37;
//The streaks, in noise cells per block across the current (SCALE) and along it (ALONG): the warp that waves them (cells per block, per
// second, and blocks across), the soft bands (shown from FROM to TO of their noise), the filaments and the finer threads (sharpened by
// SHARP: a line about 4/(SCALE SHARP) blocks wide), and how fast they all change in place (cells a second)
const float NETHER_WARP_SCALE = 0.22;
const float NETHER_WARP_SPEED = 0.05;
const float NETHER_WARP_BLOCKS = 0.9;
const float NETHER_BAND_SCALE = 0.55;
const float NETHER_BAND_ALONG = 0.08;
const float NETHER_BAND_FROM = 0.25;
const float NETHER_BAND_TO = 0.75;
const float NETHER_FILAMENT_SCALE = 1.5;
const float NETHER_FILAMENT_ALONG = 0.12;
const float NETHER_THREAD_SCALE = 3.4;
const float NETHER_THREAD_ALONG = 0.2;
const float NETHER_FILAMENT_SHARP = 12.0;
const float NETHER_LAVA_EVOLVE = 0.03;
//The envelope that lights the streaks along their length: noise cells per block across and along the current, shown from FROM to TO,
// and the share of a filament's light left where it is dark
const float NETHER_ENVELOPE_ACROSS = 0.6;
const float NETHER_ENVELOPE_ALONG = 0.3;
const float NETHER_ENVELOPE_FROM = 0.3;
const float NETHER_ENVELOPE_TO = 0.7;
const float NETHER_ENVELOPE_FLOOR = 0.25;
//A fall's streaks run down at FALL_SPEED blocks a second
const float NETHER_FALL_SPEED = 1.5;
//Detail is kept from none at DETAIL_FROM pixels a period to all at DETAIL_TO; a face seen at a grazing angle has its footprint
// stretched by up to 1/GRAZE
const float NETHER_DETAIL_FROM_PIXELS = 2.0;
const float NETHER_DETAIL_TO_PIXELS = 4.0;
const float NETHER_LAVA_GRAZE = 0.2;
//The faces that take the pool's look and its edge: from a normal's |y| of POOL_FROM (none: a fall's) to POOL_TO (all)
const float NETHER_LAVA_POOL_FROM = 0.6;
const float NETHER_LAVA_POOL_TO = 0.9;
//The shore's rings (blocks away, at least MIN_PIXELS, at most MAX_PIXELS) and the lean by which an open tap's direction counts more the
// later it comes, so open taps that cancel (a channel's middle) still point somewhere open
const float NETHER_SHORE_NEAR = 0.5;
const float NETHER_SHORE_FAR = 2.5;
const float NETHER_SHORE_MIN_PIXELS = 1.5;
const float NETHER_SHORE_MAX_PIXELS = 60.0;
const float NETHER_SHORE_TIE = 0.02;
//The searches: halving steps along the shore's way and along two side rays SIDE_ANGLE (radians) off it (3 for those: a fourth showed
// no difference at a pool's corner and cost 0.07 ms at a shore seen close up), the share of the near ring's radius beyond which the
// shore lies when that ring saw none, and the opposite search's steps and reach (blocks across the lava, at most ACROSS_MAX_PIXELS); a near tap whose cosine to the shore's way is under -OPPOSITE_COS lies on the opposite side (not one of a
// corner's other shore, about 135 degrees off)
const int NETHER_SHORE_STEPS = 5;
const int NETHER_SHORE_SIDE_STEPS = 3;
const float NETHER_SHORE_SIDE_ANGLE = 0.61;
const float NETHER_SHORE_BRACKET = 0.9;
const int NETHER_SHORE_ACROSS_STEPS = 4;
const float NETHER_SHORE_ACROSS = 3.5;
const float NETHER_SHORE_ACROSS_MAX_PIXELS = 180.0;
const float NETHER_SHORE_OPPOSITE_COS = 0.75;
//A tap this much nearer than the lava (blocks, plus a share of the distance) covers it and is no shore
const float NETHER_SHORE_COVER_BLOCKS = 2.0;
const float NETHER_SHORE_COVER_SHARE = 0.1;
//How far over the lava's surface (blocks) a face beside it still counts as its shore: the foot of a pillar or a bank, not the face above
const float NETHER_SHORE_RISE = 0.6;
//A shore's ground goes on this far (blocks, at least MIN_PIXELS) past where a search meets it; a particle over the lava does not
const float NETHER_SHORE_BEYOND = 0.5;
const float NETHER_SHORE_BEYOND_MIN_PIXELS = 2.0;
//The length of the clear taps' summed doubled angles (unit vectors) past which they lie in two opposite lobes: a channel's banks
const float NETHER_SHORE_AXIS = 1.5;
//The edge's core line: blocks wide (at least MIN_PIXELS, at most MAX_PIXELS), its inner side soft from SOFT of its width
const float NETHER_EDGE_CORE_BLOCKS = 0.11;
const float NETHER_EDGE_CORE_MIN_PIXELS = 1.5;
const float NETHER_EDGE_CORE_MAX_PIXELS = 14.0;
const float NETHER_EDGE_CORE_SOFT = 0.45;
//The halo just inside the core: HEAT more, falling off over HALO_BLOCKS (at least MIN_PIXELS, at most MAX_PIXELS)
const float NETHER_EDGE_HALO_BLOCKS = 0.12;
const float NETHER_EDGE_HALO_MIN_PIXELS = 2.0;
const float NETHER_EDGE_HALO_MAX_PIXELS = 14.0;
const float NETHER_EDGE_HALO_HEAT = 0.25;
//The glow: REACH blocks into the lava (in a channel NARROW_SHARE of its width, at most REACH_SHARE of the far ring), its heat from HOT at
// the shore to COOL at its reach (shaped by GLOW_POWER), over the body's fully up to FADE_FROM of its reach
const float NETHER_EDGE_REACH = 0.9;
const float NETHER_EDGE_NARROW_SHARE = 0.3;
const float NETHER_EDGE_REACH_SHARE = 0.85;
const float NETHER_EDGE_HOT = 0.55;
const float NETHER_EDGE_COOL = 0.14;
const float NETHER_EDGE_GLOW_POWER = 1.5;
const float NETHER_EDGE_FADE_FROM = 0.5;
//The tearing: a noise of JAG_SCALE cells per block changing JAG_SPEED cells a second moves the core by up to JAG_CORE of its width and
// the glow by JAG_GLOW of its reach; the chips' finer noise moves the core by up to JAG_FINE of its width more
const float NETHER_EDGE_JAG_SCALE = 2.5;
const float NETHER_EDGE_JAG_SPEED = 0.6;
const float NETHER_EDGE_JAG_CORE = 0.9;
const float NETHER_EDGE_JAG_GLOW = 0.25;
const float NETHER_EDGE_JAG_FINE = 0.5;
//The chips breaking off the core: a noise of FLECK_SCALE cells per block flickering FLECK_SPEED cells a second, a chip from FROM to TO
// of it, FLECK_HEAT hot, from one core width in to OUT of them
const float NETHER_FLECK_SCALE = 10.0;
const float NETHER_FLECK_SPEED = 1.5;
const float NETHER_FLECK_FROM = 0.8;
const float NETHER_FLECK_TO = 0.86;
const float NETHER_FLECK_HEAT = 0.95;
const float NETHER_FLECK_OUT = 3.2;
//The pulses running along the edge with the main current: cells per block, blocks a second, cells a second in place, the noise from
// FROM (dim) to TO (bright); a dim stretch's glow reaches REACH_LOW of its reach and its core is CORE_LOW hot
const float NETHER_PULSE_SCALE = 0.45;
const float NETHER_PULSE_DRIFT = 1.0;
const float NETHER_PULSE_BOIL = 0.3;
const float NETHER_PULSE_FROM = 0.3;
const float NETHER_PULSE_TO = 0.7;
const float NETHER_PULSE_REACH_LOW = 0.55;
const float NETHER_PULSE_CORE_LOW = 0.86;
//The core's heat where a pulse is bright: past the white stop (HEAT_OVER)
const float NETHER_EDGE_CORE_HEAT = 1.1;

//Two octaves of value noise at q (xy where, z the time), about 0.5 on average
float netherNoise(vec3 q) {
    return 0.7*galaxyNoise(q) + 0.3*galaxyNoise(q*2.1 + vec3(17.0, 5.0, 9.0));
}

vec3 netherSrgb(float r, float g, float b) {
    return displayToLinear(vec3(r, g, b)/255.0);
}

//colour scaled to the luminance of lit (the glow the composite gave the pixel)
vec3 netherKeepLight(vec3 colour, vec3 lit) {
    return colour*(luminance(lit)/max(luminance(colour), 1e-4));
}

//A fire pixel's cel look: lit the composite's glow there, vanilla its colour (display), pos its world position (absolute blocks), t the
// time (seconds)
vec3 netherFireLook(vec3 lit, vec3 vanilla, vec3 pos, float t) {
    float m = max(vanilla.r, max(vanilla.g, vanilla.b));
    vec3 body = mix(netherSrgb(NETHER_FIRE_BODY_R, NETHER_FIRE_BODY_G, NETHER_FIRE_BODY_B),
            netherSrgb(NETHER_FIRE_CORE_R, NETHER_FIRE_CORE_G, NETHER_FIRE_CORE_B),
            smoothstep(NETHER_FIRE_CORE_AT - NETHER_FIRE_SOFT, NETHER_FIRE_CORE_AT + NETHER_FIRE_SOFT, m));
    float n = netherNoise(vec3(pos.xz*NETHER_FIRE_BLOTCH_SCALE + pos.y*0.7, t*NETHER_FIRE_BLOTCH_SPEED));
    float blotch = smoothstep(NETHER_FIRE_BLOTCH_FROM, NETHER_FIRE_BLOTCH_TO, n)
            *smoothstep(NETHER_FIRE_BLOTCH_BRIGHT_FROM, NETHER_FIRE_BLOTCH_BRIGHT_TO, m);
    vec3 blue = netherSrgb(NETHER_FIRE_BLUE_R, NETHER_FIRE_BLUE_G, NETHER_FIRE_BLUE_B);
    vec3 shown = netherKeepLight(body, lit);
    return mix(shown, netherKeepLight(blue, lit)*NETHER_FIRE_BLOTCH_LIGHT, blotch*NETHER_FIRE_BLOTCH_MOST);
}

//Vanilla lava's mean texel (display values), for the call site's plain glow
vec3 netherLavaPlain() {
    return vec3(NETHER_LAVA_PLAIN_R, NETHER_LAVA_PLAIN_G, NETHER_LAVA_PLAIN_B)/255.0;
}

//A heat stop: the hue of (r, g, b) (display) at a luminance of light
vec3 netherHeatStop(float r, float g, float b, float light) {
    vec3 c = netherSrgb(r, g, b);
    return c*(light/luminance(c));
}

//The colour of heat h (0 the coolest trough .. 1 white-hot) per unit of the plain glow's luminance
vec3 netherHeat(float h) {
    vec3 c = mix(netherHeatStop(NETHER_HEAT_DEEP_R, NETHER_HEAT_DEEP_G, NETHER_HEAT_DEEP_B, NETHER_HEAT_DEEP_LIGHT),
            netherHeatStop(NETHER_HEAT_RED_R, NETHER_HEAT_RED_G, NETHER_HEAT_RED_B, NETHER_HEAT_RED_LIGHT),
            clamp(h/NETHER_HEAT_RED_AT, 0.0, 1.0));
    c = mix(c, netherHeatStop(NETHER_HEAT_ORANGE_R, NETHER_HEAT_ORANGE_G, NETHER_HEAT_ORANGE_B, NETHER_HEAT_ORANGE_LIGHT),
            clamp((h - NETHER_HEAT_RED_AT)/(NETHER_HEAT_ORANGE_AT - NETHER_HEAT_RED_AT), 0.0, 1.0));
    c = mix(c, netherHeatStop(NETHER_HEAT_GOLD_R, NETHER_HEAT_GOLD_G, NETHER_HEAT_GOLD_B, NETHER_HEAT_GOLD_LIGHT),
            clamp((h - NETHER_HEAT_ORANGE_AT)/(NETHER_HEAT_GOLD_AT - NETHER_HEAT_ORANGE_AT), 0.0, 1.0));
    c = mix(c, netherHeatStop(NETHER_HEAT_PALE_R, NETHER_HEAT_PALE_G, NETHER_HEAT_PALE_B, NETHER_HEAT_PALE_LIGHT),
            clamp((h - NETHER_HEAT_GOLD_AT)/(NETHER_HEAT_PALE_AT - NETHER_HEAT_GOLD_AT), 0.0, 1.0));
    return mix(c, netherHeatStop(NETHER_HEAT_WHITE_R, NETHER_HEAT_WHITE_G, NETHER_HEAT_WHITE_B, NETHER_HEAT_WHITE_LIGHT),
            clamp((h - NETHER_HEAT_PALE_AT)/(1.0 - NETHER_HEAT_PALE_AT), 0.0, NETHER_HEAT_OVER));
}

//Value noise at q as galaxyNoise's, with its slope: x the value, y and z its rate along q.x and q.y
vec3 netherNoiseSlope(vec3 q) {
    vec3 i = floor(q);
    vec3 f = q - i;
    vec3 u = f*f*(3.0 - 2.0*f);
    vec2 du = 6.0*f.xy*(1.0 - f.xy);
    ivec3 c = ivec3(i);
    float k0 = mix(galaxyHash(c), galaxyHash(c + ivec3(0, 0, 1)), u.z);
    float k1 = mix(galaxyHash(c + ivec3(1, 0, 0)), galaxyHash(c + ivec3(1, 0, 1)), u.z);
    float k2 = mix(galaxyHash(c + ivec3(0, 1, 0)), galaxyHash(c + ivec3(0, 1, 1)), u.z);
    float k3 = mix(galaxyHash(c + ivec3(1, 1, 0)), galaxyHash(c + ivec3(1, 1, 1)), u.z);
    float kxy = k0 - k1 - k2 + k3;
    return vec3(k0 + (k1 - k0)*u.x + (k2 - k0)*u.y + kxy*u.x*u.y, du.x*(k1 - k0 + kxy*u.y), du.y*(k2 - k0 + kxy*u.x));
}

//The share of a detail period blocks long kept where a pixel covers footprint blocks
float netherDetail(float period, float footprint) {
    return smoothstep(NETHER_DETAIL_FROM_PIXELS, NETHER_DETAIL_TO_PIXELS, period/footprint);
}

//The streaks at a point along blocks down the current and across blocks across it (slope: how fast across changes per block), drift the
// point carried back with the current (the warp's): x the bands' and swell's heat, y the filaments' and threads' (before the envelope
// lights them), z the across coordinate after the warp, which the envelope follows
vec3 netherStreaks(vec2 drift, float along, float across, float slope, float footprint, float t) {
    float swell = galaxyNoise(vec3(drift*NETHER_WARP_SCALE, t*NETHER_WARP_SPEED));
    float c = across + (swell - 0.5)*NETHER_WARP_BLOCKS;
    float band = smoothstep(NETHER_BAND_FROM, NETHER_BAND_TO,
            galaxyNoise(vec3(c*NETHER_BAND_SCALE, along*NETHER_BAND_ALONG, t*NETHER_LAVA_EVOLVE)));
    float filament = pow(1.0 - abs(2.0*galaxyNoise(vec3(c*NETHER_FILAMENT_SCALE + 37.0, along*NETHER_FILAMENT_ALONG,
            t*NETHER_LAVA_EVOLVE + 11.0)) - 1.0), NETHER_FILAMENT_SHARP);
    float thread = pow(1.0 - abs(2.0*galaxyNoise(vec3(c*NETHER_THREAD_SCALE - 53.0, along*NETHER_THREAD_ALONG,
            t*NETHER_LAVA_EVOLVE + 23.0)) - 1.0), NETHER_FILAMENT_SHARP);
    float bands = netherDetail(1.0/(NETHER_BAND_SCALE*slope), footprint);
    float lines = NETHER_FILAMENT_HEAT*(filament - NETHER_FILAMENT_MEAN)
                    *netherDetail(4.0/(NETHER_FILAMENT_SCALE*slope*NETHER_FILAMENT_SHARP), footprint)
            + NETHER_THREAD_HEAT*(thread - NETHER_FILAMENT_MEAN)
                    *netherDetail(4.0/(NETHER_THREAD_SCALE*slope*NETHER_FILAMENT_SHARP), footprint);
    return vec3(NETHER_BAND_HEAT*(band - 0.5)*bands + NETHER_BAND_FADE_LIFT*(1.0 - bands) + NETHER_SWELL_HEAT*(swell - 0.5), lines, c);
}

//The body's heat from its streaks and the envelope along them, kept the share kept of the envelope's detail (0 far away: its mean);
// 0..1, about 0.5 on average, so only the edge's core passes the ramp's white
float netherBodyHeat(vec3 streaks, float envelope, float kept) {
    float e = mix(0.5, smoothstep(NETHER_ENVELOPE_FROM, NETHER_ENVELOPE_TO, envelope), kept);
    return clamp(NETHER_LAVA_HEAT + streaks.x + NETHER_ENVELOPE_HEAT*(e - 0.5)
            + streaks.y*(NETHER_ENVELOPE_FLOOR + (1.0 - NETHER_ENVELOPE_FLOOR)*2.0*e), 0.0, 1.0);
}

//A pool's heat at x (world xz, absolute blocks)
float netherPoolHeat(vec2 x, float footprint, float t) {
    vec3 meander = netherNoiseSlope(vec3(x/NETHER_MEANDER_SIZE, t*NETHER_MEANDER_SPEED));
    vec2 across = vec2(NETHER_FLOW_X, NETHER_FLOW_Z);
    vec2 current = vec2(-NETHER_FLOW_Z, NETHER_FLOW_X);
    float psi = dot(x, across) + NETHER_MEANDER_BLOCKS*meander.x;
    vec2 slope = across + (NETHER_MEANDER_BLOCKS/NETHER_MEANDER_SIZE)*meander.yz;
    //The lava's way in one phase (blocks): along psi's level lines
    vec2 flow = vec2(-slope.y, slope.x)*(NETHER_FLOW_SPEED*NETHER_FLOW_PERIOD/max(length(slope), NETHER_FLOW_SLOW));
    vec2 drift = x - current*(NETHER_FLOW_SPEED*t);
    vec3 streaks = netherStreaks(drift, dot(drift, current), psi, length(slope), footprint, t);
    float phase = t/NETHER_FLOW_PERIOD + psi*NETHER_FLOW_PHASE_ACROSS;
    float envelope = 0.0;
    for (int k = 0; k < 2; k++) {
        float q = phase + 0.5*float(k);
        float tau = fract(q);
        envelope += (1.0 - abs(2.0*tau - 1.0))*galaxyNoise(vec3(streaks.z*NETHER_ENVELOPE_ACROSS,
                dot(x - flow*(tau - 0.5), current)*NETHER_ENVELOPE_ALONG, floor(q)*NETHER_FLOW_JUMP + 0.5*float(k)));
    }
    return netherBodyHeat(streaks, envelope, netherDetail(1.0/(NETHER_ENVELOPE_ACROSS*length(slope)), footprint));
}

//A fall face's heat at pos (absolute blocks), normal its world normal (not straight up or down). Across the face runs the world axis it
// lies along (a fall's faces are a block's), not the normal's own way: an error in a depth-rebuilt normal would move that by the
// absolute position times the error (2026-12-02 review)
float netherFallHeat(vec3 pos, vec3 normal, float footprint, float t) {
    float side = abs(normal.x) > abs(normal.z) ? pos.z : pos.x;
    float down = pos.y + t*NETHER_FALL_SPEED;
    vec3 streaks = netherStreaks(vec2(side, down), down, side, 1.0, footprint, t);
    return netherBodyHeat(streaks,
            galaxyNoise(vec3(streaks.z*NETHER_ENVELOPE_ACROSS, down*NETHER_ENVELOPE_ALONG, t*NETHER_LAVA_EVOLVE + 5.0)),
            netherDetail(1.0/NETHER_ENVELOPE_ACROSS, footprint));
}

//Whether the pixel q is clear of the lava, where at is its view position: not lava, not something much nearer than the lava (cover: the
// distance under which a tap covers it, a pillar in front of it) and not unknown (no depth: the render distance's edge or a section
// still building; a depth clamped for a Distant Horizons LOD past vanilla's distance, which may carry the lava on). The rings and the
// searches go by this alone, so a search can halve its way to where it turns clear (netherShoreSearch). Two compares, not
// scenePositionFrom: inlined at every tap its LOD branch cost the composite 0.08 ms at a shore seen close up (2560x1404)
bool netherShoreClear(ivec2 q, ivec2 size, float cover, out vec3 at) {
    q = clamp(q, ivec2(0), size - 1);
    at = vec3(0.0);
    if (alphaCode(texelFetch(mainColour, q, 0).a) == EMISSIVE_FLUID_ALPHA_CODE) {
        return false;
    }
    float depth = texelFetch(mainDepth, q, 0).r;
    if (depth == FAR || clampedToLod(depth)) {
        return false;
    }
    at = viewPosition(invVanillaProj, pixelUvGl(q, size), depth);
    return length(at) >= cover;
}

//Among 8 taps r pixels from p (rotated by turn), the clear ones as bits (tap k at turn + k/8 of a turn); each adds its direction to lean,
// by its tie lean over r, and its doubled angle to axis, so taps on a channel's two banks add up there where they cancel in lean
uint netherShoreRing(ivec2 p, ivec2 size, float r, float turn, float cover, inout vec2 lean, inout vec2 axis) {
    uint open = 0u;
    vec3 at;
    for (int k = 0; k < 8; k++) {
        float a = float(k)*0.78539816 + turn;
        vec2 dir = vec2(cos(a), sin(a));
        if (netherShoreClear(p + ivec2(round(dir*r)), size, cover, at)) {
            open |= 1u << uint(k);
            lean += dir*((1.0 + NETHER_SHORE_TIE*float(k))/r);
            axis += vec2(cos(2.0*a), sin(2.0*a));
        }
    }
    return open;
}

//Pixels from p along dir to the shore: where it turns clear between lo and hi, halving steps times (the middle of the last bracket); 1e4
// where it does not, or where what it meets stands more than SHORE_RISE over the lava's surface (surface: the lava pixel's height from
// the camera, blocks), or where it is clear no further than beyond pixels on. 2026-12-02 (in game: a glowing line ran up a pillar's
// sides with chips on it): lava behind a pillar met the pillar's face; a face that high hides lava, only its foot bounds it. And (in
// game: a ring of glow round each lava pop) a particle over the lava is clear but has lava again just past it, where a bank or a
// pillar goes on. Both are asked of the first clear pixel alone, so the halving still sees the shore as one side of a line
float netherShoreSearch(ivec2 p, ivec2 size, vec2 dir, float lo, float hi, int steps, float cover, float surface, float beyond) {
    vec3 at;
    vec3 met = vec3(0.0);
    bool found = false;
    for (int k = 0; k < steps; k++) {
        float m = 0.5*(lo + hi);
        if (netherShoreClear(p + ivec2(round(dir*m)), size, cover, at)) {
            hi = m;
            met = at;
            found = true;
        } else {
            lo = m;
        }
    }
    if (!found && !netherShoreClear(p + ivec2(round(dir*hi)), size, cover, met)) {
        return 1e4;
    }
    vec3 past;
    return (mat3(invView)*met).y - surface < NETHER_SHORE_RISE && netherShoreClear(p + ivec2(round(dir*(hi + beyond))), size, cover, past)
            ? 0.5*(lo + hi) : 1e4;
}

//The nearest of d and two side rays SIDE_ANGLE off way (where two shores meet, a pool's corner)
float netherShoreSides(ivec2 p, ivec2 size, vec2 way, float d, float lo, float hi, float cover, float surface, float beyond) {
    float cs = cos(NETHER_SHORE_SIDE_ANGLE);
    float sn = sin(NETHER_SHORE_SIDE_ANGLE);
    d = min(d, netherShoreSearch(p, size, vec2(way.x*cs - way.y*sn, way.x*sn + way.y*cs), lo, hi, NETHER_SHORE_SIDE_STEPS, cover, surface,
            beyond));
    return min(d, netherShoreSearch(p, size, vec2(way.x*cs + way.y*sn, way.y*cs - way.x*sn), lo, hi, NETHER_SHORE_SIDE_STEPS, cover,
            surface, beyond));
}

//How far a lava pixel lies from the shore (x) and how wide the lava is across it there (y), blocks across the view, and the far ring's
// radius (z, blocks); x 1e4 where no shore is near. The rings' clear taps point the way to the shore; the search along it finds where
// the shore starts, the nearer of two side rays where two shores meet (a pool's corner), and a search the other way the opposite shore.
// Where only the far ring saw clear ground, its taps on a channel's two banks cancel in lean (2026-12-02 review: the nearer bank's glow
// came in with a step, the two banks' widths differed), so the search runs both ways along the axis they share and keeps the nearer bank
vec3 netherShore(ivec2 p, ivec2 size, float dist, float pixel) {
    float cover = dist - NETHER_SHORE_COVER_BLOCKS - NETHER_SHORE_COVER_SHARE*dist;
    float surface = (mat3(invView)*viewPosition(invVanillaProj, pixelUvGl(p, size), texelFetch(mainDepth, p, 0).r)).y;
    float near = clamp(NETHER_SHORE_NEAR/pixel, NETHER_SHORE_MIN_PIXELS, NETHER_SHORE_MAX_PIXELS);
    float far = clamp(NETHER_SHORE_FAR/pixel, NETHER_SHORE_MIN_PIXELS, NETHER_SHORE_MAX_PIXELS);
    float across = clamp(NETHER_SHORE_ACROSS/pixel, NETHER_SHORE_MIN_PIXELS, NETHER_SHORE_ACROSS_MAX_PIXELS);
    float beyond = max(NETHER_SHORE_BEYOND/pixel, NETHER_SHORE_BEYOND_MIN_PIXELS);
    vec2 lean = vec2(0.0);
    vec2 axis = vec2(0.0);
    uint nearOpen = netherShoreRing(p, size, near, 0.39269908, cover, lean, axis);
    uint farOpen = netherShoreRing(p, size, far, 0.19634954, cover, lean, axis);
    if (nearOpen == 0u && farOpen == 0u) {
        return vec3(1e4, 1e4, far*pixel);
    }
    //The clear taps lie in two opposite lobes (a channel) where their doubled angles add up past SHORE_AXIS; a straight shore's half
    // circle of them cancels there
    bool lobes = length(axis) > NETHER_SHORE_AXIS;
    float axisAngle = 0.5*atan(axis.y, lobes ? axis.x : 1.0);
    vec2 ax = lobes ? vec2(cos(axisAngle), sin(axisAngle)) : normalize(lean);
    float d;
    float width;
    if (nearOpen != 0u) {
        vec2 way = normalize(lean);
        d = netherShoreSides(p, size, way, netherShoreSearch(p, size, way, 0.0, near, NETHER_SHORE_STEPS, cover, surface, beyond), 0.0,
                near, cover, surface, beyond);
        //The opposite shore: within the near ring if one of its clear taps lies on the other side, else beyond it, up to ACROSS; and
        // back along the taps' axis where they have one, so both banks of a channel measure alike
        bool back = false;
        for (int k = 0; k < 8; k++) {
            float a = float(k)*0.78539816 + 0.39269908;
            back = back || ((nearOpen & (1u << uint(k))) != 0u && dot(vec2(cos(a), sin(a)), way) < -NETHER_SHORE_OPPOSITE_COS);
        }
        float lo = back ? d : max(d, NETHER_SHORE_BRACKET*near);
        width = d + netherShoreSearch(p, size, -way, lo, back ? max(d, near) : max(lo, across), NETHER_SHORE_ACROSS_STEPS, cover, surface,
                beyond);
        if (lobes && d < 1e4) {
            float lo2 = max(d, NETHER_SHORE_BRACKET*near);
            width = min(width, d + netherShoreSearch(p, size, dot(ax, way) > 0.0 ? -ax : ax, lo2, max(lo2, across),
                    NETHER_SHORE_ACROSS_STEPS, cover, surface, beyond));
        }
    } else {
        float lo = NETHER_SHORE_BRACKET*near;
        float d1 = netherShoreSearch(p, size, ax, lo, far, NETHER_SHORE_STEPS, cover, surface, beyond);
        float d2 = netherShoreSearch(p, size, -ax, lo, far, NETHER_SHORE_STEPS, cover, surface, beyond);
        vec2 way = d1 <= d2 ? ax : -ax;
        float other = max(d1, d2);
        d = netherShoreSides(p, size, way, min(d1, d2), lo, far, cover, surface, beyond);
        width = other < 1e4 ? d + other
                : d + netherShoreSearch(p, size, -way, max(d, lo), max(d, across), NETHER_SHORE_ACROSS_STEPS, cover, surface, beyond);
    }
    return d < 1e4 ? vec3(d, width, far)*pixel : vec3(1e4, 1e4, far*pixel);
}

//A pool's heat h with the shore's edge over it: x its world xz (absolute blocks). Lava with no shore near keeps h (and costs no edge noise)
float netherEdgeHeat(float h, ivec2 p, ivec2 size, float dist, float pixel, float footprint, vec2 x, float t) {
    vec3 shore = netherShore(p, size, dist, pixel);
    if (shore.x >= 1e4) {
        return h;
    }
    float core = clamp(NETHER_EDGE_CORE_BLOCKS, NETHER_EDGE_CORE_MIN_PIXELS*pixel, NETHER_EDGE_CORE_MAX_PIXELS*pixel);
    float reach = max(min(min(NETHER_EDGE_REACH, NETHER_EDGE_NARROW_SHARE*shore.y), NETHER_EDGE_REACH_SHARE*shore.z), pixel);
    float jag = (galaxyNoise(vec3(x*NETHER_EDGE_JAG_SCALE, t*NETHER_EDGE_JAG_SPEED)) - 0.5)
            *2.0*netherDetail(1.0/NETHER_EDGE_JAG_SCALE, footprint);
    float fleck = galaxyNoise(vec3(x*NETHER_FLECK_SCALE, t*NETHER_FLECK_SPEED));
    float fine = netherDetail(1.0/NETHER_FLECK_SCALE, footprint);
    vec2 drift = x - vec2(-NETHER_FLOW_Z, NETHER_FLOW_X)*(NETHER_PULSE_DRIFT*t);
    float pulse = smoothstep(NETHER_PULSE_FROM, NETHER_PULSE_TO, galaxyNoise(vec3(drift*NETHER_PULSE_SCALE, t*NETHER_PULSE_BOIL)));
    float atCore = shore.x - core*(jag*NETHER_EDGE_JAG_CORE + (fleck - 0.5)*2.0*NETHER_EDGE_JAG_FINE*fine);
    float e = (shore.x - jag*NETHER_EDGE_JAG_GLOW*reach)/(reach*mix(NETHER_PULSE_REACH_LOW, 1.0, pulse));
    float glow = 1.0 - smoothstep(NETHER_EDGE_FADE_FROM, 1.0, e);
    h = mix(h, mix(NETHER_EDGE_COOL, NETHER_EDGE_HOT, pow(clamp(1.0 - e, 0.0, 1.0), NETHER_EDGE_GLOW_POWER)), glow);
    float chip = smoothstep(NETHER_FLECK_FROM, NETHER_FLECK_TO, fleck)*fine*smoothstep(core, 1.3*core, atCore)
            *(1.0 - smoothstep(0.7*NETHER_FLECK_OUT*core, NETHER_FLECK_OUT*core, atCore));
    h = mix(h, max(h, NETHER_FLECK_HEAT), chip);
    float halo = clamp(NETHER_EDGE_HALO_BLOCKS, NETHER_EDGE_HALO_MIN_PIXELS*pixel, NETHER_EDGE_HALO_MAX_PIXELS*pixel);
    h += NETHER_EDGE_HALO_HEAT*exp(-max(atCore - core, 0.0)/halo)*glow;
    return mix(h, mix(NETHER_PULSE_CORE_LOW, NETHER_EDGE_CORE_HEAT, pulse), 1.0 - smoothstep(NETHER_EDGE_CORE_SOFT*core, core, atCore));
}

//A lava pixel's look, in place of the composite's glow of its texel (2026-12-02: vanilla's texture hidden on every face): plain the glow
// of a texture-free mean lava texel here, dist its distance (blocks), pixelAngle a pixel's angle, pos its world position (absolute
// blocks), t the time (seconds), normal its face's world normal. A pool's top flows and takes the shore's edge (its bottom, seen from
// under it, flows without one), a fall's faces stream down
vec3 netherLavaLook(ivec2 p, ivec2 size, vec3 plain, float dist, float pixelAngle, vec3 pos, float t, vec3 normal) {
    float pixel = dist*pixelAngle;
    vec3 view = normalize(mat3(invView)*viewRay(invVanillaProj, pixelUvGl(p, size)));
    float footprint = pixel/max(abs(dot(view, normal)), NETHER_LAVA_GRAZE);
    float pool = smoothstep(NETHER_LAVA_POOL_FROM, NETHER_LAVA_POOL_TO, abs(normal.y));
    float heat = 0.0;
    if (pool > 0.0) {
        //Only a top takes the shore's edge: from under a lava ceiling (over glass, say) the faces below it were all shore (2026-12-02
        // review: a white-hot grid along the glass's frames)
        float body = netherPoolHeat(pos.xz, footprint, t);
        heat = pool*(normal.y > 0.0 ? netherEdgeHeat(body, p, size, dist, pixel, footprint, pos.xz, t) : body);
    }
    if (pool < 1.0) {
        heat += (1.0 - pool)*netherFallHeat(pos, normal, footprint, t);
    }
    return netherHeat(heat)*luminance(plain);
}
