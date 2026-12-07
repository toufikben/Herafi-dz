"""
Play rejects a screenshot whose aspect ratio is beyond 2:1, and this phone
captures at 720x1604 (1:2.23). So the raw capture cannot be uploaded as-is:
it is scaled to fit a 1080x1920 canvas and padded on the sides with the app's
own background colour, which keeps the aspect at 16:9 and adds no invented
content.

No text is drawn on the canvas. Python's Pillow here has no raqm, so Arabic
would be shaped wrong and read as broken to anyone who speaks it; a caption
that mangles the language is worse than no caption.

Usage:
    python compose_screenshots.py <raw-dir> <out-dir>

Every <locale>_<n>.png in the raw dir becomes <locale>/<n>.png at 1080x1920.
"""
import os
import sys

from PIL import Image

CANVAS = (1080, 1920)
# Sampled from the app's dark navy surface so the padding is invisible.
BACKDROP = (11, 26, 43)


def compose(raw_path, out_path):
    shot = Image.open(raw_path).convert("RGB")
    w, h = shot.size

    scale = CANVAS[1] / h
    new_w = int(round(w * scale))
    shot = shot.resize((new_w, CANVAS[1]), Image.LANCZOS)

    canvas = Image.new("RGB", CANVAS, BACKDROP)
    canvas.paste(shot, ((CANVAS[0] - new_w) // 2, 0))

    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    canvas.save(out_path, "PNG", optimize=True)

    return new_w, canvas.size, os.path.getsize(out_path)


def main():
    raw_dir, out_dir = sys.argv[1], sys.argv[2]
    done = 0
    for name in sorted(os.listdir(raw_dir)):
        if not name.lower().endswith(".png"):
            continue
        if "_" not in name:
            continue
        locale, rest = name.split("_", 1)
        index = rest.split(".")[0]
        nw, size, bytes_ = compose(
            os.path.join(raw_dir, name),
            os.path.join(out_dir, locale, "phoneScreenshot" + index.zfill(2) + ".png"),
        )
        print(f"{name}: scaled width {nw}, canvas {size[0]}x{size[1]}, {bytes_ // 1024} KB")
        done += 1
    print(f"composed {done} screenshots into {out_dir}")


if __name__ == "__main__":
    main()
