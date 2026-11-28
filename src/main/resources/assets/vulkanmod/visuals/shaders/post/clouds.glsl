//Visuals P7h far clouds (design 2026-10-12 P7h 3.1, 3.2). CloudMath.java mirrors this for the tests: change both together.
// The including shader declares sampler2D cloudMap (clouds.png, 1 on cloud cells), vec4 cloudShape (the layer's bottom relative
// to the camera, its thickness, the LOD distance, 1 = on) and vec4 cloudOffset (the camera's x, z on the cloud map in blocks,
// vanilla's drift included); 2026-11-22 also vec4 cloudLevel (CloudUniforms.level: the levels' lowest and highest offset in blocks, the
// level lattice's cell in blocks, 1 = on). Positions are relative to the camera, y up. 2026-11-28: and sampler2D paintedAtlas (PaintedClouds, the anime
// style's painted pieces; mipmapped, clamped)
const float CLOUD_MAP = 256.0;
const float CLOUD_CELL = 12.0;
//Design 3.1: the cells blend over CLOUD_ROUND cells either side of their boundary; the top and bottom thin over CLOUD_EDGE blocks;
// the 0.5 threshold is softened by CLOUD_SOFT
const float CLOUD_ROUND = 0.25;
const float CLOUD_EDGE = 1.0;
const float CLOUD_SOFT = 0.1;
//Design 3.2: samples every CLOUD_STEP blocks, CLOUD_MIN_SAMPLES to CLOUD_MAX_SAMPLES; CLOUD_DENSITY per block
const float CLOUD_STEP = 6.0;
const int CLOUD_MIN_SAMPLES = 12;
const int CLOUD_MAX_SAMPLES = 48;
const float CLOUD_DENSITY = 0.6;
//Design 3.2: the light read CLOUD_LIGHT_NEAR and CLOUD_LIGHT_FAR blocks toward the sun (moon), never darker than CLOUD_SHADE_MIN
const float CLOUD_LIGHT_NEAR = 1.5;
const float CLOUD_LIGHT_FAR = 4.0;
const float CLOUD_SHADE_K = 1.2;
const float CLOUD_SHADE_MIN = 0.65;
//Final review: below CLOUD_SHADE_LEVEL of light height the shading fades out (the sun and moon swap at the horizon)
const float CLOUD_SHADE_LEVEL = 0.1;
//Gate G7h: the cloud colour is dimmed to vanilla's side-face brightness before the highlights are expanded (the including
// shaders apply it; white at 1.0 expands 5x and blooms)
const float CLOUD_ALBEDO = 0.8;
//Design 3.2: faded out from CLOUD_FADE_START of the LOD distance; steep rays count as at least CLOUD_MIN_HORIZONTAL level for the LOD cut
const float CLOUD_FADE_START = 0.75;
const float CLOUD_MIN_HORIZONTAL = 0.01;

float cloudTexel(vec2 cell) {
    return texelFetch(cloudMap, ivec2(mod(cell, CLOUD_MAP)), 0).r;
}

//Design 3.1: the horizontal cover 0..1 at camera-relative xz: the four nearest cells blended by smoothstep around their boundaries
float cloudCover(vec2 xz) {
    vec2 u = (cloudOffset.xy + xz)/CLOUD_CELL - 0.5;
    vec2 i = floor(u);
    vec2 w = smoothstep(0.5 - CLOUD_ROUND, 0.5 + CLOUD_ROUND, u - i);
    return mix(mix(cloudTexel(i), cloudTexel(i + vec2(1.0, 0.0)), w.x), mix(cloudTexel(i + vec2(0.0, 1.0)), cloudTexel(i + vec2(1.0)), w.x), w.y);
}

//Design 3.1: the density at camera-relative p: the cover times the layer's rounded height profile, thresholded softly at 0.5
float cloudDensity(vec3 p) {
    float h = p.y - cloudShape.x;
    if (h < 0.0 || h > cloudShape.y) {
        return 0.0;
    }
    float v = smoothstep(0.0, CLOUD_EDGE, min(h, cloudShape.y - h));
    return smoothstep(0.5 - CLOUD_SOFT, 0.5 + CLOUD_SOFT, cloudCover(p.xz)*v);
}

//Design 3.2: the ray's span between heights bottom and top (relative to the camera), cut to [0, maxDist] and to the LOD distance
// horizontally; y <= x: none
vec2 cloudIntervalBetween(vec3 origin, vec3 dir, float maxDist, float bottom, float top) {
    float t0 = 0.0;
    float t1 = maxDist;
    if (abs(dir.y) < 0.000001) {
        if (origin.y < bottom || origin.y > top) {
            return vec2(0.0);
        }
    } else {
        float ta = (bottom - origin.y)/dir.y;
        float tb = (top - origin.y)/dir.y;
        t0 = max(min(ta, tb), 0.0);
        t1 = min(max(ta, tb), maxDist);
    }
    t1 = min(t1, cloudShape.z/max(length(dir.xz), CLOUD_MIN_HORIZONTAL));
    return vec2(t0, t1);
}

//The ray's span inside the layer (cloudIntervalBetween its bottom and top)
vec2 cloudInterval(vec3 origin, vec3 dir, float maxDist) {
    return cloudIntervalBetween(origin, dir, maxDist, cloudShape.x, cloudShape.x + cloudShape.y);
}

//Design 3.2: front to back through the layer, each sample shaded toward lightDir and faded by its horizontal distance;
// x: the light-weighted coverage (times the cloud colour: the premultiplied colour), y: the coverage, z: the coverage-weighted distance
vec3 cloudMarch(vec3 origin, vec3 dir, float maxDist, vec3 lightDir) {
    vec2 span = cloudInterval(origin, dir, maxDist);
    if (cloudShape.w < 0.5 || span.y <= span.x) {
        return vec3(0.0);
    }
    float len = span.y - span.x;
    int n = int(clamp(ceil(len/CLOUD_STEP), float(CLOUD_MIN_SAMPLES), float(CLOUD_MAX_SAMPLES)));
    float dt = len/float(n);
    float shadeMin = mix(1.0, CLOUD_SHADE_MIN, smoothstep(0.0, CLOUD_SHADE_LEVEL, abs(lightDir.y)));
    float light = 0.0;
    float trans = 1.0;
    float dsum = 0.0;
    float wsum = 0.0;
    for (int i = 0; i < CLOUD_MAX_SAMPLES; i++) {
        if (i >= n || trans < 0.01) {
            break;
        }
        float t = span.x + (float(i) + 0.5)*dt;
        vec3 p = origin + dir*t;
        float d = cloudDensity(p);
        if (d <= 0.0) {
            continue;
        }
        float fade = 1.0 - smoothstep(CLOUD_FADE_START, 1.0, length(p.xz)/cloudShape.z);
        float a = (1.0 - exp(-d*CLOUD_DENSITY*dt))*fade;
        float shade = exp(-(cloudDensity(p + lightDir*CLOUD_LIGHT_NEAR) + cloudDensity(p + lightDir*CLOUD_LIGHT_FAR))*CLOUD_SHADE_K);
        float w = a*trans;
        light += w*mix(shadeMin, 1.0, shade);
        dsum += w*t;
        wsum += w;
        trans *= 1.0 - a;
    }
    return vec3(light, 1.0 - trans, wsum > 0.0 ? dsum/wsum : 0.0);
}

//Session 3 (2026-11-09): the realistic style (CloudMath's realistic part mirrors this). cloudOffset.z: its whole part the style's
// quality (0: vanilla's cell shape above, 1..3 low, medium, high), its fraction the frame's jitter phase (0 without TAA); cloudOffset.w
// the share of the sky the cumulus may cover (CloudUniforms: REAL_COVER x the coverage setting, more in rain). In this style
// cloudShape.x is the cumulus base relative to the camera (CloudMath.REAL_LIFT above vanilla's layer) and y its thickness.
// cloudMap's g, b, a channels hold CloudMath.noiseMap, each equalised to an even 0..1 and repeating every CLOUD_MAP texels (vanilla's
// 3072-block period, so the offset's wrap never shows): g the weather (where cumulus grow), b the cirrus streaks, a the towers' height.
// After 3b (2026-11-09) the cloud size and count settings live on the CPU side only: the size scales the g and a noises' cells and
// cloudShape.y (CloudMath.realThickness), the count removes whole clumps from g (CloudMath.noiseMap); nothing here reads them.
// The model follows Schneider and Vos 2015 ("The Real-time Volumetric Cloudscapes of Horizon Zero Dawn", SIGGRAPH Advances in Real-Time
// Rendering): a 2D coverage, a height profile with rounded bases and domed tops, 3D noise eroding the edges, Beer's law toward the light
// and their powder term. The light is integrated per segment as in Hillaire 2016 ("Physically Based Sky, Atmosphere and Cloud
// Rendering in Frostbite"), with the multiple-scattering octaves of Wrenninge, Kulla and Lundqvist 2013 ("Oz: The Great and Volumetric").
//The cumulus may cover this share of the sky at coverage 100% (before the noise erodes the edges)
const float REAL_COVER = 0.38;
//A tower's top: REAL_TOP_MIN of the layer where the weather is weakest, the whole layer at its strongest; the a channel lowers it by
// up to REAL_TOWER
const float REAL_TOP_MIN = 0.3;
const float REAL_TOWER = 0.45;
//Session 3b (2026-11-09): the density rises over REAL_BOTTOM of a tower's height from its base and thins from REAL_ROUND of it to the top.
// The wide bottom ramp lets the erosion reach the base: where the weather is weak (a clump's edges) the noise eats more of the ramp, so
// the base rises toward the edges and is lumpy, not cut flat at one height (session 3's 0.08 ramp left 94% of the bases within 3 blocks
// of each other: the user's "sliced" clouds). Each tower's base also sits up to REAL_BASE_LIFT of the layer higher where the a channel
// is low (shorter towers start higher), so neighbouring clumps differ in base as well as in top
const float REAL_BOTTOM = 0.35;
const float REAL_ROUND = 0.35;
const float REAL_BASE_LIFT = 0.25;
//The 3D noise eats up to REAL_ERODE from the edges: octaves of REAL_NOISE_CELL, REAL_NOISE_CELL2 and REAL_NOISE_CELL3 blocks (all divide
// the period), the finer two folded into lumps (1 - |2n - 1|: low inside rounded lumps, 1 along the creases, so the edge bulges into
// cauliflower) and weighted REAL_NOISE_DETAIL and REAL_NOISE_DETAIL2 (3b: the third octave, and lumps instead of session 3's billows,
// which left sharp ridges). Without the noise (the light march, the reflection) REAL_NOISE_MEAN is taken: the three octaves' mean
const float REAL_ERODE = 0.6;
const float REAL_NOISE_CELL = 48.0;
const float REAL_NOISE_CELL2 = 16.0;
const float REAL_NOISE_CELL3 = 6.0;
const float REAL_NOISE_DETAIL = 0.45;
const float REAL_NOISE_DETAIL2 = 0.25;
const float REAL_NOISE_MEAN = 0.6;
//Extinction per block at density 1
const float REAL_DENSITY = 0.45;
//Samples through the layer by quality (low, medium, high), at most one per REAL_STEP blocks of the span; the light march's samples
// reach REAL_LIGHT_STEP x 1, 4, 9, 16 blocks toward the light
const int REAL_SAMPLES_LOW = 16;
const int REAL_SAMPLES_MEDIUM = 32;
const int REAL_SAMPLES_HIGH = 56;
const int REAL_SAMPLES_MIN = 8;
const float REAL_STEP = 4.0;
const int REAL_LIGHT_LOW = 2;
const int REAL_LIGHT_MEDIUM = 3;
const int REAL_LIGHT_HIGH = 4;
const float REAL_LIGHT_STEP = 6.0;
//The phase: a forward lobe (the silver lining toward the sun) mixed with a REAL_BACK share of a backward one (Henyey-Greenstein,
// scaled so an even phase is 1); the multiple-scattering octaves scale the depth, the share and the lobes by REAL_OCTAVE each
const float REAL_FORWARD_G = 0.6;
const float REAL_BACK_G = -0.25;
const float REAL_BACK = 0.3;
const int REAL_OCTAVES = 3;
const float REAL_OCTAVE = 0.5;
//The powder term (Schneider and Vos 2015): thin cloud facing away from the sun is darker, by up to REAL_POWDER, over
// REAL_POWDER_DEPTH optical depth per unit extinction
const float REAL_POWDER = 0.6;
const float REAL_POWDER_DEPTH = 8.0;
//The sky light is REAL_AMBIENT_LOW of the top's at the base (the ground below is darker than the sky above)
const float REAL_AMBIENT_LOW = 0.25;
//Without a light march (the reflection) the depth toward the light is REAL_FLAT_DEPTH times the share of the layer above the sample
// (2026-11-09: matched to the light march's mean light per unit of coverage on reflected rays, 0.5)
const float REAL_FLAT_DEPTH = 2.0;
const int REAL_REFLECT_SAMPLES = 12;
//The cirrus: a sheet REAL_CIRRUS_HEIGHT blocks above the cumulus base, covering REAL_CIRRUS_COVER of the sky at coverage 100%, at most
// REAL_CIRRUS_OPACITY opaque, scattering forward with REAL_CIRRUS_G (ice), and REAL_CIRRUS_AMBIENT of the sky light. 2026-11-23 (the user,
// after Genshin Impact's night sky, looked at only: "the thin streak clouds look more natural drawn as near-invisible circles around the
// player"): the streaks run along circles around the camera (cirrusRings), faint (REAL_CIRRUS_OPACITY 0.45 before)
const float REAL_CIRRUS_HEIGHT = 480.0;
const float REAL_CIRRUS_COVER = 0.3;
const float REAL_CIRRUS_OPACITY = 0.16;
const float REAL_CIRRUS_G = 0.7;
const float REAL_CIRRUS_AMBIENT = 1.2;
//2026-11-16 (the user: "the realistic clouds only show at a certain height in the sky; let them reach the horizon, as in Genshin"): the
// layer was a flat slab cut at the LOD distance (4096 blocks at Distant Horizons' 256 chunks, faded from 3072), so seen from the ground
// it ended some 4 to 6 degrees above the horizon and the haze took the rest. Now it curves down with the horizontal distance as on a
// planet REAL_CURVE blocks in radius (its height drops by d^2 / (2 REAL_CURVE): under a block within 700 blocks, 18 at 3000), so it
// meets the eye's level about sqrt(2 REAL_CURVE height) away (some 11,000 blocks from the sea) and banks along the horizon, where the
// haze thins it into the sky. No LOD cut: a ray's march ends at REAL_REACH blocks, the clouds fading out from CLOUD_FADE_START of it (only
// seen from high above the layer: from below it meets the horizon first)
const float REAL_CURVE = 250000.0;
const float REAL_REACH = 24000.0;
//Toward the horizon the far banks melt into the haze: from REAL_HAZE_NEAR to REAL_HAZE_FAR blocks out the haze sees a cloud up to
// 1 + REAL_HAZE_GAIN times as far as it is (the mean distance the march returns), so the low banks pale into the horizon's haze instead
// of keeping a near cloud's contrast down to the horizon
const float REAL_HAZE_NEAR = 2000.0;
const float REAL_HAZE_FAR = 12000.0;
const float REAL_HAZE_GAIN = 2.0;

