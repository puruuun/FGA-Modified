#!/usr/bin/env python3
"""Cut a 720p template image for app/src/main/assets out of a game screenshot.

Mirrors FgoGameAreaManager + RealScale so a Region taken from scripts/.../locations
resolves to the same pixels the script would search at runtime. Requires Pillow.

Stage 1 - see what the search region covers:

    crop_template.py shot.png --region -590,180,190,120 --anchor right --out-dir /tmp/cs

Stage 2 - cut the template, using coordinates read off the gridded view from stage 1:

    crop_template.py shot.png --region -590,180,190,120 --anchor right \
        --template 46,31,22,13 --click-y 150 --out app/src/main/assets/Tw/command_spell.png
"""

import argparse
import math
import os
import sys
from typing import NamedTuple

try:
    from PIL import Image, ImageDraw, ImageFont
except ImportError:
    sys.exit("Pillow is required: pip install pillow")

SCRIPT_W, SCRIPT_H = 2560, 1440          # FgoGameAreaManager.scriptSize
IMAGE_W, IMAGE_H = 1280, 720             # FgoGameAreaManager.imageSize
ULTRA_WIDE_SCRIPT_W = 3360               # blue side borders appear beyond 21:9
WIDE_EDGE_INSET = 171


class CaptureGeometry(NamedTuple):
    size: tuple[int, int]
    crop: tuple[int, int, int, int]
    area_size: tuple[int, int]
    by_width: bool


def round_pixel(value: float) -> int:
    lower = math.floor(value)
    return lower + int(value - lower >= 0.5)


def scaled(values, factor: float):
    return tuple(round_pixel(v * factor) for v in values)


def require_inside(box, size):
    if len(box) != 4:
        raise ValueError("expected X,Y,W,H")
    x, y, w, h = box
    if x < 0 or y < 0 or w <= 0 or h <= 0 or x + w > size[0] or y + h > size[1]:
        raise ValueError(f"box {box} is outside {size} or has non-positive size")


def game_area(width: int, height: int) -> tuple[int, int, int, int]:
    aspect = width / height
    if 18 / 9 < aspect <= 21 / 9:
        return 0, 0, width, height
    rate = min(width / SCRIPT_W, height / SCRIPT_H)
    target_w = ULTRA_WIDE_SCRIPT_W if aspect > 21 / 9 else SCRIPT_W
    w, h = scaled((target_w, SCRIPT_H), rate)
    return round_pixel(abs(width - w) / 2), round_pixel(abs(height - h) / 2), w, h


def capture_geometry(size, window=None) -> CaptureGeometry:
    if window is None:
        window = (0, 0, *size)
    require_inside(window, size)
    x, y, w, h = window
    ax, ay, aw, ah = game_area(w, h)
    by_width = w / SCRIPT_W <= h / SCRIPT_H
    scale = IMAGE_W / aw if by_width else IMAGE_H / ah
    return CaptureGeometry(scaled(size, scale), scaled((x + ax, y + ay, aw, ah), scale), (aw, ah), by_width)


def script_region(args, area_w, area_h, by_width=None):
    if by_width is None:
        by_width = area_w / SCRIPT_W <= area_h / SCRIPT_H
    script_to_screen = area_w / SCRIPT_W if by_width else area_h / SCRIPT_H
    screen_to_image = IMAGE_W / area_w if by_width else IMAGE_H / area_h
    sw, sh = scaled((area_w, area_h), 1 / script_to_screen)
    inset = WIDE_EDGE_INSET if sw > 2 * sh else 0
    x, y, w, h = args.region
    x += {"left": 0, "center": sw // 2, "right": sw, "left-edge": inset, "right-edge": sw - inset}[args.anchor]
    if args.anchor_y == "bottom":
        y += sh
    return (x, y, w, h), script_to_screen * screen_to_image


def resolve(args, area_w: int, area_h: int, by_width=None) -> tuple[int, int, int, int]:
    region, scale = script_region(args, area_w, area_h, by_width)
    return scaled(region, scale)


def game_image(src, geometry: CaptureGeometry):
    if geometry.size != src.size:
        try:
            import cv2
            import numpy as np
        except ImportError:
            sys.exit("Resizing a full capture requires OpenCV and NumPy. Use an existing match-scale frame if unavailable.")
        mode = cv2.INTER_CUBIC if geometry.size[0] > src.width else cv2.INTER_AREA
        src = Image.fromarray(cv2.resize(np.asarray(src), geometry.size, interpolation=mode))
    x, y, w, h = geometry.crop
    return src.crop((x, y, min(x + w, src.width), min(y + h, src.height)))


def gridded(crop: Image.Image, zoom: int = 9) -> Image.Image:
    """Upscale with a labelled 5px grid, for reading template coordinates off by eye."""
    try:
        font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 16)
    except OSError:
        font = ImageFont.load_default()
    w, h = crop.size
    big = crop.resize((w * zoom, h * zoom), Image.NEAREST)
    pad = 34
    canvas = Image.new("RGB", (big.width + pad, big.height + pad), (255, 255, 255))
    canvas.paste(big, (pad, 0))
    d = ImageDraw.Draw(canvas)
    for x in range(0, w + 1, 5):
        major = x % 10 == 0
        d.line((pad + x * zoom, 0, pad + x * zoom, big.height),
               fill=(255, 0, 0) if major else (255, 170, 170))
        if major:
            d.text((pad + x * zoom - 9, big.height + 6), str(x), font=font, fill=(200, 0, 0))
    for y in range(0, h + 1, 5):
        major = y % 10 == 0
        d.line((pad, y * zoom, canvas.width, y * zoom),
               fill=(255, 0, 0) if major else (255, 170, 170))
        if major:
            d.text((2, y * zoom - 8), str(y), font=font, fill=(200, 0, 0))
    return canvas


