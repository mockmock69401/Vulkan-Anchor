"""Draw row 6 of the realistic particles' atlas: the Anime Nether lava's images (2026-12-03, LavaVents).

Offline only, like bake_particle_atlas.py; needs Python 3 with numpy and Pillow. The tiles are drawn here, not taken from any image, so the
row needs no notice entry. It keeps rows 0..5 as they are, grows the atlas to 1024 x 896 if it is 1024 x 768, and redraws row 6:

    python -I tools/particles/draw_lava_row.py src/main/resources/assets/vulkanmod/visuals/textures/particles/particle_atlas.png [preview png]

Row 6 (ParticleSprites.LAVA_ROW; keep the two in step):
  columns 0..5  TONGUE_FRAMES frames of a small flame tongue, stored as its heat. White, alpha = heat: 1 in the lower middle, falling to 0
                at its outline and toward its tip. particle.fsh's tongue shape turns the heat into flat cel bands. A main tongue and two
                smaller licks leaning out from its foot; each frame sways them and moves their tips on their own phases, and two frames
                throw a small lick off the main tip, so the frames flicker when played in turn.
  columns 6, 7  two steam wisps: a thin soft vertical streak, white, alpha = its density. It is narrow at the bottom, wider and fainter
                toward the top, and wanders side to side.
Each tile keeps a PAD texel transparent border, as the bake's do.
"""
import sys

import numpy as np
from PIL import Image

TILE = 128
PAD = 2
COLS = 8
ROW = 6
HEIGHT = 896
TONGUE_FRAMES = 6
WISPS = 2
SUPER = 4


def smoothstep(e0, e1, x):
    t = np.clip((x - e0) / (e1 - e0), 0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)


def grid():
    """Texel centres of a supersampled tile: x across 0..TILE, v from the bottom (0) to the top (1)."""
    n = TILE * SUPER
    c = (np.arange(n) + 0.5) / SUPER
    x, y = np.meshgrid(c, c)
    return x, 1.0 - y / TILE


def down(a):
    """Box filter the supersampled alpha back to TILE x TILE."""
    return a.reshape(TILE, SUPER, TILE, SUPER).mean(axis=(1, 3))


def flame(x, v, centre, base, tip, half, lean, sway, phase):
    """One tongue's heat: widest a quarter of the way up, its sides drawn in to a pointed tip, its outline waving; its middle line leans
    lean texels by the tip and sways more toward it."""
    s = np.clip((v - base) / (tip - base), 0.0, 1.0)
    inside = (v >= base) & (v <= tip)
    width = half * np.power(1.0 - s, 0.9) * (0.5 + 0.5 * np.sin(np.pi * np.minimum(1.0, s * 2.0 + 0.1)))
    width *= 1.0 + 0.12 * np.sin(2 * np.pi * (2.5 * s + 2.0 * phase))
    middle = centre + lean * np.power(s, 1.3) + sway * np.sin(2 * np.pi * (0.7 * s + phase)) * np.power(s, 1.6)
    r = np.abs(x - middle) / np.maximum(width, 1e-3)
    bottom = smoothstep(0.0, 0.05, v - base)
    return np.where(inside, np.clip(1.0 - r * r, 0.0, 1.0) * (1.0 - 0.78 * np.power(s, 0.8)) * bottom, 0.0)


def tongue(frame):
    """A main tongue and two smaller licks leaning out from its foot, each flickering on its own phase."""
    x, v = grid()
    phase = frame / TONGUE_FRAMES
    base = 0.04
    heat = flame(x, v, 64.0, base, 0.84 + 0.1 * np.sin(2 * np.pi * (phase + 0.15)), 29.0, 0.0,
                 8.0 + 4.0 * np.sin(2 * np.pi * phase), phase)
    heat = np.maximum(heat, 0.85 * flame(x, v, 51.0, base, 0.5 + 0.09 * np.sin(2 * np.pi * (phase + 0.5)), 15.0, -15.0, 5.0,
                                         phase + 0.33))
    heat = np.maximum(heat, 0.85 * flame(x, v, 77.0, base, 0.58 + 0.09 * np.sin(2 * np.pi * (phase + 0.8)), 16.0, 14.0, 5.0,
                                         phase + 0.66))
    if frame in (2, 5):
        #A lick thrown off the tip: a small drop of the body's heat above it
        tip = 0.84 + 0.1 * np.sin(2 * np.pi * (phase + 0.15))
        ly = tip + 0.08
        lx = 64.0 + (11.0 if frame == 2 else -9.0)
        d = np.hypot((x - lx) / 5.0, (v - ly) * TILE / 9.0)
        heat = np.maximum(heat, np.clip(1.0 - d * d, 0.0, 1.0) * 0.55)
    return down(np.clip(heat, 0.0, 1.0))


def wisp(k):
    x, v = grid()
    seed = 0.37 + 0.41 * k
    middle = 64.0 + 11.0 * np.sin(2 * np.pi * (1.1 * v + seed)) + 5.0 * np.sin(2 * np.pi * (2.3 * v + 0.3 + seed))
    half = 4.0 + 16.0 * v
    across = np.exp(-2.0 * ((x - middle) / half) ** 2)
    #A second, thinner strand beside the first, parting from it toward the top
    middle2 = middle + (6.0 + 10.0 * v) * (1 if k == 0 else -1)
    across = np.maximum(across, 0.55 * np.exp(-2.0 * ((x - middle2) / (0.6 * half)) ** 2) * smoothstep(0.25, 0.55, v))
    along = smoothstep(0.0, 0.15, v) * (1.0 - smoothstep(0.55, 1.0, v)) * (0.8 + 0.2 * np.sin(2 * np.pi * (3.0 * v + seed)))
    return down(np.clip(across * along * 0.9, 0.0, 1.0))


def tile_rgba(alpha):
    out = np.zeros((TILE, TILE, 4))
    out[..., :3] = 1.0
    out[..., 3] = alpha
    out[:PAD, :, 3] = 0
    out[-PAD:, :, 3] = 0
    out[:, :PAD, 3] = 0
    out[:, -PAD:, 3] = 0
    return np.uint8(np.clip(out * 255 + 0.5, 0, 255))


def main():
    path = sys.argv[1]
    atlas = Image.open(path).convert('RGBA')
    if atlas.size == (COLS * TILE, 768):
        grown = Image.new('RGBA', (COLS * TILE, HEIGHT), (255, 255, 255, 0))
        grown.paste(atlas, (0, 0))
        atlas = grown
    assert atlas.size == (COLS * TILE, HEIGHT), atlas.size
    tiles = [tongue(f) for f in range(TONGUE_FRAMES)] + [wisp(k) for k in range(WISPS)]
    for col, alpha in enumerate(tiles):
        atlas.paste(Image.fromarray(tile_rgba(alpha), 'RGBA'), (col * TILE, ROW * TILE))
    atlas.save(path, optimize=True)
    if len(sys.argv) > 2:
        row = atlas.crop((0, ROW * TILE, COLS * TILE, HEIGHT))
        bg = Image.new('RGBA', row.size, (60, 20, 10, 255))
        Image.alpha_composite(bg, row).save(sys.argv[2])


if __name__ == '__main__':
    main()
