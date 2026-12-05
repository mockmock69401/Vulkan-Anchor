//2026-11-24 (the user's six Anime Nether references: "작은 불꽃은 어두운 빨간색으로", "큰 불꽃의 몸통은 노란색이면서 테두리는 하얀색, 더 겉은
// 옅은 파란색으로", "용암 느낌도 그라데이션으로 살리는 게 좋아보임 ... 애니메이션 프리셋의 네더에서만"): the Nether's fire and lava under the
// Anime palette (scene_copy.comp endLightParams.w, DimensionUniforms.netherLook; Default and Horror keep them as they were). The small
// flames' dark red is the particles' (ParticleLook.NETHER_ANIME). Imported after lighting.glsl (the marks), postmath.glsl, viewpos.glsl and galaxy.glsl;
// reads the composite's mainColour, mainDepth, terrainDepth and invView for the lava's shore.
//
//2026-11-25 (the user, of the thin rims around every shore and pillar: "테두리를 기준으로 잡지 말고 ... 얼룩처럼 나타났다 사라지게"): the
// flame's look no longer looks at where it ends; it takes noise fixed in the world that drifts with time, so its blue comes and goes.
// (The lava's blue blotches of that day, gathered on its shore, gave way to the rift's edge on 2026-12-02, below.)
//
// FIRE (FoliageMarker.FIRE_ALPHA: fire and a lit campfire's flames; not the soul fire's, which keeps its own blue): cel-shaded. Its texels take a flat body (FIRE_BODY, the
// brighter ones FIRE_CORE), and blotches of sky blue pass over it (FIRE_BLOTCH_*). Each keeps the glow's brightness the
// composite gave it (its luminance), so the bloom spreads it as before.
//
// LAVA (EMISSIVE_FLUID_ALPHA), every face. 2026-12-02 (the user, with a video of a glowing rift: "기존 용암 텍스쳐는 숨김처리 하고 흐르는 듯한
// 이펙트로 대체해줘"): nothing follows a texel; the light is the plain glow of lava's mean texel (netherLavaPlain). 2026-12-03 (the user,
// with a video of a toon lava lake: its colours, the bluish rim, the bubbles and the sandy texture, in detail): a soft, painterly lake.
//  - The body is a bright, even orange whose shade lives in green: a trough a deeper orange, a crest a yellower one, never red or brown
//    (the LAVA_* stops, named by what they show on screen). Its shade s runs -1 (trough) .. 0 (median) .. 1 (crest) .. 2 (glint).
//  - A pool's top and bottom flow: soft dunes, a slowly drifting height field (DUNE_*) shaded by its height and lit from a fixed way
//    (DUNE_LAMP_*), ride the current along the level lines of the stream function psi (a fixed world slope across FLOW_X/FLOW_Z plus the
//    slow MEANDER_* noise), DRIFT_SPEED blocks a second; a fine sandy grain (GRAIN_*) rides with them.
//  - A top adds ripple marks in patches (RIPPLE_*) whose facets catch a low light ahead of the eye (GLINT_*), so short glints twinkle
//    where the view grazes the lake (its far part) and move as the eye does; bubbles (BUBBLE_*: the spec shared with the Java side that
//    spawns each pop's flame and sparks) swell into glowing domes, shaded from their height field and raised a little toward the eye
//    (BUBBLE_SHIFT), and leave a thin ring spreading as they sink; a site whose centre is on a bank has none (the Java side pops only a
//    centre over lava).
//  - Its shore takes swells, as waves lap a beach (SURF_*; 2026-12-04, the user: "파란 테두리가 항상 있어야 할 필요는 없어. 또 블록 주변
//    흰색 선이 오히려 어색해보이는 거 같아": a turquoise band ran round every shore, swelled to fill every narrow pocket, and a pale foam
//    line traced the blocks a block and a quarter further in; the line is gone. Then "파란 테두리는 해변의 물결같은 이팩트로 만들어져야
//    해"). A point of the shore takes one every SURF_PERIOD seconds: specks of a lighter turquoise three quarters of a block out gather
//    into a thin line that runs in to the shore, turning turquoise and widening as it nears; it lands as a wash a few tenths of a block
//    wide against the shore, which drains back to it and breaks into specks as the next is born. The phase changes with the lava's
//    place, so the swells run along the shore (and where it falls toward the shore one runs in quicker); some do not come, so a stretch
//    of shore is often bare. Its distances are the lava surface's, in blocks, the
//    same at any view angle, its edges waved by noise (RIM_WOBBLE_*) so they never trace the blocks, a line a pixel or two wide at least;
//    a warm glow (RIM_GLOW) rings the turquoise.
//    A pool's shore is always a block's edge, so netherShore reads it block by block: each block around the pixel's own on the lava's
//    level is tested at one point at the lava's height, by the terrain the depth buffer holds along its ray. Lava there is no shore, nor
//    is nothing drawn, a Distant Horizons LOD or a point off the screen; where something is drawn over the terrain (a strider, a lava pop:
//    the composite's terrainDepth differs) the block's middle is tested instead. Ground at the point or behind and below it is a shore, and
//    so is a block's face in front of it at the lava's level (SHORE_RISE: a bridge high over the lava is none), in the block that face
//    stands in (netherFaceBlock). The nearest shore block's distance places the swells. Only a top takes the shore and the bubbles: a
//    bottom, seen from under a lava ceiling, flows without them.
//  - A fall's faces take the streaks running down (FALL_SPEED, the 2026-12-02 streaks) in the same palette (FALL_SHADE).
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
//The palette (2026-12-03, measured on the user's reference: red stays 240-253 on the screen, the shade lives in green): each stop's hue
// (display) and its LIGHT (times the plain glow's luminance), the reference's colours carried back through the Anime chain (exposure
// 110, the tone knee near 0.57, saturation and contrast 105) at the default Block Glow, so they show about: a trough (240, 118, 10), the
// body's median (247, 150, 32), a crest (251, 174, 53) and a glint or a bubble's top (253, 200, 52). The hues' green falls toward the
// glint because the tone curve's shoulder squeezes red far more than green: on the screen every stop up is yellower. Calibrated in game
// against the reference: the body's median shows about (243, 156, 33), its blue raised over the first draft's so the orange is not red
const float NETHER_LAVA_TROUGH_R = 255.0;
const float NETHER_LAVA_TROUGH_G = 106.0;
const float NETHER_LAVA_TROUGH_B = 30.0;
const float NETHER_LAVA_TROUGH_LIGHT = 0.25;
const float NETHER_LAVA_BODY_R = 255.0;
const float NETHER_LAVA_BODY_G = 107.0;
const float NETHER_LAVA_BODY_B = 45.0;
const float NETHER_LAVA_BODY_LIGHT = 0.4;
const float NETHER_LAVA_CREST_R = 255.0;
const float NETHER_LAVA_CREST_G = 99.0;
const float NETHER_LAVA_CREST_B = 48.0;
const float NETHER_LAVA_CREST_LIGHT = 0.61;
const float NETHER_LAVA_GLINT_R = 255.0;
const float NETHER_LAVA_GLINT_G = 92.0;
const float NETHER_LAVA_GLINT_B = 40.0;
const float NETHER_LAVA_GLINT_LIGHT = 0.94;
//The swells' turquoise (about (120, 228, 186) on the screen, as the reference's), and the lighter turquoise of a young front and of the
// specks (PALE_*, a touch lighter and bluer; never a white nor a cream: 2026-12-04, in game, a first (150, 255, 220) at 0.55 read near
// white over the orange)
const float NETHER_RIM_R = 108.0;
const float NETHER_RIM_G = 255.0;
const float NETHER_RIM_B = 185.0;
const float NETHER_RIM_LIGHT = 0.49;
const float NETHER_RIM_PALE_R = 118.0;
const float NETHER_RIM_PALE_G = 255.0;
const float NETHER_RIM_PALE_B = 200.0;
const float NETHER_RIM_PALE_LIGHT = 0.53;