def merge_negative_values(argv: list[str]) -> list[str]:
    """Let `--region -590,180,190,120` work.

    Regions are routinely anchored from the right and so start with a minus sign, which
    argparse would otherwise read as the next option.
    """
    out, i = [], 0
    while i < len(argv):
        arg = argv[i]
        if arg in ("--region", "--template", "--window") and i + 1 < len(argv):
            value = argv[i + 1]
            if value.startswith("-") and all(v.lstrip("-").isdigit() for v in value.split(",")):
                out.append(f"{arg}={value}")
                i += 2
                continue
        out.append(arg)
        i += 1
    return out


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__,
                                formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("screenshot")
    p.add_argument("--region", required=True, type=lambda s: [int(v) for v in s.split(",")],
                   metavar="X,Y,W,H", help="Region(...) from locations/*.kt, in 1440p script coords")
    p.add_argument("--window", type=lambda s: [int(v) for v in s.split(",")], metavar="X,Y,W,H",
                   help="calibrated game window in full screenshot pixels before removing the game borders")
    p.add_argument("--anchor", choices=["left", "center", "right", "left-edge", "right-edge"], default="left",
                   help="horizontal script anchor. Edge anchors apply the wide header inset.")
    p.add_argument("--anchor-y", choices=["top", "bottom"], default="top",
                   help="yFromBottom() on the Region (default: top)")
    p.add_argument("--template", type=lambda s: [int(v) for v in s.split(",")], metavar="X,Y,W,H",
                   help="final crop, in pixels relative to the region crop's top-left")
    p.add_argument("--click-y", type=int,
                   help="script y a caller clicks at, to mark on the verification image")
    p.add_argument("--out", help="write the template here (implies --template)")
    p.add_argument("--out-dir", default=".", help="where to write the working images")
    args = p.parse_args(merge_negative_values(sys.argv[1:]))

    if len(args.region) != 4:
        sys.exit("--region needs X,Y,W,H")
    if args.out and not args.template:
        sys.exit("--out needs --template")
    with Image.open(args.screenshot) as frame:
        src = frame.convert("RGB")
    try:
        geometry = capture_geometry(src.size, args.window)
        img = game_image(src, geometry)
        rx, ry, rw, rh = resolve(args, *geometry.area_size, geometry.by_width)
        require_inside((rx, ry, rw, rh), img.size)
        if args.template is not None:
            require_inside(args.template, (rw, rh))
    except ValueError as error:
        p.error(str(error))
    os.makedirs(args.out_dir, exist_ok=True)
    print(f"source {src.size} -> capture {geometry.size} -> game area {geometry.crop}")
    print(f"search region at 720p: ({rx},{ry}) {rw}x{rh}")

    stem = os.path.splitext(os.path.basename(args.screenshot))[0]
    region = img.crop((rx, ry, rx + rw, ry + rh))
    region.save(os.path.join(args.out_dir, f"{stem}-region.png"))
    gridded(region).save(os.path.join(args.out_dir, f"{stem}-region-grid.png"))
    print(f"wrote {stem}-region.png and {stem}-region-grid.png to {args.out_dir}")

    if not args.template:
        print("\nRead the template box off the grid image, then re-run with --template X,Y,W,H")
        return

    tx, ty, tw, th = args.template
    x, y = rx + tx, ry + ty
    tpl = img.crop((x, y, x + tw, y + th))
    out = args.out or os.path.join(args.out_dir, f"{stem}-template.png")
    tpl.save(out)
    print(f"template {tw}x{th} at 720p ({x},{y}) -> {out}")

    # Verification: search region, template, and where a match-anchored click would land.
    v = img.copy()
    d = ImageDraw.Draw(v)
    d.rectangle((rx, ry, rx + rw - 1, ry + rh - 1), outline=(255, 215, 0), width=2)
    d.rectangle((x, y, x + tw - 1, y + th - 1), outline=(0, 220, 90), width=2)
    if args.click_y is not None:
        source_region, scale = script_region(args, *geometry.area_size, geometry.by_width)
        script_x = source_region[0] + round_pixel(tx * (1 / scale))
        cx, cy = scaled((script_x, args.click_y), scale)
        d.line((cx - 9, cy, cx + 9, cy), fill=(255, 40, 40), width=2)
        d.line((cx, cy - 9, cx, cy + 9), fill=(255, 40, 40), width=2)
        print(f"match x in script coords: {script_x}; click marked at script ({script_x},{args.click_y})")
    box = (max(rx - 150, 0), max(ry - 90, 0), min(rx + rw + 150, v.width), min(ry + rh + 90, v.height))
    v.crop(box).resize(((box[2] - box[0]) * 2, (box[3] - box[1]) * 2), Image.LANCZOS) \
        .save(os.path.join(args.out_dir, f"{stem}-verify.png"))
    print(f"wrote {stem}-verify.png - check the region sits on the target and the click lands on it")


if __name__ == "__main__":
    main()
