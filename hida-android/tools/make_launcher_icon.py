#!/usr/bin/env python3
"""Draws Hida's own launcher icon: a padlock in graphite smoked glass on a soft ivory tile.

Each piece is a height field, flat on top with a rounded bevel: what lies behind it
is seen bent and blurred, light from straight above runs along its top edge, a weaker light along
the lower one, and its shadow falls straight down. The body is dense glass, the shackle thinner
glass behind it, and the keyhole goes right through to the tile.

Glass that bends its background can't be split into two layers, so the whole picture is the
adaptive icon's background and its foreground is empty. The themed icon is a plain vector:
res/drawable/ic_launcher_monochrome.xml, with the same measures.

Needs numpy, opencv-python and Pillow. Run after changing the design:
    python tools/make_launcher_icon.py [preview.png]
"""
import math
import os
import sys

import cv2
import numpy as np
from PIL import Image, ImageDraw

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app/src/main/res/mipmap-xxxhdpi/ic_launcher_tile.webp")

UNITS = 108                 # an adaptive icon layer; launchers show the middle 72
SCALE = 16                  # working pixels per unit; the result is a quarter of that
SIZE = UNITS * SCALE


def unit(*v):
    v = np.array(v, np.float32)
    return v / np.linalg.norm(v)


KEY = unit(0, -.86, .5)     # the main light, from straight above
RIM = unit(0, .86, .45)     # a weaker one, from straight below
VIEW = np.array((0, 0, 1), np.float32)

rgb = lambda *c: np.array(c, np.float32) / 255
IVORY_TOP, IVORY_FOOT = rgb(251, 248, 241), rgb(231, 225, 211)
GRAPHITE = rgb(40, 42, 48)
SHADE = rgb(96, 88, 72)     # the warm shadow glass casts on ivory

Y, X = np.mgrid[0:SIZE, 0:SIZE].astype(np.float32)
UY = Y / SCALE


def blur(img, radius):
    return cv2.GaussianBlur(img, (0, 0), max(radius * SCALE, .3))


def drop(shape, dy):
    return cv2.warpAffine(shape, np.float32([[1, 0, 0], [0, 1, dy * SCALE]]), (SIZE, SIZE))


def mask(draw):
    m = Image.new("L", (SIZE, SIZE), 0)
    draw(ImageDraw.Draw(m))
    return blur(np.asarray(m, np.float32) / 255, .05)


def rounded(x0, y0, x1, y1, r):
    return mask(lambda d: d.rounded_rectangle([v * SCALE for v in (x0, y0, x1, y1)], r * SCALE, fill=255))


def bar(points, width):
    """A round-ended bar along a line."""
    w = width * SCALE
    p = [(x * SCALE, y * SCALE) for x, y in points]

    def draw(d):
        d.line(p, fill=255, width=round(w), joint="curve")
        for x, y in p:
            d.ellipse((x - w / 2, y - w / 2, x + w / 2, y + w / 2), fill=255)

    return mask(draw)


def glass(base, shape, density, opacity, span, bevel, bend, frost, shadow, spec, rim, edge=.3):
    """Lays one piece of graphite glass on [base]."""
    depth, fall, spread = shadow
    sh = (blur(drop(shape, fall), spread) * depth)[..., None]
    base = base * (1 - sh) + SHADE * sh

    # The bevel's height, and from it which way the surface faces.
    d = cv2.distanceTransform((shape > .5).astype(np.uint8), cv2.DIST_L2, 5) / SCALE
    t = np.clip(d / bevel, 0, 1)
    height = blur(np.sqrt(np.clip(1 - (1 - t) ** 2, 0, 1)).astype(np.float32), .22)
    gy, gx = np.gradient(height)
    nx, ny = -gx * SCALE * bevel, -gy * SCALE * bevel
    nz = 1 / np.sqrt(nx * nx + ny * ny + 1)
    nx, ny = nx * nz, ny * nz

    # What lies behind, bent by the slope and filtered by the glass.
    seen = cv2.remap(blur(base, frost), (X - nx * bend * SCALE).astype(np.float32), (Y - ny * bend * SCALE).astype(np.float32),
                     cv2.INTER_LINEAR, borderMode=cv2.BORDER_REFLECT)
    ramp = np.clip((UY - span[0]) / (span[1] - span[0]), 0, 1)
    op = (opacity[0] + (opacity[1] - opacity[0]) * ramp)[..., None]
    body = seen * (1 - density * (1 - GRAPHITE)) * (1 - op) + GRAPHITE * op

    # Light leaving through the far bevel, the shaded bevel, then the highlights.
    far = np.clip(nx * RIM[0] + ny * RIM[1], 0, 1)[..., None]
    body = body + (1 - body) * far * .32 * (.4 + .6 * GRAPHITE)
    body = body * (1 - .16 * np.clip(-(nx * KEY[0] + ny * KEY[1]), 0, 1))[..., None]

    def highlight(light, power):
        h = unit(*(light + VIEW))
        return np.clip(nx * h[0] + ny * h[1] + nz * h[2], 0, 1) ** power

    light = np.clip(highlight(KEY, 26) * spec + highlight(RIM, 30) * rim + (1 - nz) ** 1.6 * edge, 0, 1)[..., None]
    body = body + (1 - body) * light
    a = shape[..., None]
    return base * (1 - a) + body * a


def tile():
    t = np.clip((UY - 18) / 72, 0, 1)
    t = (t * t * (3 - 2 * t))[..., None]
    img = IVORY_TOP * (1 - t) + IVORY_FOOT * t
    img = img + (1 - img) * (np.clip(1 - (UY - 18) / 9, 0, 1) ** 2)[..., None] * .55   # light along the top edge
    return img * (1 - .05 * (np.clip((UY - 80) / 10, 0, 1) ** 2)[..., None])            # a little shade at the foot


def render():
    turn = [math.pi * (1 + i / 48) for i in range(49)]
    arc = [(54 + 11.4 * math.cos(a), 41 + 11.4 * math.sin(a)) for a in turn]
    shackle = bar([(42.6, 49.5), *arc, (65.4, 49.5)], 7.8)
    keyhole = np.maximum(rounded(49.9, 56.1, 58.1, 64.3, 4.1), bar([(54, 60.2), (54, 66.8)], 4.2))
    body = rounded(33.8, 47, 74.2, 79, 9.2) * (1 - keyhole)

    img = tile()
    img = glass(img, shackle, density=.56, opacity=(.08, .08), span=(28, 52), bevel=1.5, bend=2.6, frost=1.2,
                shadow=(.2, 1.8, 2.4), spec=.95, rim=.5)
    img = glass(img, body, density=.94, opacity=(.62, .55), span=(47, 79), bevel=1.7, bend=2.6, frost=1.6,
                shadow=(.3, 2.3, 2.8), spec=1.0, rim=.6)
    small = cv2.resize(np.clip(img, 0, 1), (UNITS * 4, UNITS * 4), interpolation=cv2.INTER_AREA)
    return Image.fromarray((small * 255 + .5).astype(np.uint8), "RGB")


if __name__ == "__main__":
    icon = render()
    icon.save(OUT, lossless=True, method=6)
    if len(sys.argv) > 1:
        icon.crop((72, 72, 360, 360)).save(sys.argv[1])
