#!/usr/bin/env python3
"""Render the Ænima brand icons from the single geometry definition in docs/brand/aenima-icon.svg.

Outputs (docs/brand/):
  icon-512.png            512x512 rounded-square app icon (black plate, white Æ)
  icon-round-preview.png  192x192 circular preview of the same mark

The launcher assets in app/src/main/res (ic_launcher_foreground.xml and the mipmaps) carry the same
Æ geometry; this script only regenerates the documentation/brand copies.
"""
import re
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
SVG = ROOT / "docs" / "brand" / "aenima-icon.svg"
OUT = ROOT / "docs" / "brand"

VIEW = 1024.0
CORNER = 228.0


def subpaths():
    """Every `M ... Z` subpath of the SVG, as point lists (even-odd fill)."""
    data = re.search(r' d="([^"]+)"', SVG.read_text(encoding="utf-8")).group(1)
    out = []
    for match in re.finditer(r"M([^MZ]+)Z", data):
        nums = [float(n) for n in re.findall(r"-?\d+(?:\.\d+)?", match.group(1))]
        out.append(list(zip(nums[0::2], nums[1::2])))
    return out


def icon(size: int, round_icon: bool = False) -> Image.Image:
    scale = size / VIEW
    mask = Image.new("L", (size, size), 0)
    for points in subpaths():
        layer = Image.new("L", (size, size), 0)
        ImageDraw.Draw(layer).polygon([(x * scale, y * scale) for x, y in points], fill=255)
        mask = ImageChops.difference(mask, layer)
    shape = Image.new("L", (size, size), 0)
    draw = ImageDraw.Draw(shape)
    if round_icon:
        draw.ellipse((0, 0, size - 1, size - 1), fill=255)
    else:
        draw.rounded_rectangle((0, 0, size - 1, size - 1), radius=int(CORNER * scale), fill=255)
    plate = Image.new("RGBA", (size, size), (0, 0, 0, 255))
    plate.putalpha(shape)
    white = Image.new("RGBA", (size, size), (255, 255, 255, 255))
    plate.paste(white, (0, 0), ImageChops.multiply(mask, shape))
    return plate


def main():
    icon(512).save(OUT / "icon-512.png")
    icon(192, round_icon=True).save(OUT / "icon-round-preview.png")
    print("wrote", OUT / "icon-512.png", "and", OUT / "icon-round-preview.png")


if __name__ == "__main__":
    sys.exit(main())