//The streaks a fall's faces take (2026-12-02's, running down): the body's heat LAVA_HEAT on average, the soft bands adding BAND_HEAT
// across their range, the swell SWELL_HEAT, the envelope ENVELOPE_HEAT, the filaments FILAMENT_HEAT and the threads THREAD_HEAT at their
// peak, less their mean (FILAMENT_MEAN of a peak) so that fading them keeps the light; bands faded far away give BAND_FADE_LIFT back
const float NETHER_LAVA_HEAT = 0.43;
const float NETHER_BAND_HEAT = 0.5;
const float NETHER_SWELL_HEAT = 0.12;
const float NETHER_ENVELOPE_HEAT = 0.2;
const float NETHER_FILAMENT_HEAT = 0.4;
const float NETHER_THREAD_HEAT = 0.2;
const float NETHER_FILAMENT_MEAN = 0.16;
const float NETHER_BAND_FADE_LIFT = 0.025;
//The streaks, in noise cells per block across the fall and along it (SCALE, ALONG): the warp that waves them (cells per block, per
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
//The envelope that lights the streaks along their length: noise cells per block across and along, shown from FROM to TO, and the share
// of a filament's light left where it is dark
const float NETHER_ENVELOPE_ACROSS = 0.6;
const float NETHER_ENVELOPE_ALONG = 0.3;
const float NETHER_ENVELOPE_FROM = 0.3;
const float NETHER_ENVELOPE_TO = 0.7;
const float NETHER_ENVELOPE_FLOOR = 0.25;
//A fall's streaks run down at FALL_SPEED blocks a second; their heat about LAVA_HEAT turns to the palette's shade times FALL_SHADE (a
// soft band's range spans trough to crest, a filament's peak a glint)
const float NETHER_FALL_SPEED = 1.5;
const float NETHER_FALL_SHADE = 4.0;

//The current: the stream function's world slope (a unit vector across the main current, which runs along (-FLOW_Z, FLOW_X)) and its
// meander (a noise MEANDER_BLOCKS high with cells MEANDER_SIZE blocks wide, drifting MEANDER_SPEED cells a second); the pool's detail
// drifts DRIFT_SPEED blocks a second along the main current (calmer than 2026-12-02's 0.45), following psi's level lines where it bends
const float NETHER_FLOW_X = 0.6;
const float NETHER_FLOW_Z = 0.8;
const float NETHER_MEANDER_BLOCKS = 26.0;
const float NETHER_MEANDER_SIZE = 36.0;
const float NETHER_MEANDER_SPEED = 0.004;
const float NETHER_DRIFT_SPEED = 0.25;
//The dunes: noise cells per block across the current (per unit of psi) and along it (a dune a little longer across the current than
// along it, as sand ripples lie), a finer octave OCTAVE times as fine and SMALL as high, changing in place EVOLVE cells a second; their
// shade CREST per unit of height (crest up, trough down) and LAMP per unit of the light their slopes catch from the fixed way LAMP_X/Y/Z,
// beyond what flat lava catches, the slopes RELIEF blocks high per unit of the height field
const float NETHER_DUNE_ACROSS = 0.22;
const float NETHER_DUNE_ALONG = 0.26;
const float NETHER_DUNE_OCTAVE = 2.3;
const float NETHER_DUNE_SMALL = 0.4;
const float NETHER_DUNE_EVOLVE = 0.025;
const float NETHER_DUNE_CREST = 3.0;
const float NETHER_DUNE_LAMP = 3.7;
const float NETHER_DUNE_RELIEF = 1.4;
const float NETHER_DUNE_LAMP_X = 0.55;
const float NETHER_DUNE_LAMP_Y = 0.62;
const float NETHER_DUNE_LAMP_Z = -0.56;
//The sandy grain: cells per block (per unit of psi across), SHARE of them holding a speck (half paler, half deeper), a speck RADIUS
// blocks with a solid CORE share of it, its shade SHADE either way; psi's slope is taken as at least SLOPE_LEAST where it spreads a speck
const float NETHER_GRAIN_SCALE = 3.0;
const float NETHER_GRAIN_SHARE = 0.5;
const float NETHER_GRAIN_RADIUS = 0.03;
const float NETHER_GRAIN_CORE = 0.35;
const float NETHER_GRAIN_SHADE = 0.8;
const float NETHER_GRAIN_SLOPE_LEAST = 0.3;
const int NETHER_GRAIN_SEED = 4099;
//The ripple marks: crests across the current, ANGLE radians off square to it, FREQ crests a block, their slope SLOPE at most, bent WARP
// crests by the patch noise into arcs; shown in patches (noise cells per block across and along, from FROM to TO of it) that change
// EVOLVE cells a second
const float NETHER_RIPPLE_FREQ = 1.7;
const float NETHER_RIPPLE_ANGLE = 0.25;
const float NETHER_RIPPLE_SLOPE = 0.32;
const float NETHER_RIPPLE_WARP = 2.5;
const float NETHER_RIPPLE_PATCH_ACROSS = 0.3;
const float NETHER_RIPPLE_PATCH_ALONG = 0.45;
const float NETHER_RIPPLE_FROM = 0.55;
const float NETHER_RIPPLE_TO = 0.75;
const float NETHER_RIPPLE_EVOLVE = 0.05;
//The glints: a light ELEVATION radians over the way the eye looks, so a ripple's facet tilted toward it catches it where the view grazes
// the lake; SHINE the highlight's sharpness, SHADE the shade a full glint adds (beyond what the dunes alone catch), MEAN its share where
// the ripples are too fine to show; none where the eye looks down on the lava steeper than STEEP_FROM .. STEEP_TO (the sine of the angle)
const float NETHER_GLINT_ELEVATION = 0.2;
const float NETHER_GLINT_SHINE = 90.0;
const float NETHER_GLINT_SHADE = 2.4;
const float NETHER_GLINT_MEAN = 0.04;
const float NETHER_GLINT_STEEP_FROM = 0.3;
const float NETHER_GLINT_STEEP_TO = 0.5;