//2026-11-16: the distance the haze sees for a cloud at camera-relative p, t along the ray (REAL_HAZE_GAIN)
float realHazeDistance(vec3 p, float t) {
    return t*(1.0 + REAL_HAZE_GAIN*smoothstep(REAL_HAZE_NEAR, REAL_HAZE_FAR, length(p.xz)));
}
//The 3D noise's hash: Teschner et al. 2003 primes combine the cell, then a 32-bit finaliser (Wellons 2018, public domain)
const int REAL_PRIME_X = 73856093;
const int REAL_PRIME_Y = 19349663;
const int REAL_PRIME_Z = 83492791;

//The 32-bit hash of lattice cell c (x, z) on layer y, wrapped into n cells (realCorner's, unscaled)
uint animeHash(ivec2 c, int y, int n) {
    ivec2 w = c - n*ivec2(floor(vec2(c)/float(n)));
    uint h = (uint(w.x)*uint(REAL_PRIME_X)) ^ (uint(y)*uint(REAL_PRIME_Y)) ^ (uint(w.y)*uint(REAL_PRIME_Z));
    h ^= h >> 16u;
    h *= 0x7feb352du;
    h ^= h >> 15u;
    h *= 0x846ca68bu;
    h ^= h >> 16u;
    return h;
}

//2026-11-22 (the user: "the clouds keep to one height, and from high up they look flat; spread them lower and at different heights",
// with the range on the Experimental page): the realistic and anime clouds stand at different levels. Each cell of a lattice of
// cloudLevel.z blocks (CLOUD_LEVEL_CELL at cloud size 100%, times the size; whole cells to the map's period, so the offset's wrap never
// shows) holds a level from its hash, evenly from cloudLevel.x (blocks below the layer's usual base, negative) to cloudLevel.y (above);
// a cell's clouds stand on its level and the levels blend over CLOUD_LEVEL_EDGE of a cell either side of the cells' edges, so a clump
// mostly lies on one flat base and the next clump may sit a hundred blocks higher or lower. The field moves with the clouds (the map's
// position). cloudLevel.w 0 (off, or a zero range): every level 0, the layer as before
const float CLOUD_LEVEL_CELL = 384.0;
const float CLOUD_LEVEL_EDGE = 0.2;
const int CLOUD_LEVEL_SEED = 7;

//A level lattice point's share of the range, 0..1 (its hash's low 16 bits)
float cloudLevelValue(ivec2 k, int n) {
    return float(animeHash(k, CLOUD_LEVEL_SEED, n) & 0xFFFFu)/65535.0;
}

//The last lattice square's corner values (x the corner k, y k + (1, 0), z k + (0, 1), w k + (1, 1)): a march's samples and puffs stay
// in one square for hundreds of blocks, so its four hashes are taken once there, not at every sample (they cost the composite up to
// 0.8 ms at 2560 x 1440)
ivec2 cloudLevelKey = ivec2(0x7FFFFFFF);
vec4 cloudLevelCorners = vec4(0.0);

//The level lattice square around m (blocks on the cloud map): its four corners' levels l (blocks above the layer's usual base; x the
// corner k, y k + (1, 0), z k + (0, 1), w k + (1, 1)) and their blend weights w (summing to 1); levels off: l 0, w (1, 0, 0, 0)
void cloudLevelSquare(vec2 m, out vec4 l, out vec4 w) {
    if (!(cloudLevel.w > 0.5)) {
        l = vec4(0.0);
        w = vec4(1.0, 0.0, 0.0, 0.0);
        return;
    }
    vec2 u = m/cloudLevel.z - 0.5;
    vec2 i = floor(u);
    vec2 f = smoothstep(vec2(0.5 - CLOUD_LEVEL_EDGE), vec2(0.5 + CLOUD_LEVEL_EDGE), u - i);
    ivec2 k = ivec2(i);
    if (k != cloudLevelKey) {
        int n = int(floor(CLOUD_MAP*CLOUD_CELL/cloudLevel.z + 0.5));
        cloudLevelKey = k;
        cloudLevelCorners = vec4(cloudLevelValue(k, n), cloudLevelValue(k + ivec2(1, 0), n), cloudLevelValue(k + ivec2(0, 1), n),
                cloudLevelValue(k + ivec2(1, 1), n));
    }
    l = mix(vec4(cloudLevel.x), vec4(cloudLevel.y), cloudLevelCorners);
    w = vec4((1.0 - f.x)*(1.0 - f.y), f.x*(1.0 - f.y), (1.0 - f.x)*f.y, f.x*f.y);
}

//The clouds' level at m (blocks on the cloud map): blocks above (below: negative) the layer's usual base
float cloudLevelAt(vec2 m) {
    vec4 l;
    vec4 w;
    cloudLevelSquare(m, l, w);
    return dot(l, w);
}

//2026-11-24 (the user: "some of the realistic clouds are drawn diagonally or vertically"): a realistic cloud on the border of two cells
// took the blended level under each of its points, so across the blend it leaned from one level to the other, up to a near-vertical fin
// where the levels were far apart. Now near a border each corner's clouds keep their own flat level and thin out toward the border (their
// weight scales their cover); only corners within CLOUD_LEVEL_JOIN blocks of each other blend their levels as before (a slope of at most
// a quarter), from CLOUD_LEVEL_SPLIT blocks apart they part. A sample takes the densest corner's clouds (realDensity)
const float CLOUD_LEVEL_JOIN = 8.0;
const float CLOUD_LEVEL_SPLIT = 24.0;


//Session 11: cloudOffset.z's whole part from ANIME_Z on is the anime style (ANIME_Z plus its quality 0..2)
const int ANIME_Z = 4;

//True in the realistic style
bool cloudRealistic() {
    return cloudOffset.z >= 1.0 && cloudOffset.z < float(ANIME_Z);
}

//True in the anime style (session 11)
bool cloudAnime() {
    return cloudOffset.z >= float(ANIME_Z);
}

//2026-11-29 (the user: "fake cloud 토글 옵션을 넣어서 구현해줘. 기존 애니메이션 구름도 없애면 안돼"): from PAINT_Z on the
// anime style is painted on the sky (Fake Clouds on: PAINT_Z plus the storm, paintedClouds), below it marched (ANIME_Z plus the quality)
const int PAINT_Z = 8;

//True in the anime style with Fake Clouds on
bool cloudPainted() {
    return cloudOffset.z >= float(PAINT_Z);
}

