"""生成 App 图标与通知小图标（Pillow）。"""
import os
import sys

try:
    from PIL import Image, ImageDraw
except ImportError:
    print("NO_PILLOW")
    sys.exit(2)

ROOT = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(ROOT, "res")

BG = (16, 20, 27, 255)
CARD = (18, 22, 30, 255)
ACCENT = (85, 224, 200, 255)
WHITE = (236, 244, 255, 255)

DENSITIES = {
    "mdpi": 1.0,
    "hdpi": 1.5,
    "xhdpi": 2.0,
    "xxhdpi": 3.0,
    "xxxhdpi": 4.0,
}


def rounded(draw, box, radius, fill=None, outline=None, width=1):
    try:
        draw.rounded_rectangle(box, radius=radius, fill=fill, outline=outline, width=width)
    except AttributeError:
        draw.rectangle(box, fill=fill, outline=outline)


def legacy_icon(size):
    S = 512
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    rounded(d, [0, 0, S - 1, S - 1], int(S * 0.235), fill=CARD)
    # 内圈淡描边
    d.ellipse([S * 0.10, S * 0.10, S * 0.90, S * 0.90], outline=(40, 50, 64, 255), width=int(S * 0.012))
    # 青环
    d.ellipse([S * 0.18, S * 0.18, S * 0.82, S * 0.82], outline=ACCENT, width=int(S * 0.042))
    # 播放三角
    d.polygon([(S * 0.425, S * 0.335), (S * 0.425, S * 0.665), (S * 0.735, S * 0.5)], fill=WHITE)
    return img.resize((size, size), Image.LANCZOS)


def foreground(size):
    S = 512
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.ellipse([S * 0.235, S * 0.235, S * 0.765, S * 0.765], outline=ACCENT, width=int(S * 0.038))
    d.polygon([(S * 0.44, S * 0.355), (S * 0.44, S * 0.645), (S * 0.70, S * 0.5)], fill=WHITE)
    return img.resize((size, size), Image.LANCZOS)


def white_play(size):
    S = 256
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.polygon([(S * 0.34, S * 0.18), (S * 0.34, S * 0.82), (S * 0.82, S * 0.5)], fill=(255, 255, 255, 255))
    return img.resize((size, size), Image.LANCZOS)


def white_pause(size):
    S = 256
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    w = S * 0.17
    gap = S * 0.16
    rounded(d, [S / 2 - gap / 2 - w, S * 0.2, S / 2 - gap / 2, S * 0.8], int(w * 0.3), fill=(255, 255, 255, 255))
    rounded(d, [S / 2 + gap / 2, S * 0.2, S / 2 + gap / 2 + w, S * 0.8], int(w * 0.3), fill=(255, 255, 255, 255))
    return img.resize((size, size), Image.LANCZOS)


def white_next(size):
    S = 256
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.polygon([(S * 0.22, S * 0.2), (S * 0.22, S * 0.8), (S * 0.64, S * 0.5)], fill=(255, 255, 255, 255))
    rounded(d, [S * 0.68, S * 0.2, S * 0.78, S * 0.8], int(S * 0.02), fill=(255, 255, 255, 255))
    return img.resize((size, size), Image.LANCZOS)


def white_close(size):
    S = 256
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    w = int(S * 0.13)
    d.line([(S * 0.26, S * 0.26), (S * 0.74, S * 0.74)], fill=(255, 255, 255, 255), width=w)
    d.line([(S * 0.74, S * 0.26), (S * 0.26, S * 0.74)], fill=(255, 255, 255, 255), width=w)
    return img.resize((size, size), Image.LANCZOS)


def save(img, path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path, "PNG")
    print("  %-62s %d x %d" % (os.path.relpath(path, ROOT), img.size[0], img.size[1]))


def main():
    print("legacy launcher icons")
    for name, scale in DENSITIES.items():
        save(legacy_icon(int(48 * scale)), os.path.join(RES, "mipmap-" + name, "ic_launcher.png"))

    print("adaptive foreground")
    for name, scale in DENSITIES.items():
        save(foreground(int(108 * scale)), os.path.join(RES, "mipmap-" + name, "ic_launcher_fg.png"))

    print("notification icons")
    for name, scale in DENSITIES.items():
        px = int(24 * scale)
        save(white_play(px), os.path.join(RES, "drawable-" + name, "ic_notify.png"))
        save(white_play(px), os.path.join(RES, "drawable-" + name, "ic_play.png"))
        save(white_pause(px), os.path.join(RES, "drawable-" + name, "ic_pause.png"))
        save(white_next(px), os.path.join(RES, "drawable-" + name, "ic_next.png"))
        save(white_close(px), os.path.join(RES, "drawable-" + name, "ic_close.png"))

    # adaptive icon 描述
    os.makedirs(os.path.join(RES, "mipmap-anydpi-v26"), exist_ok=True)
    with open(os.path.join(RES, "mipmap-anydpi-v26", "ic_launcher.xml"), "w", encoding="utf-8") as f:
        f.write(
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '    <background android:drawable="@color/icon_bg" />\n'
            '    <foreground android:drawable="@mipmap/ic_launcher_fg" />\n'
            '</adaptive-icon>\n'
        )
    print("  mipmap-anydpi-v26/ic_launcher.xml")


if __name__ == "__main__":
    main()
