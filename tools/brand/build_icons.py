#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 ULTRON-PRO authors
# Modified for ULTRON-PRO; upstream copyright and license attribution retained.
"""Generate ULTRON-PRO's original mark and all launcher/companion assets.

Sign: Two rounded squares, with a gap in the middle closing in the full U shape, and a bridge below which two pieces are connected, with a small rounded corner at both ends.
Change the sign only to the constant here, run the script again, update everything:

  app/src/main/res/drawable/ultronpro_launcher_foreground.xml desktop icon foreground (self-adapted icon, monochrome layer also used as theme icon)
  app/src/main/res/values/colors_launcher.xml desktop icon background colour
  Small Icon for app/src/main/res/drawable/ic_notification.xml Notification Bar
  logo in app/src/main/res/drawable-nodpi/ultronpro_launcher_art.png App (capsule, sidebar, welcome page, about page)
  docs/media/logo.svg / logo.png README rounded blocks logo
  Icon for the companions/ultronpro/scripts/ultronpro_desk/ultronpro-logo.png computer page

PNG and vector assets are generated with the Python standard library:
python3 tools/brand/build_icons.py
"""

import binascii
import math
from pathlib import Path
import struct
import zlib

ROOT = Path(__file__).resolve().parents[2]

BACKGROUND = "#080B10"
MARK = "#36D9FF"

# Signs as a percentage of the width of the canvas everywhere
LAUNCHER_LAYER = 0.41   # 108dp Layers from adapting icons; desktops only show 72dp, equivalent to visible area 61.5%
VISIBLE = 0.615         # App inside, README, computer: The canvas is the visible area
NOTIFICATION = 0.75     # Notification icon 24dp canvas


def mark_paths(canvas, width_frac):
    """Concentric halo and core, centered on the canvas; inner contour reverses winding."""
    diameter = canvas * width_frac
    cx = cy = canvas / 2

    def circle(radius, direction):
        start = -90
        middle = start + direction * 180
        end = start + direction * 360
        return [("A", (cx, cy), radius, start, middle), ("A", (cx, cy), radius, middle, end)]

    outer = diameter * 0.46
    return [circle(outer, 1), circle(outer * 0.74, -1), circle(outer * 0.30, 1)]


def _pt(c, rad, a):
    return c[0] + rad * math.cos(math.radians(a)), c[1] + rad * math.sin(math.radians(a))


def _n(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def path_data(paths):
    """SVG /."""
    out = []
    for sub in paths:
        first = True
        for seg in sub:
            if seg[0] == "L":
                out.append(("M" if first else "L") + f"{_n(seg[1][0])},{_n(seg[1][1])}")
            else:
                _, c, rad, a0, a1 = seg
                if first:
                    x, y = _pt(c, rad, a0)
                    out.append(f"M{_n(x)},{_n(y)}")
                x, y = _pt(c, rad, a1)
                out.append(f"A{_n(rad)},{_n(rad)} 0 0,{1 if a1 > a0 else 0} {_n(x)},{_n(y)}")
            first = False
        out.append("Z")
    return "".join(out)


def vector_xml(comment, size_dp, viewport, data, color):
    return (f'<?xml version="1.0" encoding="utf-8"?>\n<!-- {comment}By tools/brand/build_icons.py Generate,Don't change your hands. -->\n'
            f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            f'    android:width="{size_dp}dp"\n    android:height="{size_dp}dp"\n'
            f'    android:viewportWidth="{viewport}"\n    android:viewportHeight="{viewport}">\n'
            f'    <path\n        android:fillColor="{color}"\n        android:pathData="{data}" />\n</vector>\n')


def rgb(h):
    return tuple(int(h[i:i + 2], 16) for i in (1, 3, 5))


def raster(px, width_frac, rounded_corner=None, ss=4):
    channels = 4 if rounded_corner is not None else 3
    bg, mark = rgb(BACKGROUND), rgb(MARK)
    outer = px * width_frac * 0.46
    inner, core = outer * 0.74, outer * 0.30
    corner = (rounded_corner or 0) * px
    rows = []
    for y in range(px):
        row = bytearray()
        for x in range(px):
            sums = [0] * channels
            for sy in range(ss):
                for sx in range(ss):
                    xx = x + (sx + 0.5) / ss
                    yy = y + (sy + 0.5) / ss
                    inside = True
                    if corner and (xx < corner or xx > px - corner or yy < corner or yy > px - corner):
                        cx = corner if xx < corner else px - corner
                        cy = corner if yy < corner else px - corner
                        inside = (xx - cx) ** 2 + (yy - cy) ** 2 <= corner ** 2
                    distance2 = (xx - px / 2) ** 2 + (yy - px / 2) ** 2
                    is_mark = distance2 <= outer ** 2 and (distance2 >= inner ** 2 or distance2 <= core ** 2)
                    color = mark if is_mark else bg
                    for i, value in enumerate(color):
                        sums[i] += value
                    if channels == 4:
                        sums[3] += 255 if inside else 0
            samples = ss * ss
            row.extend((value + samples // 2) // samples for value in sums)
        rows.append(bytes(row))
    return rows, channels


def write_png(rel, rows, width, channels):
    color_type = 6 if channels == 4 else 2

    def chunk(name, data):
        body = name + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", binascii.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">2I5B", width, len(rows), 8, color_type, 0, 0, 0)
    image = b"".join(b"\0" + row for row in rows)
    data = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(image, 9)) + chunk(b"IEND", b"")
    path = ROOT / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    print("wrote", rel)


def write(rel, text):
    p = ROOT / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding="utf-8")
    print("wrote", rel)


def main():
    write("app/src/main/res/drawable/ultronpro_launcher_foreground.xml",
          vector_xml("Desktop icon foreground (108dp self-adaptation layer), which is also the monochrome of an Andre 13+ theme icon.", 108, 108,
                     path_data(mark_paths(108, LAUNCHER_LAYER)), MARK.replace("#", "#FF")))
    write("app/src/main/res/values/colors_launcher.xml",
          '<?xml version="1.0" encoding="utf-8"?>\n<!-- Desktop Icon Bottom Color;By tools/brand/build_icons.py Generate -->\n'
          f'<resources>\n    <color name="ultronpro_launcher_background">{BACKGROUND}</color>\n</resources>\n')
    write("app/src/main/res/drawable/ic_notification.xml",
          vector_xml("ULTRON-PRO notification mark; status bar supplies the color.", 24, 24,
                     path_data(mark_paths(24, NOTIFICATION)), "#FFFFFFFF"))
    corner = 0.225
    write("docs/media/logo.svg",
          '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">\n'
          f'  <rect width="512" height="512" rx="{_n(512 * corner)}" fill="{BACKGROUND}"/>\n'
          f'  <path fill="{MARK}" d="{path_data(mark_paths(512, VISIBLE))}"/>\n</svg>\n')
    for rel, size, rounded in [
        ("app/src/main/res/drawable-nodpi/ultronpro_launcher_art.png", 512, None),
        ("docs/media/logo.png", 512, corner),
        ("companions/ultronpro/scripts/ultronpro_desk/ultronpro-logo.png", 108, None),
    ]:
        rows, channels = raster(size, VISIBLE, rounded_corner=rounded)
        write_png(rel, rows, size, channels)


if __name__ == "__main__":
    main()