//The bubbles (2026-12-03), shared with the Java side that spawns each pop's flame and sparks: keep these names, the hashes and the timing
// (netherBubble). A site per CELL blocks square in SHARE of the cells, popping every PERIOD_MIN..PERIOD_MAX seconds, its centre within
// JITTER/2 cells of the cell's middle; its dome RADIUS_MIN..RADIUS_MAX blocks swells for GROW seconds to RISE times its radius high, pops
// and falls back over SINK (the pop's flame rides it down); a ring spreads for RING seconds after the pop to RING_REACH times the radius
const float NETHER_BUBBLE_CELL = 5.0;
const float NETHER_BUBBLE_SHARE = 0.55;
const float NETHER_BUBBLE_PERIOD_MIN = 7.0;
const float NETHER_BUBBLE_PERIOD_MAX = 12.0;
const float NETHER_BUBBLE_JITTER = 0.4;
const float NETHER_BUBBLE_RADIUS_MIN = 0.7;
const float NETHER_BUBBLE_RADIUS_MAX = 1.0;
const float NETHER_BUBBLE_GROW = 2.5;
const float NETHER_BUBBLE_SINK = 0.9;
const float NETHER_BUBBLE_RING = 1.0;
const float NETHER_BUBBLE_RING_REACH = 1.4;
const float NETHER_BUBBLE_RISE = 0.4;
//The dome's look: TOP the shade its top adds (a crest plus TOP: a glint's yellow), LAMP per unit
// of the light its slopes catch from the dunes' way; it is seen up to SHIFT blocks toward the eye (it stands up a little at a grazing
// view, within its cell). The ring starts at RING_FROM of the radius, WIDTH blocks wide (at least MIN_PIXELS), SHADE bright as it starts
const float NETHER_BUBBLE_TOP = 2.0;
const float NETHER_BUBBLE_LAMP = 3.0;
const float NETHER_BUBBLE_SHIFT = 0.45;
const float NETHER_BUBBLE_RING_FROM = 0.6;
const float NETHER_BUBBLE_RING_WIDTH = 0.07;
const float NETHER_BUBBLE_RING_MIN_PIXELS = 1.5;
const float NETHER_BUBBLE_RING_SHADE = 1.6;

//Detail is kept from none at DETAIL_FROM pixels a period to all at DETAIL_TO; a face seen at a grazing angle has its footprint
// stretched by up to 1/GRAZE
const float NETHER_DETAIL_FROM_PIXELS = 2.0;
const float NETHER_DETAIL_TO_PIXELS = 4.0;
const float NETHER_LAVA_GRAZE = 0.2;
//The faces that take the pool's look and its shore: from a normal's |y| of POOL_FROM (none: a fall's) to POOL_TO (all)
const float NETHER_LAVA_POOL_FROM = 0.6;
const float NETHER_LAVA_POOL_TO = 0.9;
//2026-12-03 (in game, the three drafts' screen searches: a pocket's band came out in jagged steps, the foam line in dashes scattered over
// the pool and a pillar's foot smeared): a lava pool's shore is always a block's edge, so netherShore reads it block by block. Every block
// within REACH of the pixel's own on the lava's level and nearer than RANGE blocks is tested at one point, INSET into it from its point
// nearest the pixel (at least INSET_PIXELS on the screen, at most its middle). A hit this far (TOLERANCE blocks plus TOLERANCE_SHARE of
// the distance) from that point along its ray is that point. Only the terrain counts: where something was drawn over the test point
// later (terrainDepth, the depth right after the opaque terrain, differs: a strider, a lava pop, the hit outline; 2026-12-04, the review:
// they stand or drift in the lava and were taken for banks) the block's middle is tested instead, and where that is drawn over too the
// block is unknown. The swells and their glow end within RANGE of the shore (2026-12-04: a window of 2 blocks was for the foam line and
// the pocket's width, both gone)
const int NETHER_SHORE_REACH = 1;
const float NETHER_SHORE_RANGE = 1.0;
const float NETHER_SHORE_INSET = 0.15;
const float NETHER_SHORE_INSET_PIXELS = 2.0;
const float NETHER_SHORE_TOLERANCE = 0.04;
const float NETHER_SHORE_TOLERANCE_SHARE = 0.004;
//A block met in front of a tested point counts as a shore only up to this far over the lava's surface (blocks)
const float NETHER_SHORE_RISE = 1.5;
//The swells fade out from FADE_FROM to FADE_TO blocks per pixel (across the shore or on the face, the more), where blocks are too small on
// the screen to be read one by one
const float NETHER_SHORE_FADE_FROM = 0.35;
const float NETHER_SHORE_FADE_TO = 0.6;
//The surf's swells (2026-12-04, the user: "파란 테두리는 해변의 물결같은 이팩트로 만들어져야 해"): a point of the shore takes one every
// PERIOD seconds. Over the first ARRIVE of its period a front born FAR blocks out and BORN_WIDTH blocks wide runs in to the shore (slow,
// quick, slow) and widens to WASH blocks, most of it as it nears (its run to the power WIDEN); it lands as a wash against the shore that
// drains back to it over the rest of the period. The phase is offset by a noise of PHASE_SCALE cells per block at the lava pixel
// (PHASE_SPAN periods across the noise's range), drifting PHASE_DRIFT cells a second, so neighbouring stretches of shore are at different
// points of their swells and the swells run along the shore; it changes across the shore too, so where it falls toward the shore a front
// runs in quicker (2026-12-04, the review: at about 7% of the shore more than twice as quick), which reads as a livelier swell, not a seam
const float NETHER_SURF_PERIOD = 3.2;
const float NETHER_SURF_FAR = 0.75;
const float NETHER_SURF_BORN_WIDTH = 0.08;
const float NETHER_SURF_WASH = 0.42;
const float NETHER_SURF_ARRIVE = 0.5;
const float NETHER_SURF_WIDEN = 2.0;
const float NETHER_SURF_PHASE_SCALE = 0.3;
const float NETHER_SURF_PHASE_SPAN = 2.0;
const float NETHER_SURF_PHASE_DRIFT = 0.03;
//A swell's look over its life, in shares of its run in and of its drain: it fades in over the run's first BORN; it is specks at first,
// gathering into a solid line from GATHER_FROM to GATHER_TO of the run, a line that turns from the lighter turquoise to the turquoise from
// TINT_FROM to TINT_TO; the wash breaks back into specks from DISSOLVE_FROM to DISSOLVE_TO of the drain, and they fade from FADE to its end
const float NETHER_SURF_BORN = 0.15;
const float NETHER_SURF_GATHER_FROM = 0.25;
const float NETHER_SURF_GATHER_TO = 0.6;
const float NETHER_SURF_TINT_FROM = 0.35;
const float NETHER_SURF_TINT_TO = 0.85;
const float NETHER_SURF_DISSOLVE_FROM = 0.4;
const float NETHER_SURF_DISSOLVE_TO = 0.85;
const float NETHER_SURF_FADE = 0.75;
//Which swells come, and how wide: a noise of SIZE_SCALE cells per block, SIZE_STEP cells further along for each next swell (the step
// falls as a swell ends, when nothing of it shows), none at SIZE_FROM and a full swell from SIZE_TO; a swell narrows to nothing toward the
// ends of the stretch it comes on
const float NETHER_SURF_SIZE_SCALE = 0.25;
const float NETHER_SURF_SIZE_STEP = 0.618;
const float NETHER_SURF_SIZE_FROM = 0.4;
const float NETHER_SURF_SIZE_TO = 0.5;
//The specks a young front and a draining wash are made of: SCALE cells per block, SHARE of them holding one, RADIUS blocks with a solid
// CORE share of it, drawn afresh for each swell; they lie up to SPREAD blocks beyond the front either way. Where they would be under a
// couple of pixels they fade to their mean cover (MEAN: SHARE of a cell times a speck's area times its profile's mean)
const float NETHER_SPECK_SCALE = 6.0;
const float NETHER_SPECK_SHARE = 0.55;
const float NETHER_SPECK_RADIUS = 0.05;
const float NETHER_SPECK_CORE = 0.4;
const float NETHER_SPECK_SPREAD = 0.08;
const float NETHER_SPECK_MEAN = NETHER_SPECK_SHARE*3.14159265*NETHER_SPECK_RADIUS*NETHER_SPECK_SCALE*NETHER_SPECK_RADIUS*NETHER_SPECK_SCALE
        *(NETHER_SPECK_CORE*NETHER_SPECK_CORE + (1.0 - NETHER_SPECK_CORE)*(0.3 + 0.7*NETHER_SPECK_CORE));
