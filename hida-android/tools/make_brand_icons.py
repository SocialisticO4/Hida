"""Builds the colour foreground layers of Hida's real-app disguise icons from the Google Play
listing icons (512 px PNG). Usage: make_brand_icons.py <dir with key.png> <out dir>
Each output is a 432 px (108 dp at xxxhdpi) opaque WebP. A launcher shows the central 72 dp of
the 108 dp canvas, and a listing icon is that same view of the app's icon, so the listing icon
is mapped to 72 dp and the rest of the canvas is filled with its background colour. That gives
the artwork the size it has on a home screen. Exceptions are listed in ICONS."""
import sys
from PIL import Image
import numpy as np

SRC, OUT = sys.argv[1], sys.argv[2]
CANVAS, PX_PER_DP = 432, 4
E = ("edge", 72)      # opaque listing icon on one flat colour
# key: (mode, dp that the 512 px listing icon maps to)
ICONS = {k: E for k in """calculator weather clock calendar camera maps phone contacts messages
    files photos music mail browser drive wallet banking videos chat news translate""".split()}
ICONS["notes"] = ("white", 72)     # transparent listing icon, white tile as on a Pixel
ICONS["fitness"] = ("white", 48)   # transparent, heart fills the whole listing icon
ICONS["shopping"] = ("bleed", 58)  # full-bleed box: shrunk so the smile fits a round mask
MAX_RADIUS_DP = 34.0               # artwork never reaches the 36 dp edge of a round mask

for key, (mode, dp) in ICONS.items():
    im = Image.open(f"{SRC}/{key}.png").convert("RGBA")
    a = np.asarray(im).astype(np.int32)
    if mode == "bleed":
        # Fill the transparent rounded corners with the nearest opaque pixel of the same row,
        # then repeat the edge pixels outwards so the box and its tape run to the canvas edge.
        rgb = a[..., :3].copy(); alpha = a[..., 3]
        for y in range(rgb.shape[0]):
            xs = np.nonzero(alpha[y] > 250)[0]
            if len(xs) == 0: continue
            rgb[y, :xs[0]] = rgb[y, xs[0]]; rgb[y, xs[-1] + 1:] = rgb[y, xs[-1]]
        rgb[alpha.max(axis=1) <= 250] = rgb[alpha.max(axis=1) > 250][0]
        size = round(dp * PX_PER_DP)
        small = np.asarray(Image.fromarray(rgb.astype(np.uint8)).resize((size, size), Image.LANCZOS))
        pad = (CANVAS - size) // 2
        full = np.pad(small, ((pad, CANVAS - size - pad), (pad, CANVAS - size - pad), (0, 0)), mode="edge")
        out = Image.fromarray(full); bg = tuple(int(v) for v in full[CANVAS // 2, 2])
    else:
        bg = (255, 255, 255) if mode == "white" else tuple(int(v) for v in a[2, 2, :3])
        flat = Image.new("RGBA", im.size, bg + (255,)); flat.alpha_composite(im)
        f = np.asarray(flat).astype(np.int32)[..., :3]
        ys, xs = np.nonzero(np.abs(f - np.array(bg)).max(axis=2) > 12)
        r = np.sqrt((xs - 255.5) ** 2 + (ys - 255.5) ** 2).max()  # farthest artwork pixel, px
        dp = min(dp, MAX_RADIUS_DP / r * 512)
        size = round(dp * PX_PER_DP)
        scaled = flat.convert("RGB").resize((size, size), Image.LANCZOS)
        out = Image.new("RGB", (CANVAS, CANVAS), bg)
        if size > CANVAS:
            off = (size - CANVAS) // 2; scaled = scaled.crop((off, off, off + CANVAS, off + CANVAS)); size = CANVAS
        out.paste(scaled, ((CANVAS - size) // 2,) * 2)
    out.save(f"{OUT}/ic_{key}_launcher_adaptive_color.webp", "WEBP", lossless=True, method=6)
    print(key, "#%02X%02X%02X" % bg, round(dp, 1))