//cloudMap bilinearly at m (blocks on the cloud map), wrapped: the noise channels between texel centres
vec4 cloudNoise(vec2 m) {
    vec2 u = m/CLOUD_CELL - 0.5;
    vec2 i = floor(u);
    vec2 f = u - i;
    vec4 a = texelFetch(cloudMap, ivec2(mod(i, CLOUD_MAP)), 0);
    vec4 b = texelFetch(cloudMap, ivec2(mod(i + vec2(1.0, 0.0), CLOUD_MAP)), 0);
    vec4 c = texelFetch(cloudMap, ivec2(mod(i + vec2(0.0, 1.0), CLOUD_MAP)), 0);
    vec4 d = texelFetch(cloudMap, ivec2(mod(i + vec2(1.0), CLOUD_MAP)), 0);
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

//2026-11-23: cloudNoise in one filtered fetch (the cloud map is bound with VkSamplers.linearRepeat: texel centres and the wrap as
// cloudNoise's), for the watercolour's per-sample push
vec4 cloudNoiseLinear(vec2 m) {
    return textureLod(cloudMap, m/(CLOUD_MAP*CLOUD_CELL), 0.0);
}

//2026-11-23: the cirrus streaks along circles around the camera. The b channel's streaks run along the map's x (four times longer than
// wide); here the map's x is the angle around the camera (one map period a full circle, so no seam) and its z the distance out times
// CIRRUS_RING_SCALE, so each streak is an arc of a ring around the player, its width a band of distance. Within CIRRUS_RING_NEAR ..
// CIRRUS_RING_FAR blocks of the camera's column they fade in (overhead the angle's lattice would pinch to a point)
const float CIRRUS_RING_SCALE = 1.0;
const float CIRRUS_RING_NEAR = 250.0;
const float CIRRUS_RING_FAR = 900.0;

//The cirrus' cover 0..1 at camera-relative q on its sheet for coverage share fc (0..0.95)
float cirrusRings(vec3 q, float fc) {
    float r = length(q.xz);
    if (!(fc > 0.0) || !(r > CIRRUS_RING_NEAR)) {
        return 0.0;
    }
    float turn = atan(q.z, q.x)/6.28318531 + 0.5;
    float v = clamp((cloudNoise(vec2(turn*CLOUD_MAP*CLOUD_CELL, r*CIRRUS_RING_SCALE)).b - 1.0 + fc)/fc, 0.0, 1.0);
    return v*v*smoothstep(CIRRUS_RING_NEAR, CIRRUS_RING_FAR, r);
}

//0..1 at lattice corner c, x and z wrapped into n cells
float realCorner(vec3 c, float n) {
    vec3 w = vec3(c.x - n*floor(c.x/n), c.y, c.z - n*floor(c.z/n));
    ivec3 i = ivec3(w);
    uint h = (uint(i.x)*uint(REAL_PRIME_X)) ^ (uint(i.y)*uint(REAL_PRIME_Y)) ^ (uint(i.z)*uint(REAL_PRIME_Z));
    h ^= h >> 16u;
    h *= 0x7feb352du;
    h ^= h >> 15u;
    h *= 0x846ca68bu;
    h ^= h >> 16u;
    return float(h & 0xFFFFFFu)/16777215.0;
}

//3D value noise 0..1 at x (lattice units), repeating every n cells along x and z
float realValueNoise(vec3 x, float n) {
    vec3 i = floor(x);
    vec3 f = x - i;
    vec3 u = f*f*(3.0 - 2.0*f);
    float a = mix(realCorner(i, n), realCorner(i + vec3(1.0, 0.0, 0.0), n), u.x);
    float b = mix(realCorner(i + vec3(0.0, 1.0, 0.0), n), realCorner(i + vec3(1.0, 1.0, 0.0), n), u.x);
    float c = mix(realCorner(i + vec3(0.0, 0.0, 1.0), n), realCorner(i + vec3(1.0, 0.0, 1.0), n), u.x);
    float d = mix(realCorner(i + vec3(0.0, 1.0, 1.0), n), realCorner(i + vec3(1.0), n), u.x);
    return mix(mix(a, b, u.y), mix(c, d, u.y), u.z);
}

//1 - |2n - 1| of the value noise at x (lattice units, repeating every n cells): low inside rounded lumps, 1 along the creases between them
float realLumps(vec3 x, float n) {
    return 1.0 - abs(2.0*realValueNoise(x, n) - 1.0);
}

//The erosion noise 0..1 at q (x, z on the cloud map, y above the base): octaves 0 its mean, 1 the first octave, 2 and 3 with the lumps
float realErosion(vec3 q, int octaves) {
    if (octaves <= 0) {
        return REAL_NOISE_MEAN;
    }
    float e = realValueNoise(q/REAL_NOISE_CELL, CLOUD_MAP*CLOUD_CELL/REAL_NOISE_CELL);
    if (octaves >= 2) {
        e = mix(e, realLumps(q/REAL_NOISE_CELL2, CLOUD_MAP*CLOUD_CELL/REAL_NOISE_CELL2), REAL_NOISE_DETAIL);
    }
    if (octaves >= 3) {
        e = mix(e, realLumps(q/REAL_NOISE_CELL3, CLOUD_MAP*CLOUD_CELL/REAL_NOISE_CELL3), REAL_NOISE_DETAIL2);
    }
    return e;
}

//2026-11-10 (session 7): each octave after the first mixes the erosion toward a noise of 0..1, so it keeps at least (1 - its detail)
// of what it was: where REAL_ERODE times what is left in the worst case already reaches the density d, the density is 0 whatever the
// later octaves add, and they are skipped (the cloud's fringes; the same 0 as the full sum). REAL_KEEP_MARGIN leaves room for rounding
const float REAL_KEEP_MARGIN = 0.999;

//realErosion for a density d: -1 where the octaves evaluated so far prove the density 0, else the erosion
float realErosionFor(vec3 q, int octaves, float d) {
    if (octaves <= 0) {
        return REAL_NOISE_MEAN;
    }
    float e = realValueNoise(q/REAL_NOISE_CELL, CLOUD_MAP*CLOUD_CELL/REAL_NOISE_CELL);
    if (octaves >= 2) {
        float keep = (1.0 - REAL_NOISE_DETAIL)*(octaves >= 3 ? 1.0 - REAL_NOISE_DETAIL2 : 1.0)*REAL_KEEP_MARGIN;
        if (REAL_ERODE*e*keep >= d) {
            return -1.0;
        }
        e = mix(e, realLumps(q/REAL_NOISE_CELL2, CLOUD_MAP*CLOUD_CELL/REAL_NOISE_CELL2), REAL_NOISE_DETAIL);
    }
    if (octaves >= 3) {
        if (REAL_ERODE*e*(1.0 - REAL_NOISE_DETAIL2)*REAL_KEEP_MARGIN >= d) {
            return -1.0;
        }
        e = mix(e, realLumps(q/REAL_NOISE_CELL3, CLOUD_MAP*CLOUD_CELL/REAL_NOISE_CELL3), REAL_NOISE_DETAIL2);
    }
    return e;
}

//2026-11-16: the curved height of camera-relative p: its y plus the layer's drop there (REAL_CURVE)
float realHeight(vec3 p) {
    return p.y + dot(p.xz, p.xz)/(2.0*REAL_CURVE);
}

//2026-11-16: the distances along dir from origin where the curved height is y (both roots of a t^2 + b t + c, ordered; a nearly
// vertical ray's far root is huge), or (1, 0) when it never is
vec2 realLevel(vec3 origin, vec3 dir, float y) {
    float a = max(dot(dir.xz, dir.xz)/(2.0*REAL_CURVE), 1e-12);
    float b = dir.y + dot(origin.xz, dir.xz)/REAL_CURVE;
    float c = realHeight(origin) - y;
    float disc = b*b - 4.0*a*c;
    if (disc < 0.0) {
        return vec2(1.0, 0.0);
    }
    float q = -0.5*(b + (b >= 0.0 ? sqrt(disc) : -sqrt(disc)));
    if (q == 0.0) {
        return vec2(0.0);
    }
    float r1 = q/a;
    float r2 = c/q;
    return vec2(min(r1, r2), max(r1, r2));
}

//2026-11-16: the ray's first span inside the curved layer, cut to [0, min(maxDist, REAL_REACH)]; y <= x: none
vec2 realInterval(vec3 origin, vec3 dir, float maxDist) {
    //2026-11-22: from the lowest level's base to the highest level's top
    float bottom = cloudShape.x + min(cloudLevel.x, 0.0);
    float top = cloudShape.x + cloudShape.y + max(cloudLevel.y, 0.0);
    float h = realHeight(origin);
    vec2 lo = realLevel(origin, dir, bottom);
    vec2 hi = realLevel(origin, dir, top);
    float t0;
    float t1;
    if (h < bottom) {
        //below: in through the base on the way up, out through the top
        t0 = lo.y;
        t1 = hi.y;
    } else if (h <= top) {
        //inside: out through the base if the ray sinks to it first, else through the top
        t0 = 0.0;
        t1 = lo.y >= lo.x && lo.x > 0.0 ? min(lo.x, hi.y) : hi.y;
    } else {
        //above: in through the top on the way down, out through the base, or the top again
        if (!(hi.y >= hi.x) || hi.y < 0.0) {
            return vec2(0.0);
        }
        t0 = hi.x;
        t1 = lo.y >= lo.x && lo.x > t0 ? lo.x : hi.y;
    }
    return vec2(max(t0, 0.0), min(t1, min(maxDist, REAL_REACH)));
}

//The cumulus' shape 0..1 at camera-relative p standing on level lv (blocks) with keep of its cover, before the erosion: the weather over
// its coverage and the tower's height profile (2026-11-16: in the curved layer, realHeight); n the cloud map at p
float realShape(vec3 p, vec4 n, float lv, float keep) {
    float h = (realHeight(p) - cloudShape.x - lv)/cloudShape.y;
    float f = min(cloudOffset.w, 1.0);
    if (!(h > 0.0 && h < 1.0) || !(f > 0.0)) {
        return 0.0;
    }
    float s = keep*(n.g - 1.0 + f)/f;
    if (s <= 0.0) {
        return 0.0;
    }
    float lift = REAL_BASE_LIFT*(1.0 - n.a);
    float hp = (h - lift)/((1.0 - lift)*mix(REAL_TOP_MIN, 1.0, s)*mix(1.0 - REAL_TOWER, 1.0, n.a));
    if (!(hp > 0.0 && hp < 1.0)) {
        return 0.0;
    }
    return s*smoothstep(0.0, REAL_BOTTOM, hp)*(1.0 - smoothstep(REAL_ROUND, 1.0, hp));
}

//Shape d at camera-relative p (map position m) on level lv eroded by the noise: the cumulus density 0..1
float realEroded(vec3 p, vec2 m, float lv, float d, int octaves) {
    if (!(d > 0.0)) {
        return 0.0;
    }
    float er = realErosionFor(vec3(m.x, realHeight(p) - cloudShape.x - lv, m.y), octaves, d);
    if (er < 0.0) {
        return 0.0;
    }
    float e = REAL_ERODE*er;
    return max((d - e)/(1.0 - e), 0.0);
}

//The cumulus density 0..1 at camera-relative p standing on level lv with keep of its cover (realDensity's pick)
float realDensityOn(vec3 p, int octaves, float lv, float keep) {
    float h = (realHeight(p) - cloudShape.x - lv)/cloudShape.y;
    if (!(h > 0.0 && h < 1.0)) {
        return 0.0;
    }
    vec2 m = cloudOffset.xy + p.xz;
    return realEroded(p, m, lv, realShape(p, cloudNoise(m), lv, keep), octaves);
}

//The cumulus density 0..1 at camera-relative p: 2026-11-24, the densest of its level square's corners' clouds (CLOUD_LEVEL_JOIN), whose
// level and cover share come back in lv and keep for the light samples. Off the cells' borders (most of the sky) one corner holds all the
// weight, and its clouds are as before
float realDensity(vec3 p, int octaves, out float lv, out float keep) {
    vec2 m = cloudOffset.xy + p.xz;
    vec4 l;
    vec4 w;
    cloudLevelSquare(m, l, w);
    lv = dot(l, w);
    keep = 1.0;
    //Off the layer at every weighted corner's level (a blend's level lies within SPLIT of its corner's): nothing, without the map's fetch
    float e = CLOUD_LEVEL_SPLIT/cloudShape.y;
    vec4 h = (realHeight(p) - cloudShape.x - l)/cloudShape.y;
    vec4 inside = min(h + e, 1.0 + e - h);
    bvec4 on = greaterThan(min(inside, w), vec4(0.0));
    if (!any(on)) {
        return 0.0;
    }
    vec4 n = cloudNoise(m);
    float best = 0.0;
    for (int i = 0; i < 4; i++) {
        if (!on[i]) {
            continue;
        }
        vec4 j = w*(1.0 - smoothstep(CLOUD_LEVEL_JOIN, CLOUD_LEVEL_SPLIT, abs(l - l[i])));
        float k = j.x + j.y + j.z + j.w;
        float li = dot(j, l)/k;
        float d = realShape(p, n, li, k);
        if (d > best) {
            best = d;
            lv = li;
            keep = k;
        }
    }
    return realEroded(p, m, lv, best, octaves);
}

//Henyey-Greenstein scaled so an even phase is 1
float realHg(float c, float g) {
    float k = 1.0 + g*g - 2.0*g*c;
    return (1.0 - g*g)/(k*sqrt(k));
}

//The realistic clouds along dir from origin up to maxDist: the cumulus (samples through the layer, lights samples toward lightDir or,
// with 0, the flat depth; octaves of erosion noise) from jitter 0..1 along each step, then the cirrus behind them. 2026-11-16: both
// layers curved (realHeight), out to the horizon, faded toward REAL_REACH instead of the LOD distance.
// Returns (sunlit weight, sky-lit weight, coverage, coverage-weighted distance)
vec4 realMarch(vec3 origin, vec3 dir, float maxDist, vec3 lightDir, float jitter, int samples, int lights, int octaves) {
    if (cloudShape.w < 0.5) {
        return vec4(0.0);
    }
    float level = smoothstep(0.0, CLOUD_SHADE_LEVEL, abs(lightDir.y));
    float c = dot(dir, lightDir);
    float phase[REAL_OCTAVES];
    float g = level;
    for (int k = 0; k < REAL_OCTAVES; k++) {
        phase[k] = mix(realHg(c, REAL_FORWARD_G*g), realHg(c, REAL_BACK_G*g), REAL_BACK);
        g *= REAL_OCTAVE;
    }
    float powder = REAL_POWDER*(0.5 - 0.5*c);
    float sun = 0.0;
    float amb = 0.0;
    float trans = 1.0;
    float dsum = 0.0;
    float wsum = 0.0;
    vec2 span = realInterval(origin, dir, maxDist);
    if (span.y > span.x) {
        float len = span.y - span.x;
        int n = int(clamp(ceil(len/REAL_STEP), float(REAL_SAMPLES_MIN), float(max(samples, REAL_SAMPLES_MIN))));
        float dt = len/float(n);
        for (int i = 0; i < REAL_SAMPLES_HIGH; i++) {
            if (i >= n || trans < 0.01) {
                break;
            }
            float t = span.x + (float(i) + jitter)*dt;
            vec3 p = origin + dir*t;
            //2026-11-22: the sample's level, which its light samples (at most REAL_LIGHT_STEP x 16 blocks off) share; 2026-11-24 with
            // its cover's share
            float lv;
            float keep;
            float d = realDensity(p, octaves, lv, keep);
            if (d <= 0.0) {
                continue;
            }
            float fade = 1.0 - smoothstep(CLOUD_FADE_START, 1.0, length(p.xz)/REAL_REACH);
            float sigma = d*REAL_DENSITY;
            float a = (1.0 - exp(-sigma*dt))*fade;
            float h = clamp((realHeight(p) - cloudShape.x - lv)/cloudShape.y, 0.0, 1.0);
            float od = 0.0;
            if (lights > 0) {
                float prev = 0.0;
                for (int j = 1; j <= REAL_LIGHT_HIGH; j++) {
                    if (j > lights) {
                        break;
                    }
                    float reach = REAL_LIGHT_STEP*float(j*j);
                    od += realDensityOn(p + lightDir*(0.5*(reach + prev)), 0, lv, keep)*(reach - prev);
                    prev = reach;
                }
                od *= REAL_DENSITY;
            } else {
                od = REAL_FLAT_DEPTH*(1.0 - h);
            }
            od *= level;
            float s = 0.0;
            float share = 1.0;
            float depth = 1.0;
            for (int k = 0; k < REAL_OCTAVES; k++) {
                s += share*exp(-od*depth)*phase[k];
                share *= REAL_OCTAVE;
                depth *= REAL_OCTAVE;
            }
            s *= 1.0 - powder*exp(-sigma*REAL_POWDER_DEPTH);
            float w = a*trans;
            sun += w*s;
            amb += w*mix(REAL_AMBIENT_LOW, 1.0, h);
            dsum += w*realHazeDistance(p, t);
            wsum += w;
            trans *= 1.0 - a;
        }
    }
    float top = cloudShape.x + REAL_CIRRUS_HEIGHT;
    vec2 ct = realLevel(origin, dir, top);
    if (trans >= 0.01 && realHeight(origin) < top && ct.y >= ct.x && ct.y > 0.0) {
        float t = ct.y;
        vec3 q = origin + dir*t;
        float r = length(q.xz)/REAL_REACH;
        float fc = min(REAL_CIRRUS_COVER*cloudOffset.w/REAL_COVER, 0.95);
        if (t < maxDist && r < 1.0 && fc > 0.0) {
            float a = cirrusRings(q, fc)*REAL_CIRRUS_OPACITY*(1.0 - smoothstep(CLOUD_FADE_START, 1.0, r));
            float w = a*trans;
            sun += w*mix(realHg(c, REAL_CIRRUS_G*level), 1.0, 0.5);
            amb += w*REAL_CIRRUS_AMBIENT;
            dsum += w*realHazeDistance(q, t);
            wsum += w;
            trans *= 1.0 - a;
        }
    }
    return vec4(sun, amb, 1.0 - trans, wsum > 0.0 ? dsum/wsum : 0.0);
}

//Session 11 (2026-11-10), redone in session 18 (2026-11-13): the anime style (CloudMath's anime part mirrors this). After AstraLex's
// clear-sky cumulus, seen only (run in ref-oculus and looked at; refs/anchor/s18-astra), and the user's "rounder and hazier": big soft
// cotton clouds, banks of round domes melting into each other, no small detail, edges blurred evenly, bright tops shading to a
// lavender-grey base that dissolves into the sky, a cream silver lining toward the sun, fading into the horizon's haze.
// The clumps are still the realistic style's weather (the g channel over the coverage cloudOffset.w), so the cloud size, count and
// coverage settings shape them alike, but a clump is built of puffs: rounded domes on a lattice of ANIME_PUFF_CELL blocks (times the
// size scale animeScale, the layer's thickness over ANIME_THICKNESS), each centred up to ANIME_PUFF_JITTER cells off its cell's
// middle, there only where the weather at its centre's texel is cloudy, its radius ANIME_PUFF_MIN..ANIME_PUFF_MAX cells (down to
// ANIME_PUFF_SHRINK of that toward the clump's outline, over ANIME_EDGE of the weather), its profile (1 - (d / R)^2)^ANIME_PUFF_PROFILE
// (0.5 a sphere; more is softer at the rim) ANIME_PUFF_TALL of R up and down from a centre ANIME_PUFF_LOW..ANIME_PUFF_HIGH of R above the
// layer's base (with the weather; lowered by up to ANIME_TOWER where the a channel is low at its centre), so the base cuts it flat. The puffs in a
// column unite smoothly (a polynomial smooth max and min over ANIME_PUFF_BLEND cells: no crease where two meet). JITTER + MAX stays within
// 1, so the 2 x 2 cells on a point's side are all that can reach it (session 11's billowed noise pillows had steep walls and scalloped
// lumps; session 18's first spheres still showed their lumps and seams). The march keeps the 2 x 2 puffs (animeCells: their hashes and
// centre texels) while its samples stay on their side of the lattice, so a sample costs the union's arithmetic, not 4 hashes and fetches.
// The march takes each sample as dense as it is deep inside its column (ANIME_DENSITY per block), reached ANIME_SOFT blocks under the
// top but ANIME_SOFT_BASE above the bottom (the base dissolves), fades the clouds out between ANIME_FADE_NEAR and ANIME_FADE_FAR blocks
// away (and stops there; a fading cloud also thins, its outer ANIME_FADE_SHRINK blocks first, so the far ones shrink away), and lights
// the coverage-weighted point once: wrapped soft light (ANIME_WRAP) from ANIME_SHADOW to 1 between ANIME_SHADE_FROM and ANIME_SHADE_TO,
// darker by up to ANIME_CREASE_SHADE toward every puff's edge and by ANIME_LOW_LIT toward the layer's base (up to ANIME_LOW_REACH of it),
// the sky light from ANIME_AMBIENT_LOW at the base to 1 at the layer's top, and the silver lining: thin cloud (the coverage short of 1)
// toward the light glows with ANIME_SILVER of its forward scattering (Henyey-Greenstein ANIME_SILVER_G). The light is the realistic
// style's (CloudUniforms: the sky's sunlight, kept bright at sunset, and the sky's colour above, both times the cloud colour). The haze
// takes the clouds at ANIME_HAZE of their distance (their white tops and lavender bases stay); the fade, not the haze, takes them out
// before the horizon. The cloud size scales the whole cloud alike (2026-11-16, the user: the size changed how many clumps there were, not
// how big): the weather's clumps, the layer's thickness, so the puffs, and every length in blocks above (the soft top and base, the step,
// the normal's step, the fade's shrink; the density over it, so a cloud is as opaque at every size). 2026-11-22: each puff stands on the
// level at its centre (cloudLevelAt), and a column at height h unites only the puffs whose heights come within a blend of h, so two
// puffs at different levels side by side stay two clouds (one interval per column would have joined them into a wall)
//The layer thickness at cloud size 100% (CloudMath.ANIME_THICKNESS; the size setting scales cloudShape.y from it in proportion)
const float ANIME_THICKNESS = 140.0;
const float ANIME_PUFF_CELL = 104.0;
const float ANIME_PUFF_JITTER = 0.12;
const float ANIME_PUFF_MIN = 0.6;
const float ANIME_PUFF_MAX = 0.88;
const float ANIME_PUFF_SHRINK = 0.6;
const float ANIME_PUFF_LOW = 0.15;
const float ANIME_PUFF_HIGH = 0.55;
const float ANIME_PUFF_TALL = 1.0;
const float ANIME_PUFF_PROFILE = 0.8;
const float ANIME_PUFF_BLEND = 0.35;
const float ANIME_EDGE = 0.5;
const float ANIME_TOWER = 0.35;
//Samples every ANIME_STEP blocks of the span, ANIME_SAMPLES_MIN (a count below it: that count) up to the count asked; the top's normal
// from its heights ANIME_NORMAL_STEP blocks either side. 2026-11-28 (the user's lake at night: the reflected sky map's clouds took 0.34 ms):
// the water's reflection marches ANIME_REFLECT_SAMPLES, blurred and rippled anyway (0.1 ms less, no change past the frame's own noise)
const float ANIME_STEP = 6.0;
const int ANIME_SAMPLES_LOW = 16;
const int ANIME_SAMPLES_MEDIUM = 28;
const int ANIME_SAMPLES_HIGH = 44;
const int ANIME_SAMPLES_MIN = 10;
const int ANIME_REFLECT_SAMPLES = 6;
const float ANIME_NORMAL_STEP = 12.0;
const float ANIME_SOFT = 16.0;
const float ANIME_SOFT_BASE = 60.0;
const float ANIME_DENSITY = 0.12;
const float ANIME_FADE_NEAR = 500.0;
const float ANIME_FADE_FAR = 1800.0;
const float ANIME_FADE_SHRINK = 24.0;
const float ANIME_HAZE = 0.5;
const float ANIME_WRAP = 0.8;
const float ANIME_SHADE_FROM = 0.0;
const float ANIME_SHADE_TO = 1.0;
const float ANIME_SHADOW = 0.4;
//While the light is at the horizon (the sun and moon swap) the light gives way to ANIME_FLAT
const float ANIME_FLAT = 0.6;
const float ANIME_CREASE_SHADE = 0.25;
const float ANIME_LOW_LIT = 0.65;
const float ANIME_LOW_REACH = 0.6;
const float ANIME_AMBIENT_LOW = 0.6;
const float ANIME_SILVER = 0.15;
const float ANIME_SILVER_G = 0.5;
//2026-11-23 (the user: "the anime clouds should feel like watercolour, not cumulus", after Genshin Impact's night clouds, looked at only:
// flat painted patches with ragged, brush-like edges and small flecks, blotchy two-tone shading, light rims): every sample's map position
// is pushed sideways by the cloud map's noise (ANIME_WARP cells over its tower and cirrus channels at ANIME_WARP_SCALE times their
// frequency, ANIME_WARP_FINE at ANIME_WARP_FINE_SCALE), so the round puffs' outlines turn ragged and break into flecks; the light is
// painted: ANIME_PAINT of it a two-tone wash (ANIME_TONE_DARK to 1 around ANIME_TONE_EDGE, over ANIME_TONE_SOFT) whose border the pigment
// moves by up to ANIME_BLOTCH (the tower channel at ANIME_BLOTCH_SCALE times its frequency), so light and shade meet in irregular patches;
// the edges are crisper (ANIME_SOFT 30 before). The scales are whole numbers so the map's wrap never shows
const float ANIME_WARP = 0.35;
const float ANIME_WARP_SCALE = 2.0;
const float ANIME_WARP_FINE = 0.3;
const float ANIME_WARP_FINE_SCALE = 9.0;
const float ANIME_PAINT = 0.9;
const float ANIME_TONE_DARK = 0.62;
const float ANIME_TONE_EDGE = 0.55;
const float ANIME_TONE_SOFT = 0.05;
const float ANIME_BLOTCH = 0.5;
const float ANIME_BLOTCH_SCALE = 5.0;
//The anime style's cirrus: the rings (cirrusRings) on a flat sheet ANIME_CIRRUS_HEIGHT above the layer's base, at most
// ANIME_CIRRUS_OPACITY, fading out toward ANIME_CIRRUS_FAR blocks (the haze takes them there)
const float ANIME_CIRRUS_HEIGHT = 420.0;
const float ANIME_CIRRUS_OPACITY = 0.14;
const float ANIME_CIRRUS_FAR = 9000.0;
//2026-11-25 (the user: "사진을 참고해서 애니메이션 구름의 수채화 색감을 더 살려줘", after a Genshin Impact daytime scene, looked at only:
// the clouds are soft washes of several colours, warm cream on the lit tops, pink and lavender through the bodies, a cool blue-violet
// in the shade, bleeding into each other, the edges thinning to dusty pink and lilac, the side toward the sun warmer than the side away).
// The paint varies by up to ANIME_WASH_VARY (the tower channel at ANIME_WASH_SCALE times its frequency) through each cloud; the colour
// (animeWash) takes the painted light and the height in the layer from the march, puts the point on a ramp from ANIME_WASH_DEEP
// (0: the shaded base) through ANIME_WASH_SHADE (ANIME_WASH_SHADE_AT) and ANIME_WASH_MID (ANIME_WASH_MID_AT) to ANIME_WASH_LIT (1)
// (the hues sampled from the reference, linear, at luminance 1), and turns ANIME_WASH of the cloud's colour to that hue at its own
// luminance, its chroma ANIME_WASH_CHROMA times the hue's and its brightness from ANIME_WASH_DARK (0) to 1 (1) of the cloud's (the bright
// clouds near white lose their colour in the tone mapping otherwise). The light enters at the power ANIME_WASH_GAMMA (only the brightest
// tops reach the cream; the sunlit bodies stay pink and lavender). A shaded point sits at ANIME_WASH_SHADE_TONE of the ramp, the base at ANIME_WASH_BASE of a point's place; the view toward
// the sun moves it up by ANIME_WASH_SPLIT, away from it down; thin cloud (the edges) moves toward ANIME_WASH_EDGE. Toward sunset
// (the sun under ANIME_WASH_DAY high) the wash eases to ANIME_WASH_DUSK of itself, at night to ANIME_WASH_NIGHT
const float ANIME_WASH_VARY = 0.16;
const float ANIME_WASH_SCALE = 3.0;
const float ANIME_WASH = 0.9;
const float ANIME_WASH_CHROMA = 2.5;
const float ANIME_WASH_DARK = 0.5;
const float ANIME_WASH_GAMMA = 2.0;
const float ANIME_WASH_DUSK = 0.4;
const float ANIME_WASH_NIGHT = 0.3;
const float ANIME_WASH_DAY = 0.3;
const float ANIME_WASH_SHADE_TONE = 0.3;
const float ANIME_WASH_BASE = 0.5;
const float ANIME_WASH_SPLIT = 0.15;
const float ANIME_WASH_EDGE = 0.6;
const float ANIME_WASH_SHADE_AT = 0.35;
const float ANIME_WASH_MID_AT = 0.65;
const vec3 ANIME_WASH_DEEP = vec3(0.86, 0.96, 1.8);
const vec3 ANIME_WASH_SHADE = vec3(0.97, 0.94, 1.71);
const vec3 ANIME_WASH_MID = vec3(1.25, 0.88, 1.46);
const vec3 ANIME_WASH_LIT = vec3(1.09, 0.99, 0.88);

//The watercolour's push of map position m (blocks): the noise's offset in blocks for a lattice of cell blocks
vec2 animeWarp(vec2 m, float cell) {
    vec4 a = cloudNoiseLinear(m*ANIME_WARP_SCALE);
    vec4 b = cloudNoiseLinear(m*ANIME_WARP_FINE_SCALE);
    return ((a.ab - 0.5)*ANIME_WARP + (b.ab - 0.5)*ANIME_WARP_FINE)*cell;
}

//A lattice's cell in blocks: base times k (the layer's thickness over ANIME_THICKNESS), a whole number of cells to the map's period
float animeCell(float base, float k) {
    return CLOUD_MAP*CLOUD_CELL/max(1.0, floor(CLOUD_MAP*CLOUD_CELL/(base*k) + 0.5));
}

//The cloud size's scale: the layer's thickness over ANIME_THICKNESS (CloudMath.animeThickness), 1 at size 100%
float animeScale() {
    return cloudShape.y/ANIME_THICKNESS;
}

//The puff lattice's cell in blocks (the size scales it)
float animePuffCell() {
    return animeCell(ANIME_PUFF_CELL, animeScale());
}

//The lattice cell at the corner of the 2 x 2 cells on the side of u (m in cells) that can reach it
ivec2 animeCorner(vec2 u) {
    vec2 i = floor(u);
    return ivec2(i) - ivec2(lessThan(u - i, vec2(0.5)));
}

//The puff of lattice cell k (n cells to the period, cell blocks, coverage f): (centre x, z in cells, radius in blocks, its centre's height
// over its radius); radius 0 where none stands (the weather at its centre's texel is clear). The weather and the tower lift are that
// one texel's; lv the level it stands on (cloudLevelAt its centre)
vec4 animePuff(ivec2 k, int n, float cell, float f, out float lv) {
    uint hc = animeHash(k, 0, n);
    vec2 p = vec2(k) + 0.5 + ANIME_PUFF_JITTER*(vec2(float(hc & 0xFFu), float((hc >> 8u) & 0xFFu))/127.5 - 1.0);
    vec4 t = texelFetch(cloudMap, ivec2(mod(floor(p*cell/CLOUD_CELL), CLOUD_MAP)), 0);
    float s = f > 0.0 ? (t.g - 1.0 + f)/f : 0.0;
    lv = 0.0;
    if (!(s > 0.0)) {
        return vec4(p, 0.0, 0.0);
    }
    lv = cloudLevelAt(p*cell);
    float r = cell*mix(ANIME_PUFF_MIN, ANIME_PUFF_MAX, float((hc >> 16u) & 0xFFu)/255.0)*mix(ANIME_PUFF_SHRINK, 1.0, min(s/ANIME_EDGE, 1.0));
    return vec4(p, r, mix(ANIME_PUFF_LOW, ANIME_PUFF_HIGH, min(s, 1.0))*mix(1.0 - ANIME_TOWER, 1.0, t.a));
}

//The 2 x 2 puffs from lattice cell o and their levels; returns the highest top they can give (blocks above the usual base; ANIME_NONE:
// none stands), bottom the lowest level among them (no puff reaches below its level)
const float ANIME_NONE = -1e6;
float animeCells(ivec2 o, float cell, out vec4 c[4], out float lv[4], out float bottom) {
    float f = min(cloudOffset.w, 1.0);
    int n = int(floor(CLOUD_MAP*CLOUD_CELL/cell + 0.5));
    float top = ANIME_NONE;
    bottom = -ANIME_NONE;
    for (int j = 0; j < 4; j++) {
        c[j] = animePuff(o + ivec2(j & 1, j >> 1), n, cell, f, lv[j]);
        if (c[j].z > 0.0) {
            top = max(top, c[j].z*(c[j].w + ANIME_PUFF_TALL) + lv[j]);
            bottom = min(bottom, lv[j]);
        }
    }
    return top <= ANIME_NONE ? top : top + 0.75*ANIME_PUFF_BLEND*cell;
}

//Puff c (animePuff) on level lv added to a column's (bottom, top, puffs, lowest level) at u (cells; top below bottom: none yet) for a point h blocks
// above the usual base: the smooth union (a polynomial smooth max and min over ANIME_PUFF_BLEND cells, its bottom never under the lower
// puff's level); left out when its heights stay a blend away from h (2026-11-22: a puff on another level)
void animeAdd(vec2 u, float cell, vec4 c, float lv, float h, inout vec4 col) {
    float r = c.z;
    vec2 d = (u - c.xy)*cell;
    float q2 = r*r - dot(d, d);
    if (!(r > 0.0) || q2 <= 0.0) {
        return;
    }
    float q = r*pow(q2/(r*r), ANIME_PUFF_PROFILE);
    float cy = r*c.w;
    float lo = max(cy - q*ANIME_PUFF_TALL, 0.0) + lv;
    float hi = cy + q*ANIME_PUFF_TALL + lv;
    float kb = ANIME_PUFF_BLEND*cell;
    if (h < lo - kb || h > hi + kb) {
        return;
    }
    col.z = max(col.z, q/r);
    if (col.y < col.x) {
        col = vec4(lo, hi, col.z, lv);
    } else {
        float ht = max(kb - abs(col.y - hi), 0.0)/kb;
        float hb = max(kb - abs(col.x - lo), 0.0)/kb;
        col.w = min(col.w, lv);
        col.y = max(col.y, hi) + ht*ht*kb*0.25;
        col.x = max(min(col.x, lo) - hb*hb*kb*0.25, col.w);
    }
}

//A column's (bottom, top, puffs) after its puffs: top capped at the highest level's layer top; (0, -1, 0) where none stands
vec3 animeColumn(vec4 col) {
    return col.y > col.x ? vec3(col.x, min(col.y, cloudShape.y + max(cloudLevel.y, 0.0)), col.z) : vec3(0.0, -1.0, 0.0);
}

//(bottom, top, puffs) above the layer's base in blocks at u (cells on the cloud map) from the 2 x 2 puffs c (animeCells) on its side:
// their smooth union in that column for a point h blocks above the usual base (animeAdd), puffs how near the column is to a puff's
// middle (1) from every puff's edge (0); top below bottom where no puff stands
vec3 animeUnion(vec2 u, float cell, vec4 c[4], float lv[4], float h) {
    vec4 col = vec4(0.0, -1.0, 0.0, 0.0);
    for (int j = 0; j < 4; j++) {
        animeAdd(u, cell, c[j], lv[j], h, col);
    }
    return animeColumn(col);
}

//The highest top any puff can give, in blocks above the layer's usual base (on the highest level)
float animeTopBound(float cell) {
    return min(((ANIME_PUFF_HIGH + ANIME_PUFF_TALL)*ANIME_PUFF_MAX + 0.75*ANIME_PUFF_BLEND)*cell, cloudShape.y) + max(cloudLevel.y, 0.0);
}

//How far a point h blocks above the base is inside column bt (bottom, top), in blocks under the top (above the bottom counted ANIME_SOFT /
// ANIME_SOFT_BASE: the base dissolves over more); 0 outside
float animeDepth(float h, vec3 bt) {
    return max(min((h - bt.x)*(ANIME_SOFT/ANIME_SOFT_BASE), bt.y - h), 0.0);
}

//The column (animeUnion's) at camera-relative p, and the surface's unit normal there: straight down at the column's bottom turning
// smoothly to the top's normal (from its heights ANIME_NORMAL_STEP blocks times the size scale either side) at its top (the flat base's cut rims drew bright
// arcs). The five columns share the 3 x 3 puffs around p's cell, which hold every puff that can reach them (ANIME_NORMAL_STEP is under
// half a cell)
vec3 animeNormal(vec3 p, out vec3 c) {
    float cell = animePuffCell();
    vec2 m = cloudOffset.xy + p.xz;
    m += animeWarp(m, cell);
    float f = min(cloudOffset.w, 1.0);
    int n = int(floor(CLOUD_MAP*CLOUD_CELL/cell + 0.5));
    vec2 u = m/cell;
    ivec2 o = ivec2(floor(u)) - 1;
    float ns = ANIME_NORMAL_STEP*animeScale();
    float e = ns/cell;
    float h = p.y - cloudShape.x;
    vec4 col[5];
    for (int k = 0; k < 5; k++) {
        col[k] = vec4(0.0, -1.0, 0.0, 0.0);
    }
    for (int j = 0; j < 9; j++) {
        float lv;
        vec4 puff = animePuff(o + ivec2(j % 3, j/3), n, cell, f, lv);
        if (!(puff.z > 0.0)) {
            continue;
        }
        animeAdd(u, cell, puff, lv, h, col[0]);
        animeAdd(u + vec2(e, 0.0), cell, puff, lv, h, col[1]);
        animeAdd(u - vec2(e, 0.0), cell, puff, lv, h, col[2]);
        animeAdd(u + vec2(0.0, e), cell, puff, lv, h, col[3]);
        animeAdd(u - vec2(0.0, e), cell, puff, lv, h, col[4]);
    }
    c = animeColumn(col[0]);
    float px = animeColumn(col[1]).y;
    float nx = animeColumn(col[2]).y;
    float pz = animeColumn(col[3]).y;
    float nz = animeColumn(col[4]).y;
    float w = smoothstep(0.0, 1.0, clamp((p.y - cloudShape.x - c.x)/max(c.y - c.x, 0.001), 0.0, 1.0));
    vec3 top = normalize(vec3(-(px - nx), 2.0*ns, -(pz - nz)));
    return normalize(mix(vec3(0.0, -1.0, 0.0), top, w));
}

//(sunlit weight, sky-lit weight) of a cloud point with normal n, puffs p (0 at every puff's edge), at height hc (0 the layer's base, 1
// its top), lit from lightDir
vec2 animeLight(vec3 n, float p, float hc, vec3 lightDir) {
    float level = smoothstep(0.0, CLOUD_SHADE_LEVEL, abs(lightDir.y));
    float x = (dot(n, lightDir) + ANIME_WRAP)/(1.0 + ANIME_WRAP);
    float lit = mix(ANIME_SHADOW, 1.0, smoothstep(ANIME_SHADE_FROM, ANIME_SHADE_TO, x))*mix(1.0 - ANIME_CREASE_SHADE, 1.0, smoothstep(0.0, 0.5, p))
            *mix(ANIME_LOW_LIT, 1.0, smoothstep(0.0, ANIME_LOW_REACH, hc));
    return vec2(mix(ANIME_FLAT, lit, level), mix(ANIME_AMBIENT_LOW, 1.0, clamp(hc, 0.0, 1.0)));
}

//The anime clouds' opacity at horizontal distance d from the camera: 1 to ANIME_FADE_NEAR, 0 from ANIME_FADE_FAR (into the haze)
float animeFade(float d) {
    return 1.0 - smoothstep(ANIME_FADE_NEAR, ANIME_FADE_FAR, d);
}

//The anime clouds along dir from origin up to maxDist (cut where the fade ends): samples through the layer from jitter 0..1 along each
// step, each as dense as it is deep inside its column, then the light at the coverage-weighted point and the silver lining by the
// coverage. Without shaded (the water's reflection, blurred anyway) the light skips the puffs' normal: the surface turns from straight down
// at the layer's base (through the side) to straight up at its top. Returns (sunlit weight, sky-lit weight, coverage, distance)
vec4 animeMarch(vec3 origin, vec3 dir, float maxDist, vec3 lightDir, float jitter, int samples, bool shaded) {
    //2026-11-22: from the lowest level's base to the highest level's top
    vec2 span = cloudIntervalBetween(origin, dir, min(maxDist, ANIME_FADE_FAR/max(length(dir.xz), CLOUD_MIN_HORIZONTAL)),
            cloudShape.x + min(cloudLevel.x, 0.0), cloudShape.x + cloudShape.y + max(cloudLevel.y, 0.0));
    if (cloudShape.w < 0.5) {
        return vec4(0.0);
    }
    //2026-11-23: a ray that misses the layer still meets the cirrus behind it (n 0: no samples)
    float len = max(span.y - span.x, 0.0);
    //The size scales the step, the soft lengths and the fade's shrink, and the density over it: the same samples and look at every size
    float k = animeScale();
    int n = len > 0.0 ? int(clamp(ceil(len/(ANIME_STEP*k)), float(min(samples, ANIME_SAMPLES_MIN)), float(samples))) : 0;
    float dt = len/float(max(n, 1));
    float trans = 1.0;
    float tsum = 0.0;
    float wsum = 0.0;
    //The 2 x 2 puffs stay while the samples stay on their side of the lattice: their hashes and weather once per cell group, not per
    // sample, and samples above the group's highest top (or in a group with none) skip the union
    float cell = animePuffCell();
    float bound = animeTopBound(cell);
    float floorH = min(cloudLevel.x, 0.0);
    ivec2 key = ivec2(0x7FFFFFFF);
    vec4 c[4];
    float lv[4];
    float groupTop = ANIME_NONE;
    float groupBottom = -ANIME_NONE;
    for (int i = 0; i < ANIME_SAMPLES_HIGH; i++) {
        if (i >= n || trans < 0.01) {
            break;
        }
        float t = span.x + (float(i) + jitter)*dt;
        vec3 p = origin + dir*t;
        float h = p.y - cloudShape.x;
        if (!(h > floorH && h < bound)) {
            continue;
        }
        vec2 m = cloudOffset.xy + p.xz;
        m += animeWarp(m, cell);
        vec2 u = m/cell;
        ivec2 o = animeCorner(u);
        if (o != key) {
            key = o;
            groupTop = animeCells(o, cell, c, lv, groupBottom);
        }
        //2026-11-22: samples above the group's highest top or under its lowest level skip the union
        if (!(h < groupTop && h > groupBottom)) {
            continue;
        }
        float d = animeDepth(h, animeUnion(u, cell, c, lv, h));
        if (d <= 0.0) {
            continue;
        }
        float fade = animeFade(length(p.xz));
        float a = (1.0 - exp(-(ANIME_DENSITY/k)*smoothstep(0.0, ANIME_SOFT*k, d - (1.0 - fade)*ANIME_FADE_SHRINK*k)*dt))*fade;
        float w = a*trans;
        tsum += w*t;
        wsum += w;
        trans *= 1.0 - a;
    }
    vec4 r = vec4(0.0);
    float level = smoothstep(0.0, CLOUD_SHADE_LEVEL, abs(lightDir.y));
    float dsum = 0.0;
    if (wsum > 0.0) {
        float t = tsum/wsum;
        vec3 p = origin + dir*t;
        //The height in the layer above the point's own level
        float hc = clamp((p.y - cloudShape.x - cloudLevelAt(cloudOffset.xy + p.xz))/cloudShape.y, 0.0, 1.0);
        vec3 col = vec3(0.0, 1.0, 1.0);
        float y = 2.0*smoothstep(0.0, 1.0, hc) - 1.0;
        vec3 nrm = shaded ? animeNormal(p, col) : vec3(0.0, y, sqrt(max(1.0 - y*y, 0.0)));
        vec2 l = animeLight(nrm, col.y > col.x ? col.z : 1.0, hc, lightDir);
        //The paint: a two-tone wash whose border the pigment moves
        float blotch = (cloudNoise((cloudOffset.xy + p.xz)*ANIME_BLOTCH_SCALE).a - 0.5)*ANIME_BLOTCH;
        float tone = mix(ANIME_TONE_DARK, 1.0, smoothstep(ANIME_TONE_EDGE - ANIME_TONE_SOFT, ANIME_TONE_EDGE + ANIME_TONE_SOFT, l.x + blotch));
        l.x = mix(l.x, tone, ANIME_PAINT);
        //2026-11-25: the wash varies through the cloud
        l.x += (cloudNoise((cloudOffset.xy + p.xz)*ANIME_WASH_SCALE).a - 0.5)*ANIME_WASH_VARY;
        float cov = 1.0 - trans;
        float silver = ANIME_SILVER*(1.0 - cov)*realHg(dot(dir, lightDir), ANIME_SILVER_G*level);
        r = vec4(cov*(l.x + silver), cov*l.y, cov, 0.0);
        dsum = t*ANIME_HAZE*cov;
    }
    //2026-11-23: the cirrus rings behind, on a flat sheet
    float top = cloudShape.x + ANIME_CIRRUS_HEIGHT;
    if (trans >= 0.01 && origin.y < top && dir.y > 0.0) {
        float t = (top - origin.y)/dir.y;
        vec3 q = origin + dir*t;
        float fc = min(REAL_CIRRUS_COVER*cloudOffset.w/REAL_COVER, 0.95);
        float a = cirrusRings(q, fc)*ANIME_CIRRUS_OPACITY*(1.0 - smoothstep(0.5*ANIME_CIRRUS_FAR, ANIME_CIRRUS_FAR, length(q.xz)));
        if (t < maxDist && a > 0.0) {
            float w = a*trans;
            r += vec4(w*mix(realHg(dot(dir, lightDir), REAL_CIRRUS_G*level), 1.0, 0.5), w, w, 0.0);
            dsum += w*t*ANIME_HAZE;
        }
    }
    return r.z > 0.0 ? vec4(r.xyz, dsum/r.z) : vec4(0.0);
}

//2026-11-25: the watercolour ramp's hue (linear, luminance 1) at s (0 the shaded base .. 1 the lit top), each colour bleeding into the next
vec3 animeWashHue(float s) {
    vec3 c = mix(ANIME_WASH_DEEP, ANIME_WASH_SHADE, smoothstep(0.0, ANIME_WASH_SHADE_AT, s));
    c = mix(c, ANIME_WASH_MID, smoothstep(ANIME_WASH_SHADE_AT, ANIME_WASH_MID_AT, s));
    return mix(c, ANIME_WASH_LIT, smoothstep(ANIME_WASH_MID_AT, 1.0, s));
}

//2026-11-25: the anime clouds' watercolour for farCloudMarch's result m along dir (sun toward the sun, night nightClouds): the hue
// (animeWashHue, at ANIME_WASH_CHROMA, its luminance the share of the cloud's brightness) and how much of the cloud's colour turns to it (atmosphere.glsl cloudOver); none for another style
vec4 animeWash(vec4 m, vec3 dir, vec3 sun, float night) {
    if (!cloudAnime() || !(m.z > 0.0)) {
        return vec4(0.0);
    }
    float light = clamp((m.x/m.z - ANIME_TONE_DARK)/(1.0 - ANIME_TONE_DARK), 0.0, 1.0);
    float height = clamp((m.y/m.z - ANIME_AMBIENT_LOW)/(1.0 - ANIME_AMBIENT_LOW), 0.0, 1.0);
    float s = mix(ANIME_WASH_SHADE_TONE, 1.0, pow(light, ANIME_WASH_GAMMA))*mix(ANIME_WASH_BASE, 1.0, height);
    float ld = length(dir.xz);
    float ls = length(sun.xz);
    float side = ld > 0.0001 && ls > 0.0001 ? dot(dir.xz/ld, sun.xz/ls) : 0.0;
    s = mix(clamp(s + ANIME_WASH_SPLIT*side, 0.0, 1.0), ANIME_WASH_EDGE, 1.0 - min(m.z, 1.0));
    float day = smoothstep(0.0, ANIME_WASH_DAY, sun.y);
    vec3 hue = mix(vec3(1.0), animeWashHue(s), ANIME_WASH_CHROMA)*mix(ANIME_WASH_DARK, 1.0, s);
    return vec4(max(hue, vec3(0.0)), ANIME_WASH*mix(mix(ANIME_WASH_DUSK, 1.0, day), ANIME_WASH_NIGHT, night));
}

//2026-11-28 (the user: "구름을 떠있는 게 아닌 그림으로 구현해봐줘. 그림이기 때문에 가까이 접근할 수 없는 형태야 ... 엔드나 사막 환경에서
// 구름이 없어져야 하고, 비나 천둥 날씨에는 더 많아진 구름 사진을 사용해야 해. 구름 사진은 미리 만들어놓은 덩어리에 색을 입혀 조합하는
// 형태로 접근해줘"; then "우선 애니메이션 스타일 구름만 사진으로 적용해줘", "원신쪽 사진처럼 입체감 있는 돔 형태의 하늘이어야 해" and
// "비나 천둥 날씨의 경우 구름은 여러 구름이 한 덩어리로 자연스럽게 섞여있어야 해 ... 페이드인아웃 적용해줘"): the anime style's clouds
// are painted on a dome over the sky at infinity (Genshin Impact screenshots looked at for the mood only). The including shader binds
// paintedAtlas (PaintedClouds: our own drawings, per texel the cover and, premultiplied by it, the light, the rim and the height in the
// cloud). A direction goes to a plane over the dome, dir.xz / (dir.y + PAINT_CURVE): overhead the pieces are large, toward the horizon
// they shrink to under half and flatten (the dome's depth), each turned upright, its top toward the zenith. The wind's drift
// (cloudOffset.xy, never the camera: the painting cannot be reached) moves them across. Cells of PAINT_CELL hold a cumulus whose cell
// value lies under PAINT_COVER times the coverage (cloudOffset.w: more in rain, none in a desert), fading in over PAINT_FADE of it as the
// coverage rises (no cloud pops in or out as the weather turns: it grows from PAINT_GROW_FROM of its size, turning opaque over the
// first PAINT_FADE_OPAQUE of that, never left a ghost), placed, sized, flipped and picked from the atlas by the cell's hash,
// growing by up to PAINT_STORM_GROW in rain or thunder (cloudOffset.z's fraction). 2026-11-28 (the user: "구름의 디테일과 배치가 여전히
// 부자연스러워. 자연스러워 보일 정도로 구름 샘플의 수를 늘려봐줘"): PAINT_CUMULUS pieces to pick from; a value noise over
// PAINT_CLUSTER_CELLS cells moves each cell's share by up to PAINT_CLUSTER (crowds and clear patches), more of them small than big, and
// small clouds in cells of PAINT_SMALL_CELL gather around the crowds; toward the zenith (from PAINT_ZENITH_LOW to PAINT_ZENITH_HIGH of
// the direction's height) the share falls to PAINT_ZENITH_SHARE of itself (the sky overhead mostly clear, as a painted dome's). Behind them cirrus wisps in cells of PAINT_WISP_CELL;
// between the two, in rain or thunder, the storm deck: an overcast fill (up to PAINT_DECK_FILL of the sky's light) and heavier heaps
// packed in cells of PAINT_DECK_CELL, as many as the storm (each fading in), PAINT_DECK_SIZE of a cumulus' size and darker by
// PAINT_DECK_DIM, piling into one mass with the cumulus over them.
// Each piece's light becomes the march's weights (lit PAINT_TONE_DARK..1, sky-lit PAINT_AMBIENT_LOW..1), so atmosphere.glsl cloudOver
// tints them as the anime clouds were: the sky's sunlight and colour by day, gold at sunset, the moon's blue at night, the watercolour
// washes; the rim glows toward the sun, and in a storm the lit tops dim by up to PAINT_STORM_DIM. Nothing in the End (no sky there)
const float PAINT_CURVE = 0.7;
const float PAINT_CELL = 0.375;
const float PAINT_SIZE_MIN = 0.7;
const float PAINT_SIZE_MAX = 1.2;
const float PAINT_ASPECT = 1.5;
const float PAINT_COVER = 1.8;
const float PAINT_FADE = 0.15;
const float PAINT_GROW_FROM = 0.4;
const float PAINT_FADE_OPAQUE = 0.35;
const float PAINT_ZENITH_LOW = 0.55;
const float PAINT_ZENITH_HIGH = 0.95;
const float PAINT_ZENITH_SHARE = 0.4;
const float PAINT_STORM_GROW = 0.12;
const float PAINT_CLUSTER = 1.0;
const int PAINT_CLUSTER_CELLS = 4;
const float PAINT_SMALL_CELL = 0.1875;
const float PAINT_SMALL_SIZE = 0.8;
const float PAINT_SMALL_COVER = 0.5;
const float PAINT_WISP_CELL = 1.125;
const float PAINT_WISP_SIZE = 0.9;
const float PAINT_WISP_ASPECT = 2.0;
const float PAINT_WISP_COVER = 1.0;
const float PAINT_WISP_ALPHA = 0.35;
const float PAINT_WISP_DRIFT = 0.75;
const float PAINT_DECK_CELL = 0.75;
const float PAINT_DECK_SIZE = 1.15;
const float PAINT_DECK_DIM = 0.3;
const float PAINT_DECK_FILL = 0.7;
const float PAINT_TONE_DARK = 0.35;
const float PAINT_AMBIENT_LOW = 0.45;
const float PAINT_STORM_DIM = 0.6;
const float PAINT_HORIZON = 0.05;
const float PAINT_DISTANCE = 4000.0;
const float PAINT_RIM = 1.2;
const float PAINT_RIM_POWER = 6.0;
const float PAINT_MAX_LOD = 4.0;
const float PAINT_REFLECT_PIXEL = 0.004;
const int PAINT_SLOT = 512;
const int PAINT_COLS = 8;
const int PAINT_ROWS = 4;
const int PAINT_CUMULUS = 24;
const int PAINT_HEAVY_FIRST = 24;
const int PAINT_HEAVY = 4;
const int PAINT_WISP_FIRST = 28;
const int PAINT_WISPS = 4;
//2026-11-29 (the user: "구름 배치할 때 가장 가까운 구름은 종류가 다른 걸로 적용하게 만들어줘"): a cell's piece steps PAINT_PICK_X
// along x and PAINT_PICK_Y along y through the layer's pieces, so no two cells within three of each other share one (paintPick)
const int PAINT_PICK_X = 2;
const int PAINT_PICK_Y = 7;

//A cell's hash (its index wrapped at 256: the drift wraps on whole periods), as aurora.glsl's
uint paintHash(ivec2 c, uint seed) {
    ivec2 w = c & 255;
    uint h = (uint(w.x)*73856093u) ^ (uint(w.y)*19349663u) ^ (seed*83492791u);
    h ^= h >> 16u;
    h *= 0x7feb352du;
    h ^= h >> 15u;
    h *= 0x846ca68bu;
    h ^= h >> 16u;
    return h;
}

//Byte k (0..3) of a hash as 0..1
float paintByte(uint h, int k) {
    return float((h >> uint(8*k)) & 255u)/256.0;
}

//The crowding at plane point q (in cumulus cells): a value noise over PAINT_CLUSTER_CELLS cells (its lattice wraps with the cells')
float paintCluster(vec2 q) {
    vec2 c = q/float(PAINT_CLUSTER_CELLS);
    ivec2 i = ivec2(floor(c));
    vec2 f = c - vec2(i);
    f = f*f*(3.0 - 2.0*f);
    float a = paintByte(paintHash(i, 19u), 0), b = paintByte(paintHash(i + ivec2(1, 0), 19u), 0);
    float d = paintByte(paintHash(i + ivec2(0, 1), 19u), 0), e = paintByte(paintHash(i + ivec2(1, 1), 19u), 0);
    return mix(mix(a, b, f.x), mix(d, e, f.x), f.y);
}

//A cell's piece among count (24 or 4) from offset: the cells within three of each other pick different ones out of 24 (a lattice of
// PAINT_PICK_X, PAINT_PICK_Y steps), the 8 around a cell out of 4 (a 2 x 2 checker)
int paintPick(ivec2 c, int count, int offset) {
    ivec2 w = c & 255;
    if (count == 4) {
        return ((w.x & 1) + 2*(w.y & 1) + offset) & 3;
    }
    return (PAINT_PICK_X*w.x + PAINT_PICK_Y*w.y + offset) % count;
}

//A piece's (cover, lit weight, sky-lit weight) laid over acc (x the lit weight, y the sky-lit weight, z the cover, premultiplied)
void paintOver(inout vec3 acc, float a, float lit, float sky) {
    acc = acc*(1.0 - a) + vec3(lit, sky, a);
}

//One layer's pieces at plane point plane (shifted by drift) laid over acc: the cells whose piece may reach the point (its centre within
// the middle half of its cell, its half diagonal at the largest size), a piece in each whose cell value lies under share (times the
// crowding; fading in by growing), wisps, deck heaps or cumulus scaled by scale, turned upright (its top toward the plane's centre, the
// zenith); footprint the pixel's size on the plane. The cells that cannot show are dropped before the second hash and the crowding
void paintLayer(inout vec3 acc, vec2 plane, vec2 drift, float cell, float share, float storm, bool wisps, bool deck, float scale,
                float footprint, float sunward) {
    if (!(share > 0.0)) {
        return;
    }
    vec2 q = (plane + drift)/cell;
    float aspect = wisps ? PAINT_WISP_ASPECT : PAINT_ASPECT;
    float grow = wisps ? PAINT_WISP_SIZE : (deck ? PAINT_DECK_SIZE : 1.0 + PAINT_STORM_GROW*storm);
    float reach = PAINT_SIZE_MAX*scale*grow*length(vec2(aspect, 1.0))*0.5;
    ivec2 lo = ivec2(floor(q - reach - 0.75));
    ivec2 hi = ivec2(floor(q + reach - 0.25));
    float dim = (1.0 - PAINT_STORM_DIM*storm)*(deck ? PAINT_DECK_DIM : 1.0);
    uint seed = wisps ? 7u : (deck ? 13u : (scale < 1.0 ? 23u : 3u));
    bool crowded = !wisps && !deck;
    float most = share*(crowded ? 1.0 + PAINT_CLUSTER : 1.0);
    //the crowding, on the cumulus' cells wherever this layer's are
    vec2 crowdAt = (plane + drift)/PAINT_CELL;
    for (int j = lo.y; j <= hi.y; j++) {
        for (int i = lo.x; i <= hi.x; i++) {
            ivec2 c = ivec2(i, j);
            uint h = paintHash(c, seed);
            float value = paintByte(h, 0);
            if (value >= most) {
                continue;
            }
            vec2 centre = vec2(c) + 0.25 + 0.5*vec2(paintByte(h, 2), paintByte(h, 3));
            vec2 d = q - centre;
            if (dot(d, d) > reach*reach) {
                continue;
            }
            float crowd = crowded ? mix(1.0 - PAINT_CLUSTER, 1.0 + PAINT_CLUSTER, paintCluster(crowdAt + (centre - q)*cell/PAINT_CELL)) : 1.0;
            float fade = smoothstep(value, value + PAINT_FADE, share*crowd);
            if (!(fade > 0.0)) {
                continue;
            }
            uint g = paintHash(c, seed + 2u);
            int offset = int(seed);
            int slot = wisps ? PAINT_WISP_FIRST + paintPick(c, PAINT_WISPS, offset)
                    : (deck ? PAINT_HEAVY_FIRST + paintPick(c, PAINT_HEAVY, offset) : paintPick(c, PAINT_CUMULUS, offset));
            float size = mix(PAINT_SIZE_MIN, PAINT_SIZE_MAX, paintByte(g, 0))*scale*grow*mix(PAINT_GROW_FROM, 1.0, fade);
            //upright: its up toward the zenith (the plane's centre, where the drift puts it)
            vec2 at = centre*cell - drift;
            float r = length(at);
            vec2 up = r > 1e-4 ? -at/r : vec2(0.0, 1.0);
            vec2 local = vec2(dot(d, vec2(-up.y, up.x)), dot(d, up))/(size*vec2(aspect, 1.0)) + 0.5;
            if (any(lessThan(local, vec2(0.0))) || any(greaterThan(local, vec2(1.0)))) {
                continue;
            }
            if (paintByte(g, 1) < 0.5) {
                local.x = 1.0 - local.x;
            }
            float lod = clamp(log2(max(footprint/(cell*size)*float(PAINT_SLOT), 1e-4)), 0.0, PAINT_MAX_LOD);
            vec2 uv = (vec2(float(slot % PAINT_COLS), float(slot/PAINT_COLS)) + vec2(local.x, 1.0 - local.y))/vec2(float(PAINT_COLS), float(PAINT_ROWS));
            vec4 t = textureLod(paintedAtlas, uv, lod);
            float s = (wisps ? PAINT_WISP_ALPHA : 1.0)*smoothstep(0.0, PAINT_FADE_OPAQUE, fade);
            float a = t.r*s;
            paintOver(acc, a, PAINT_TONE_DARK*a + ((1.0 - PAINT_TONE_DARK)*t.g + PAINT_RIM*sunward*t.b)*s*dim,
                    PAINT_AMBIENT_LOW*a + (1.0 - PAINT_AMBIENT_LOW)*t.a*s);
        }
    }
}

//2026-11-29 (the user: "원래 구름처럼 수채화 느낌이 강하게 남아있어야 해"): the pieces' own brushwork is lost in their mip levels and the
// half size, so the composite paints the watercolour again at full size over m (paintedClouds' result) along dir: on the dome's plane
// (with the drift), the cloud map's noise at PAINT_WC_RAGGED_SCALE moves the cover where it is partial by up to PAINT_WC_RAGGED (ragged,
// brushed edges out of a soft one), and at PAINT_WC_BLOTCH_SCALE moves the light's two tones' boundary by up to PAINT_WC_BLOTCH,
// pulling the light PAINT_WC_POSTER of the way to those blotchy tones; the cover's edge sharpened to PAINT_WC_EDGE..1 - PAINT_WC_EDGE
// (a painted edge, not a blur), and the lit wash mottled by up to PAINT_WC_MOTTLE
const float PAINT_WC_RAGGED_SCALE = 1600.0;
const float PAINT_WC_RAGGED = 0.9;
const float PAINT_WC_BLOTCH_SCALE = 400.0;
const float PAINT_WC_BLOTCH = 0.5;
const float PAINT_WC_POSTER = 0.7;
const float PAINT_WC_EDGE = 0.2;
const float PAINT_WC_MOTTLE = 0.1;
vec4 paintedWatercolour(vec4 m, vec3 dir) {
    if (!(m.z > 0.0) || !(dir.y > 0.0)) {
        return m;
    }
    vec2 plane = dir.xz/(dir.y + PAINT_CURVE) + cloudOffset.xy;
    float c = min(m.z, 1.0);
    float ragged = cloudNoiseLinear(plane*PAINT_WC_RAGGED_SCALE).b - 0.5;
    float cover = clamp(c + ragged*PAINT_WC_RAGGED*4.0*c*(1.0 - c), 0.0, 1.0);
    cover = min(smoothstep(PAINT_WC_EDGE, 1.0 - PAINT_WC_EDGE, cover), c*2.0);
    float light = m.x/m.z;
    float tone = clamp((light - PAINT_TONE_DARK)/(1.0 - PAINT_TONE_DARK), 0.0, 1.0);
    float blotch = cloudNoiseLinear(plane*PAINT_WC_BLOTCH_SCALE + 53.0).g - 0.5;
    float painted = smoothstep(0.4, 0.6, tone + blotch*PAINT_WC_BLOTCH);
    float lit = max(light - (PAINT_TONE_DARK + (1.0 - PAINT_TONE_DARK)*tone), 0.0);//the rim above the tone
    light = PAINT_TONE_DARK + (1.0 - PAINT_TONE_DARK)*mix(tone, painted, PAINT_WC_POSTER) + lit;
    light *= 1.0 + (cloudNoiseLinear(plane*PAINT_WC_RAGGED_SCALE*0.5 + 17.0).a - 0.5)*2.0*PAINT_WC_MOTTLE*painted;
    return vec4(light*cover, m.y/m.z*cover, cover, m.w);
}

//The painted clouds along sky direction dir (sun toward the sun or the moon, pixelAngle a pixel's angle): farCloudMarch's
// (sunlit weight, sky-lit weight, coverage, distance); nothing at or below the horizon and while cloudOffset.w is 0. Without full (the
// reflections) the wisps and the small clouds are left out
vec4 paintedClouds(vec3 dir, vec3 sun, float pixelAngle, bool full) {
    if (!(dir.y > 0.0) || !(cloudOffset.w > 0.0)) {
        return vec4(0.0);
    }
    float lift = dir.y + PAINT_CURVE;
    vec2 plane = dir.xz/lift;
    //a pixel's size on the plane, along the direction's height (where it stretches most)
    float footprint = max(pixelAngle, 1e-5)*(1.0 + PAINT_CURVE*dir.y)/(lift*lift);
    float sunward = pow(max(dot(dir, sun), 0.0), PAINT_RIM_POWER);
    float storm = fract(cloudOffset.z);
    vec3 acc = vec3(0.0);
    if (full) {
        paintLayer(acc, plane, cloudOffset.xy*PAINT_WISP_DRIFT, PAINT_WISP_CELL, min(cloudOffset.w*PAINT_WISP_COVER, 0.6), 0.0, true, false, 1.0, footprint, sunward);
    }
    //the storm deck: the overcast fill, then the heavy heaps
    float fill = PAINT_DECK_FILL*storm;
    paintOver(acc, fill, PAINT_TONE_DARK*fill*(1.0 - PAINT_STORM_DIM*storm), PAINT_AMBIENT_LOW*fill);
    paintLayer(acc, plane, cloudOffset.xy, PAINT_DECK_CELL, storm, storm, false, true, 1.0, footprint, sunward);
    float share = min(cloudOffset.w*PAINT_COVER, 1.0)*mix(1.0, PAINT_ZENITH_SHARE, smoothstep(PAINT_ZENITH_LOW, PAINT_ZENITH_HIGH, dir.y));
    if (full) {
        paintLayer(acc, plane, cloudOffset.xy, PAINT_SMALL_CELL, share*PAINT_SMALL_COVER, storm, false, false, PAINT_SMALL_SIZE, footprint, sunward);
    }
    paintLayer(acc, plane, cloudOffset.xy, PAINT_CELL, share, storm, false, false, 1.0, footprint, sunward);
    return vec4(acc*smoothstep(0.0, PAINT_HORIZON, dir.y), PAINT_DISTANCE/lift);
}

//Session 3: the far clouds along dir from origin up to maxDist in the style cloudOffset.z picks, jitter 0..1 per pixel:
// (sunlit weight, sky-lit weight, coverage, mean distance). The vanilla shape's sky-lit weight is its coverage
vec4 farCloudMarch(vec3 origin, vec3 dir, float maxDist, vec3 lightDir, float jitter) {
    if (cloudPainted()) {
        //2026-11-28: painted on the sky (the callers draw them over the sky alone: nothing on the land in front)
        return paintedClouds(dir, lightDir, 0.0, true);
    }
    if (cloudAnime()) {
        int a = int(floor(cloudOffset.z)) - ANIME_Z;
        int samples = a >= 2 ? ANIME_SAMPLES_HIGH : (a == 1 ? ANIME_SAMPLES_MEDIUM : ANIME_SAMPLES_LOW);
        return animeMarch(origin, dir, maxDist, lightDir, fract(jitter + fract(cloudOffset.z)), samples, true);
    }
    if (!cloudRealistic()) {
        vec3 m = cloudMarch(origin, dir, maxDist, lightDir);
        return vec4(m.x, m.y, m.y, m.z);
    }
    int q = int(floor(cloudOffset.z));
    int samples = q >= 3 ? REAL_SAMPLES_HIGH : (q == 2 ? REAL_SAMPLES_MEDIUM : REAL_SAMPLES_LOW);
    int lights = q >= 3 ? REAL_LIGHT_HIGH : (q == 2 ? REAL_LIGHT_MEDIUM : REAL_LIGHT_LOW);
    return realMarch(origin, dir, maxDist, lightDir, fract(jitter + fract(cloudOffset.z)), samples, lights, q >= 2 ? 3 : 1);
}