const int NETHER_SPECK_SEED = 6151;
//A swell's edges: the distance from the shore waved by WOBBLE blocks either way at the shore and WOBBLE (1 + WOBBLE_FAR d) at d blocks
// out (a young front wanders more), by a noise of WOBBLE_SCALE cells per block changing WOBBLE_SPEED cells a second, so they never trace
// the blocks; a line at least MIN_PIXELS wide (a thinner one is drawn that wide and fainter), its edges soft over SOFT_BLOCKS (at least
// SOFT_PIXELS)
const float NETHER_RIM_MIN_PIXELS = 1.5;
const float NETHER_RIM_WOBBLE = 0.08;
const float NETHER_RIM_WOBBLE_FAR = 1.5;
const float NETHER_RIM_WOBBLE_SCALE = 1.3;
const float NETHER_RIM_WOBBLE_SPEED = 0.1;
const float NETHER_RIM_SOFT_BLOCKS = 0.05;
const float NETHER_RIM_SOFT_PIXELS = 1.5;
//The orange round the turquoise glows GLOW brighter (shade) at its edge, falling off over GLOW_BLOCKS (at least a pixel), as the
// turquoise comes and goes; all of a swell fades out from END blocks from the shore and is gone by SHORE_RANGE
const float NETHER_RIM_GLOW = 0.5;
const float NETHER_RIM_GLOW_BLOCKS = 0.15;
const float NETHER_RIM_END = 0.85;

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

//A stop: the hue of (r, g, b) (display) at a luminance of light
vec3 netherLavaStop(float r, float g, float b, float light) {
    vec3 c = netherSrgb(r, g, b);
    return c*(light/luminance(c));
}

//The body's colour at shade s per unit of the plain glow's luminance: 0 its median, -1 a trough (no deeper), 1 a crest, 2 a glint (no
// brighter)
vec3 netherLavaShade(float s) {
    vec3 body = netherLavaStop(NETHER_LAVA_BODY_R, NETHER_LAVA_BODY_G, NETHER_LAVA_BODY_B, NETHER_LAVA_BODY_LIGHT);
    vec3 c = s < 0.0
            ? mix(body, netherLavaStop(NETHER_LAVA_TROUGH_R, NETHER_LAVA_TROUGH_G, NETHER_LAVA_TROUGH_B, NETHER_LAVA_TROUGH_LIGHT),
                    min(-s, 1.0))
            : mix(body, netherLavaStop(NETHER_LAVA_CREST_R, NETHER_LAVA_CREST_G, NETHER_LAVA_CREST_B, NETHER_LAVA_CREST_LIGHT),
                    min(s, 1.0));
    return mix(c, netherLavaStop(NETHER_LAVA_GLINT_R, NETHER_LAVA_GLINT_G, NETHER_LAVA_GLINT_B, NETHER_LAVA_GLINT_LIGHT),
            clamp(s - 1.0, 0.0, 1.0));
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
// 0..1, about 0.5 on average
float netherBodyHeat(vec3 streaks, float envelope, float kept) {
    float e = mix(0.5, smoothstep(NETHER_ENVELOPE_FROM, NETHER_ENVELOPE_TO, envelope), kept);
    return clamp(NETHER_LAVA_HEAT + streaks.x + NETHER_ENVELOPE_HEAT*(e - 0.5)
            + streaks.y*(NETHER_ENVELOPE_FLOOR + (1.0 - NETHER_ENVELOPE_FLOOR)*2.0*e), 0.0, 1.0);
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

//The current's coordinates at x (world xz, absolute blocks): x psi, the stream function (blocks across the main current, bent by the
// meander), y blocks along the main current carried back by the drift; detail drawn at (psi, along) rides the current along psi's level
// lines and bends with them, never torn or faded and drawn again (2026-12-02's flow map is gone with the streaks). slope: psi's world slope
vec2 netherCurrent(vec2 x, float t, out vec2 slope) {
    vec3 meander = netherNoiseSlope(vec3(x/NETHER_MEANDER_SIZE, t*NETHER_MEANDER_SPEED));
    vec2 across = vec2(NETHER_FLOW_X, NETHER_FLOW_Z);
    slope = across + (NETHER_MEANDER_BLOCKS/NETHER_MEANDER_SIZE)*meander.yz;
    return vec2(dot(x, across) + NETHER_MEANDER_BLOCKS*meander.x, dot(x, vec2(-NETHER_FLOW_Z, NETHER_FLOW_X)) - NETHER_DRIFT_SPEED*t);
}

//The dunes at the current's coordinates c (slope psi's world slope): x their height (about -0.5..0.5; an octave too fine to show is
// left out), yz its world slope
vec3 netherDunes(vec2 c, vec2 slope, float footprint, float t) {
    vec2 scale = vec2(NETHER_DUNE_ACROSS, NETHER_DUNE_ALONG);
    vec3 big = netherNoiseSlope(vec3(c*scale, t*NETHER_DUNE_EVOLVE));
    vec3 small = netherNoiseSlope(vec3(c*scale*NETHER_DUNE_OCTAVE + vec2(31.0, 17.0), t*NETHER_DUNE_EVOLVE*NETHER_DUNE_OCTAVE + 9.0));
    //The finer way's period (blocks): across the current where psi is steep, along it elsewhere
    float period = 1.0/max(NETHER_DUNE_ACROSS*length(slope), NETHER_DUNE_ALONG);
    float keepBig = netherDetail(period, footprint);
    float keepSmall = NETHER_DUNE_SMALL*netherDetail(period/NETHER_DUNE_OCTAVE, footprint);
    vec2 rate = (big.yz*keepBig + small.yz*(keepSmall*NETHER_DUNE_OCTAVE))*scale;
    return vec3((big.x - 0.5)*keepBig + (small.x - 0.5)*keepSmall, rate.x*slope + rate.y*vec2(-NETHER_FLOW_Z, NETHER_FLOW_X));
}

//The sandy grain's shade at the current's coordinates c: soft specks, half paler and half deeper (so its mean is the body's), a few to a
// block, riding the current; none where they would be under a couple of pixels
float netherGrain(vec2 c, vec2 slope, float footprint) {
    float steep = max(length(slope), NETHER_GRAIN_SLOPE_LEAST);
    vec2 g = c*NETHER_GRAIN_SCALE;
    ivec2 cell = ivec2(floor(g));
    float kind = galaxyHash(ivec3(cell, NETHER_GRAIN_SEED));
    if (kind >= NETHER_GRAIN_SHARE) {
        return 0.0;
    }
    vec2 jitter = vec2(galaxyHash(ivec3(cell, NETHER_GRAIN_SEED + 1)), galaxyHash(ivec3(cell, NETHER_GRAIN_SEED + 2))) - 0.5;
    //A speck stays inside its cell, so a pixel looks at its own cell alone
    vec2 centre = vec2(cell) + 0.5 + jitter*max(1.0 - 2.0*NETHER_GRAIN_RADIUS*NETHER_GRAIN_SCALE*max(steep, 1.0), 0.0);
    vec2 off = (g - centre)/NETHER_GRAIN_SCALE;
    float speck = 1.0 - smoothstep(NETHER_GRAIN_CORE, 1.0, length(vec2(off.x/steep, off.y))/NETHER_GRAIN_RADIUS);
    return (kind < 0.5*NETHER_GRAIN_SHARE ? NETHER_GRAIN_SHADE : -NETHER_GRAIN_SHADE)*speck
            *netherDetail(4.0*NETHER_GRAIN_RADIUS, footprint);
}

//The ripple marks' glint at the current's coordinates c (slope psi's world slope, rise the dunes', eye the unit way to the eye): small
// parallel crests across the current (ANGLE off square to it), bent into arcs by the noise that gathers them in patches, whose facets
// catch a low light ahead of the eye (GLINT_ELEVATION over the way it looks), so short glints gather where the view grazes the lake (none
// where it looks down steeply: STEEP_*) and twinkle as the eye moves; the shade they add beyond the dunes' own sheen, faded to its mean
// where the ripples are under a few pixels
float netherGlint(vec2 c, vec2 slope, vec2 rise, vec3 eye, float footprint, float t) {
    float field = galaxyNoise(vec3(c*vec2(NETHER_RIPPLE_PATCH_ACROSS, NETHER_RIPPLE_PATCH_ALONG), t*NETHER_RIPPLE_EVOLVE + 41.0));
    float sets = smoothstep(NETHER_RIPPLE_FROM, NETHER_RIPPLE_TO, field)
            *(1.0 - smoothstep(NETHER_GLINT_STEEP_FROM, NETHER_GLINT_STEEP_TO, eye.y));
    if (sets <= 0.0) {
        return 0.0;
    }
    float cs = cos(NETHER_RIPPLE_ANGLE);
    float sn = sin(NETHER_RIPPLE_ANGLE);
    //The phase wrapped to a cycle before the cosine (psi and along grow with the distance from the origin)
    float a = 6.2831853*fract(NETHER_RIPPLE_FREQ*(c.y*cs + c.x*sn) + NETHER_RIPPLE_WARP*field);
    vec2 ripple = NETHER_RIPPLE_SLOPE*cos(a)*(cs*vec2(-NETHER_FLOW_Z, NETHER_FLOW_X) + sn*slope);
    vec3 ahead = normalize(vec3(-eye.x, 0.0, -eye.z)*cos(NETHER_GLINT_ELEVATION) + vec3(0.0, sin(NETHER_GLINT_ELEVATION), 0.0));
    vec3 mid = (eye + ahead)/max(length(eye + ahead), 1e-6);
    vec3 even = normalize(vec3(-NETHER_DUNE_RELIEF*rise.x, 1.0, -NETHER_DUNE_RELIEF*rise.y));
    vec3 rippled = normalize(vec3(-NETHER_DUNE_RELIEF*rise.x - ripple.x, 1.0, -NETHER_DUNE_RELIEF*rise.y - ripple.y));
    float glint = max(pow(max(dot(rippled, mid), 0.0), NETHER_GLINT_SHINE) - pow(max(dot(even, mid), 0.0), NETHER_GLINT_SHINE), 0.0);
    return NETHER_GLINT_SHADE*sets*mix(NETHER_GLINT_MEAN, glint, netherDetail(1.0/NETHER_RIPPLE_FREQ, footprint));
}

//The block whose face a ray from the eye met at met (world, absolute blocks; ahead the ray's world xz), a tolerance into it. A side face:
// across it, along its axis only (2026-12-04: nudged along the ray, a ray grazing a pillar's corner came out in the lava beside it and
// made that lava a shore). A top face: along the ray (at its edge the ray came down over the lava onto the far block's top; unmoved, a
// bank's edge read a hair past itself made the lava beside it a shore). least is how far met is from that face's plane (a face only
// within the tolerance)
ivec2 netherFaceBlock(vec3 met, vec2 ahead, float tolerance, out float least) {
    vec3 face = abs(met - round(met));
    least = min(min(face.x, face.z), face.y);
    vec2 into = face.x == least ? vec2(sign(ahead.x), 0.0) : face.z == least ? vec2(0.0, sign(ahead.y))
            : ahead/max(length(ahead), 1e-4);
    return ivec2(floor(met.xz + into*tolerance));
}

//The terrain the screen shows along the ray to point (camera relative, blocks), camera relative in hit; false where that tells nothing:
// lava, something drawn over the terrain (terrainDepth differs), nothing, an LOD, a point off the screen or behind the eye
bool netherTerrainAt(ivec2 size, vec3 point, out vec3 hit) {
    hit = vec3(0.0);
    vec4 c = inverse(invVanillaProj)*vec4(transpose(mat3(invView))*point, 1.0);
    if (c.w <= 1e-4) {
        return false;
    }
    vec2 halfSize = 0.5*vec2(size);
    ivec2 q = ivec2(round(vec2((c.x/c.w + 1.0)*halfSize.x - 0.5, (1.0 - c.y/c.w)*halfSize.y - 0.5)));
    if (any(lessThan(q, ivec2(0))) || any(greaterThanEqual(q, size))) {
        return false;
    }
    float depth = texelFetch(mainDepth, q, 0).r;
    if (alphaCode(texelFetch(mainColour, q, 0).a) == EMISSIVE_FLUID_ALPHA_CODE || depth == FAR || clampedToLod(depth)
            || depth != texelFetch(terrainDepth, q, 0).r) {
        return false;
    }
    hit = mat3(invView)*viewPosition(invVanillaProj, pixelUvGl(q, size), depth);
    return true;
}

//Whether the screen shows ground where the lava would be at x (world, absolute blocks; at the lava's height), seen from the lava pixel p
// at pos, as netherShore tells its tested block a shore: what is at the point, or behind it and below, is no lava, nor is the point's own
// block when one of its faces stands in front of the point (a pillar's foot). A ray grazing the shore meets the bank tops' plane, a hand's
// breadth over the lava, before the point, over the block in front (2026-12-04, the review): then the point's own top on that plane
// tells it
bool netherDryAt(ivec2 p, ivec2 size, vec3 pos, vec3 x) {
    vec3 point = mat3(invView)*viewPosition(invVanillaProj, pixelUvGl(p, size), texelFetch(mainDepth, p, 0).r) + (x - pos);
    float tolerance = NETHER_SHORE_TOLERANCE + NETHER_SHORE_TOLERANCE_SHARE*length(point);
    vec3 hit;
    if (netherTerrainAt(size, point, hit)) {
        float off = length(hit) - length(point);
        if (off >= -tolerance) {
            if (off <= tolerance || hit.y - point.y < -tolerance) {
                return true;
            }
        } else if (hit.y - point.y < NETHER_SHORE_RISE) {
            float least;
            if (netherFaceBlock(x + (hit - point), hit.xz, tolerance, least) == ivec2(floor(x.xz)) && least < tolerance) {
                return true;
            }
        }
    }
    vec3 top = point + vec3(0.0, floor(x.y) + 1.0 - x.y, 0.0);
    return netherTerrainAt(size, top, hit) && abs(hit.y - top.y) < tolerance && ivec2(floor(x.xz + (hit - top).xz)) == ivec2(floor(x.xz));
}

//The shade the bubble of pos's cell adds there (p the lava pixel, pos its world position, absolute blocks; eye the unit way to the eye,
// lamp the dunes' light). The cell, the hashes and the timing are the Java side's (NETHER_BUBBLE_*): it spawns the pop's flame and sparks
// at the centre at local time GROW, where the centre's column is lava. The dome is a smooth mound, (1 - (r/spread)^2)^2 high: a yellower
// top, soft edges, no outline; shaded from its slopes and seen raised toward the eye (a few steps of the ray climbing over it, at most
// SHIFT blocks, so it stays in its cell). The ring spreads from RING_FROM of the radius to RING_REACH times it and fades. A site whose
// centre the screen shows on ground has neither (2026-12-04, the review: on a bank by the shore it swelled and popped with no flame)
float netherBubble(ivec2 p, ivec2 size, vec3 pos, vec3 eye, vec3 lamp, float footprint, float t) {
    ivec2 cell = ivec2(floor(pos.xz/NETHER_BUBBLE_CELL));
    int level = int(floor(pos.y));
    if (galaxyHash(ivec3(cell.x, level, cell.y)) >= NETHER_BUBBLE_SHARE) {
        return 0.0;
    }
    float period = mix(NETHER_BUBBLE_PERIOD_MIN, NETHER_BUBBLE_PERIOD_MAX, galaxyHash(ivec3(cell.x, level + 7919, cell.y)));
    float s = mod(t + galaxyHash(ivec3(cell.x, level + 7919*2, cell.y))*period, period);
    if (s >= NETHER_BUBBLE_GROW + max(NETHER_BUBBLE_SINK, NETHER_BUBBLE_RING)) {
        return 0.0;
    }
    vec2 centre = (vec2(cell) + 0.5 + (vec2(galaxyHash(ivec3(cell.x, 7919*3, cell.y)),
            galaxyHash(ivec3(cell.x, 7919*4, cell.y))) - 0.5)*NETHER_BUBBLE_JITTER)*NETHER_BUBBLE_CELL;
    float radius = mix(NETHER_BUBBLE_RADIUS_MIN, NETHER_BUBBLE_RADIUS_MAX, galaxyHash(ivec3(cell.x, 7919*5, cell.y)));
    vec2 at = pos.xz - centre;
    float wide = max(NETHER_BUBBLE_RING_WIDTH, NETHER_BUBBLE_RING_MIN_PIXELS*footprint);
    float reach = radius*NETHER_BUBBLE_RING_REACH + NETHER_BUBBLE_SHIFT + wide;
    if (dot(at, at) >= reach*reach || netherDryAt(p, size, pos, vec3(centre.x, pos.y, centre.y))) {
        return 0.0;
    }
    float shade = 0.0;
    //The dome: it swells (its spread quick, its height steady) until the pop, then falls back over SINK
    float grow = clamp(s/NETHER_BUBBLE_GROW, 0.0, 1.0);
    float fall = clamp((s - NETHER_BUBBLE_GROW)/NETHER_BUBBLE_SINK, 0.0, 1.0);
    float full = grow*(1.0 - fall)*(1.0 - fall);
    if (full > 0.0) {
        float spread = max(radius*(1.0 - (1.0 - grow)*(1.0 - grow)), 1e-3);
        float height = NETHER_BUBBLE_RISE*radius*full;
        float across = max(length(eye.xz), 1e-4);
        vec2 toEye = eye.xz/across;
        float steep = max(eye.y, 0.05)/across;
        float shift = min(height/steep, NETHER_BUBBLE_SHIFT);
        for (int k = 0; k < 3; k++) {
            vec2 q = at + toEye*shift;
            float w = max(1.0 - dot(q, q)/(spread*spread), 0.0);
            shift = min(height*w*w/steep, NETHER_BUBBLE_SHIFT);
        }
        vec2 q = at + toEye*shift;
        float w = max(1.0 - dot(q, q)/(spread*spread), 0.0);
        vec2 rise = (-4.0*height*w/(spread*spread))*q;
        vec3 n = normalize(vec3(-rise.x, 1.0, -rise.y));
        shade += (NETHER_BUBBLE_TOP*w*w*full + NETHER_BUBBLE_LAMP*dot(n.xz, lamp.xz))*smoothstep(0.0, 0.15, w);
    }
    //The ring, after the pop
    float spreadRing = (s - NETHER_BUBBLE_GROW)/NETHER_BUBBLE_RING;
    if (spreadRing >= 0.0 && spreadRing < 1.0) {
        float r = radius*mix(NETHER_BUBBLE_RING_FROM, NETHER_BUBBLE_RING_REACH, 1.0 - (1.0 - spreadRing)*(1.0 - spreadRing));
        shade += NETHER_BUBBLE_RING_SHADE*(1.0 - spreadRing)*(1.0 - spreadRing)*(NETHER_BUBBLE_RING_WIDTH/wide)
                *(1.0 - smoothstep(0.0, wide, abs(length(at) - r)));
    }
    return shade;
}

//The lowest bit left in netherShore's window of shore blocks, cleared there; -1 when none is left (the nearest-block loop visits only
// the shore blocks)
int netherShoreNext(inout uint shore) {
    if (shore == 0u) {
        return -1;
    }
    int bit = findLSB(shore);
    shore &= shore - 1u;
    return bit;
}

//Block bit's place round the pixel's own: bit (i + REACH)(2 REACH + 1) + j + REACH is block (i, j)
vec2 netherShoreBlock(int bit) {
    return vec2(float(bit/(2*NETHER_SHORE_REACH + 1) - NETHER_SHORE_REACH), float(bit%(2*NETHER_SHORE_REACH + 1) - NETHER_SHORE_REACH));
}

//How the lava pixel p (pos: its world position, absolute blocks) lies to its shore, read block by block (see SHORE_REACH): x the blocks to
// the nearest shore block's square (1e4 where none is within RANGE), y the blocks per pixel across the shore (a swell's least line width
// and softness, and its fade where blocks are too small to read). A block's test point, at the lava surface's height, projected to the
// screen shows:
//  - lava: the block is lava;
//  - a block's face nearer, at the lava's level (under SHORE_RISE over it): the block that face stands in is a shore, the tested one (a
//    bank, a rock, a pillar's foot, seen from any side or from above) or one in front of it within the window (a ray grazing a bank meets
//    it a block early);
//  - anything else nearer (a bridge high over the lava, a face outside the window): unknown, taken for lava;
//  - something drawn over the terrain there (a mob, a particle, the hit outline: terrainDepth differs): unknown;
//  - something at the point itself (a surface level with the lava's) or further off and below it (the lava's edge over a drop): a shore;
//  - nothing, a Distant Horizons LOD, or the point off the screen or behind the eye: unknown.
// The distance is exact: the swells follow the blocks' edges (waved by noise) and round their corners, the same at any view angle
vec2 netherShore(ivec2 p, ivec2 size, vec3 pos) {
    vec3 rel = mat3(invView)*viewPosition(invVanillaProj, pixelUvGl(p, size), texelFetch(mainDepth, p, 0).r);
    mat4 toClip = inverse(invVanillaProj)*mat4(transpose(mat3(invView)));
    vec4 clip = toClip*vec4(rel, 1.0);
    vec2 halfSize = 0.5*vec2(size);
    //The screen's pixels per block on the lava's plane: columns along world x and world z
    vec4 cx = toClip[0];
    vec4 cz = toClip[2];
    float w2 = max(clip.w*clip.w, 1e-12);
    mat2 perBlock = mat2(vec2(halfSize.x*(cx.x*clip.w - clip.x*cx.w), -halfSize.y*(cx.y*clip.w - clip.y*cx.w))/w2,
            vec2(halfSize.x*(cz.x*clip.w - clip.x*cz.w), -halfSize.y*(cz.y*clip.w - clip.y*cz.w))/w2);
    vec2 inset = clamp(NETHER_SHORE_INSET_PIXELS/max(vec2(length(perBlock[0]), length(perBlock[1])), 1e-4), NETHER_SHORE_INSET, 0.5);
    vec2 own = floor(pos.xz);
    uint shore = 0u;
    int bit = 0;
    for (int i = -NETHER_SHORE_REACH; i <= NETHER_SHORE_REACH; i++) {
        for (int j = -NETHER_SHORE_REACH; j <= NETHER_SHORE_REACH; j++, bit++) {
            vec2 corner = own + vec2(float(i), float(j));
            if ((i == 0 && j == 0) || length(clamp(pos.xz, corner, corner + 1.0) - pos.xz) > NETHER_SHORE_RANGE) {
                continue;
            }
            vec2 at = clamp(pos.xz, corner + inset, corner + 1.0 - inset) - pos.xz;
            for (int probe = 0; probe < 2; probe++) {
                vec4 c = clip + at.x*cx + at.y*cz;
                if (c.w <= 1e-4) {
                    break;
                }
                ivec2 q = ivec2(round(vec2((c.x/c.w + 1.0)*halfSize.x - 0.5, (1.0 - c.y/c.w)*halfSize.y - 0.5)));
                if (any(lessThan(q, ivec2(0))) || any(greaterThanEqual(q, size)) || q == p
                        || alphaCode(texelFetch(mainColour, q, 0).a) == EMISSIVE_FLUID_ALPHA_CODE) {
                    break;
                }
                float depth = texelFetch(mainDepth, q, 0).r;
                if (depth != texelFetch(terrainDepth, q, 0).r) {
                    //Drawn over there (a lava pop's spark, a spore drifting by): the block's middle instead, once, past it (2026-12-04:
                    // a channel's bank behind a spark went unseen and its turquoise broke into orange rows)
                    at = corner + 0.5 - pos.xz;
                    continue;
                }
                if (depth == FAR || clampedToLod(depth)) {
                    break;
                }
                vec3 hit = mat3(invView)*viewPosition(invVanillaProj, pixelUvGl(q, size), depth) - rel;
                float probeDist = length(rel + vec3(at.x, 0.0, at.y));
                float off = length(rel + hit) - probeDist;
                float tolerance = NETHER_SHORE_TOLERANCE + NETHER_SHORE_TOLERANCE_SHARE*probeDist;
                if (off < -tolerance) {
                    //Something nearer, at the lava's level (a bridge high over it is no shore), on a block's face: the window's block it
                    // stands in is a shore, the tested one or one before it (a ray grazing a bank meets it a block before the one tested)
                    if (hit.y < NETHER_SHORE_RISE) {
                        float least;
                        ivec2 block = netherFaceBlock(pos + hit, (rel + hit).xz, tolerance, least) - ivec2(own);
                        if (all(lessThanEqual(abs(block), ivec2(NETHER_SHORE_REACH))) && block != ivec2(0) && least < tolerance) {
                            shore |= 1u << uint((block.x + NETHER_SHORE_REACH)*(2*NETHER_SHORE_REACH + 1) + block.y + NETHER_SHORE_REACH);
                        }
                    }
                } else if (off <= tolerance || hit.y < -tolerance) {
                    shore |= 1u << uint(bit);
                }
                break;
            }
        }
    }
    if (shore == 0u) {
        return vec2(1e4);
    }
    //The nearest shore block
    float nearest = 1e4;
    vec2 way = vec2(0.0);
    uint left = shore;
    for (int b = netherShoreNext(left); b >= 0; b = netherShoreNext(left)) {
        vec2 corner = own + netherShoreBlock(b);
        vec2 to = clamp(pos.xz, corner, corner + 1.0) - pos.xz;
        float d = length(to);
        if (d < nearest) {
            nearest = d;
            way = to;
        }
    }
    way /= max(length(way), 1e-5);
    //Blocks per pixel across the shore: |inverse(perBlock)^T way|
    float det = determinant(perBlock);
    mat2 back = mat2(perBlock[1][1], -perBlock[0][1], -perBlock[1][0], perBlock[0][0])/(abs(det) > 1e-9 ? det : 1e-9);
    return vec2(nearest, length(transpose(back)*way));
}

//The shore's look at a lava pixel (shore as netherShore gives it, x its world xz in absolute blocks, footprint the blocks a pixel spans on
// the face at most, t the time in seconds): the surf (SURF_*). A point of the shore takes one swell a period, its phase offset by its
// place: specks FAR blocks out gather into a thin line that runs in to the shore, turning turquoise and widening, lands as a wash
// against it, and the wash drains back to the shore and breaks into specks that fade as the next is born. Every part of a swell is
// nothing as its period starts and as it ends, so the swells loop, and the phase's wrap along the shore, with no jump. x the shade the
// orange round the turquoise gains (its warm glow), y the swell's cover (its line or wash and its specks), z the share of that cover in
// the lighter turquoise. Lava with no shore near, or where this swell does not come, takes none (and costs no more noise). Across the shore a pixel spans perPixel blocks (the line's least width,
// its softness, the glow's falloff); the specks and the waves along the shore fade by the most a pixel spans on the face (spread), so
// they never shimmer where the shore runs away from the eye (2026-12-04, the review: faded by perPixel alone, specks under a pixel tall
// kept full contrast there, and an inner corner, where the way across the shore turns, cut them on its diagonal)
vec3 netherShoreLook(vec2 shore, vec2 x, float footprint, float t) {
    if (shore.x >= 1e4) {
        return vec3(0.0);
    }
    float perPixel = shore.y;
    float spread = max(perPixel, footprint);
    float shown = (1.0 - smoothstep(NETHER_SHORE_FADE_FROM, NETHER_SHORE_FADE_TO, spread))
            *(1.0 - smoothstep(NETHER_RIM_END, NETHER_SHORE_RANGE, shore.x));
    if (shown <= 0.0) {
        return vec3(0.0);
    }
    //Where in its life this point's swell is (u, 0..1) and which swell it is (count)
    float cycle = t/NETHER_SURF_PERIOD
            + NETHER_SURF_PHASE_SPAN*galaxyNoise(vec3(x*NETHER_SURF_PHASE_SCALE, t*NETHER_SURF_PHASE_DRIFT + 71.0));
    float count = floor(cycle);
    float u = cycle - count;
    float size = smoothstep(NETHER_SURF_SIZE_FROM, NETHER_SURF_SIZE_TO,
            galaxyNoise(vec3(x*NETHER_SURF_SIZE_SCALE, count*NETHER_SURF_SIZE_STEP + 113.0)));
    if (size <= 0.0) {
        return vec3(0.0);
    }
    //The front: its edge nearest the shore (inner, blocks out), its width, how much of it shows (life), how much of it is a solid line
    // rather than specks (solid), and how turquoise its line is (ripe; the lighter turquoise at 0)
    float inner;
    float wide;
    float life;
    float solid;
    float ripe = 1.0;
    if (u < NETHER_SURF_ARRIVE) {
        float k = u/NETHER_SURF_ARRIVE;
        float run = k*k*(3.0 - 2.0*k);
        inner = (NETHER_SURF_FAR - 0.5*NETHER_SURF_BORN_WIDTH)*(1.0 - run);
        wide = mix(NETHER_SURF_BORN_WIDTH, NETHER_SURF_WASH, pow(run, NETHER_SURF_WIDEN));
        life = smoothstep(0.0, NETHER_SURF_BORN, k);
        solid = smoothstep(NETHER_SURF_GATHER_FROM, NETHER_SURF_GATHER_TO, k);
        ripe = smoothstep(NETHER_SURF_TINT_FROM, NETHER_SURF_TINT_TO, k);
    } else {
        float m = (u - NETHER_SURF_ARRIVE)/(1.0 - NETHER_SURF_ARRIVE);
        inner = 0.0;
        wide = NETHER_SURF_WASH*(1.0 - m*m*(3.0 - 2.0*m));
        life = 1.0 - smoothstep(NETHER_SURF_FADE, 1.0, m);
        solid = 1.0 - smoothstep(NETHER_SURF_DISSOLVE_FROM, NETHER_SURF_DISSOLVE_TO, m);
    }
    wide *= size;
    //The distance from the shore waved, more the further out, and never below the shore (it grows with the true one: no edge folds)
    float d = max(shore.x + NETHER_RIM_WOBBLE*(1.0 + NETHER_RIM_WOBBLE_FAR*shore.x)
            *(2.0*galaxyNoise(vec3(x*NETHER_RIM_WOBBLE_SCALE, t*NETHER_RIM_WOBBLE_SPEED + 61.0)) - 1.0)
            *netherDetail(1.0/NETHER_RIM_WOBBLE_SCALE, spread), 0.0);
    //The line, drawn at least MIN_PIXELS (and its soft edge) wide and fainter for it; its edge nearest the shore softens toward the shore,
    // so a wash covers the lava right up to it
    float soft = max(NETHER_RIM_SOFT_BLOCKS, NETHER_RIM_SOFT_PIXELS*perPixel);
    float drawn = max(wide, max(NETHER_RIM_MIN_PIXELS*perPixel, soft));
    float line = smoothstep(inner - soft, inner, d)*(1.0 - smoothstep(inner + drawn - soft, inner + drawn, d))*(wide/drawn)*solid;
    //The specks, where the front is not (or no longer) a solid line: one at most in a cell, kept inside it, so a pixel looks at its own
    // cell alone; their mean where they would be under a couple of pixels
    float specks = 0.0;
    if (solid < 1.0) {
        vec2 g = x*NETHER_SPECK_SCALE;
        ivec2 cell = ivec2(floor(g));
        int seed = NETHER_SPECK_SEED + 3*int(count);
        float speck = 0.0;
        if (galaxyHash(ivec3(cell, seed)) < NETHER_SPECK_SHARE) {
            vec2 jitter = vec2(galaxyHash(ivec3(cell, seed + 1)), galaxyHash(ivec3(cell, seed + 2))) - 0.5;
            vec2 centre = vec2(cell) + 0.5 + jitter*(1.0 - 2.0*NETHER_SPECK_RADIUS*NETHER_SPECK_SCALE);
            speck = 1.0 - smoothstep(NETHER_SPECK_CORE, 1.0, length(g - centre)/(NETHER_SPECK_RADIUS*NETHER_SPECK_SCALE));
        }
        float speckIn = inner - NETHER_SPECK_SPREAD;
        float speckOut = inner + wide + NETHER_SPECK_SPREAD;
        specks = mix(NETHER_SPECK_MEAN, speck, netherDetail(1.0/NETHER_SPECK_SCALE, spread))
                *smoothstep(speckIn - soft, speckIn, d)*(1.0 - smoothstep(speckOut - soft, speckOut, d))*size*(1.0 - solid);
    }
    //The warm glow round the turquoise, on the shore's side of a front and beyond it
    float outside = max(max(inner - d, d - inner - wide), 0.0);
    float glow = NETHER_RIM_GLOW*exp(-outside/max(NETHER_RIM_GLOW_BLOCKS, perPixel))*life*solid*ripe*size;
    return vec3(glow*shown, life*(line + specks - line*specks)*shown, (specks + line*(1.0 - ripe))/max(line + specks, 1e-4));
}

//A pool face's colour per unit of the plain glow's luminance (p the pixel, dist its distance, pixel the blocks a pixel spans across the
// view there, footprint on the face, pos its world position in absolute blocks, t the time, view the unit way from the eye, top whether it
// faces up): dunes and grain riding the current; a top adds the ripples' glints, the bubbles and the shore's surf
vec3 netherPoolLook(ivec2 p, ivec2 size, float dist, float pixel, float footprint, vec3 pos, float t, vec3 view, bool top) {
    vec2 slope;
    vec2 c = netherCurrent(pos.xz, t, slope);
    vec3 dunes = netherDunes(c, slope, footprint, t);
    vec3 lamp = normalize(vec3(NETHER_DUNE_LAMP_X, NETHER_DUNE_LAMP_Y, NETHER_DUNE_LAMP_Z));
    vec3 n = normalize(vec3(-NETHER_DUNE_RELIEF*dunes.y, 1.0, -NETHER_DUNE_RELIEF*dunes.z));
    float s = NETHER_DUNE_CREST*dunes.x + NETHER_DUNE_LAMP*dot(n.xz, lamp.xz) + netherGrain(c, slope, footprint);
    if (!top) {
        return netherLavaShade(s);
    }
    vec3 eye = -view;
    s += netherGlint(c, slope, dunes.yz, eye, footprint, t) + netherBubble(p, size, pos, eye, lamp, footprint, t);
    vec3 shore = netherShoreLook(netherShore(p, size, pos), pos.xz, footprint, t);
    vec3 rim = mix(netherLavaStop(NETHER_RIM_R, NETHER_RIM_G, NETHER_RIM_B, NETHER_RIM_LIGHT),
            netherLavaStop(NETHER_RIM_PALE_R, NETHER_RIM_PALE_G, NETHER_RIM_PALE_B, NETHER_RIM_PALE_LIGHT), shore.z);
    return mix(netherLavaShade(s + shore.x), rim, shore.y);
}

//A lava pixel's look, in place of the composite's glow of its texel (2026-12-02: vanilla's texture hidden on every face): plain the glow
// of a texture-free mean lava texel here, dist its distance (blocks), pixelAngle a pixel's angle, pos its world position (absolute
// blocks), t the time (seconds), normal its face's world normal. A pool's top and bottom flow (only the top takes the shore and the
// bubbles: from under a lava ceiling, over glass say, every face below was a shore), a fall's faces stream down
vec3 netherLavaLook(ivec2 p, ivec2 size, vec3 plain, float dist, float pixelAngle, vec3 pos, float t, vec3 normal) {
    float pixel = dist*pixelAngle;
    vec3 view = normalize(mat3(invView)*viewRay(invVanillaProj, pixelUvGl(p, size)));
    float footprint = pixel/max(abs(dot(view, normal)), NETHER_LAVA_GRAZE);
    float pool = smoothstep(NETHER_LAVA_POOL_FROM, NETHER_LAVA_POOL_TO, abs(normal.y));
    vec3 colour = vec3(0.0);
    if (pool > 0.0) {
        colour = pool*netherPoolLook(p, size, dist, pixel, footprint, pos, t, view, normal.y > 0.0);
    }
    if (pool < 1.0) {
        colour += (1.0 - pool)*netherLavaShade((netherFallHeat(pos, normal, footprint, t) - NETHER_LAVA_HEAT)*NETHER_FALL_SHADE);
    }
    return colour*luminance(plain);
}
