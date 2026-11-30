"""精确定位四张图的关键区域，并算 16x16 灰度距离矩阵，验证识别方案。"""
import os
from PIL import Image, ImageDraw, ImageFont

FONT = r"C:\Windows\Fonts\msyhbd.ttc"
IMG = [
    ("图1", r"C:\Users\Administrator\.dsh\attachments\v1\objects\10\10a2c13a6f6e1c3d051fdb7ab7ac13f282e473a32f7a5eafc704fba9086a95b0"),
    ("图2", r"C:\Users\Administrator\.dsh\attachments\v1\objects\ad\ad9c38a64ee9b5566f8cfa6d87c19970a06458971b3123d5d303208479de2a92"),
    ("图3", r"C:\Users\Administrator\.dsh\attachments\v1\objects\7c\7c69d611ec088c51b6b6b76ebc30c5a6b136edbe38f0ec10f6df0d32bba493a8"),
    ("图4", r"C:\Users\Administrator\.dsh\attachments\v1\objects\b9\b940e051332e03656905edf36a4ebef28ae1454560d615ae23cedaf8b5818f14"),
]
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "test")

# 区域（比例）：名字, fx, fy, fw, fh
REGIONS = [
    ("左下头像框", 0.208, 0.868, 0.062, 0.118),
    ("右上装备槽", 0.872, 0.020, 0.124, 0.210),
    ("底部技能位", 0.500, 0.895, 0.140, 0.100),
]


def grid16(im, fx, fy, fw, fh):
    w, h = im.size
    box = (int(fx * w), int(fy * h), int((fx + fw) * w), int((fy + fh) * h))
    crop = im.crop(box).convert("L").resize((16, 16), Image.BILINEAR)
    return list(crop.getdata())


def mad(a, b):
    return sum(abs(x - y) for x, y in zip(a, b)) // len(a)


def main():
    imgs = [(n, Image.open(p).convert("RGB")) for n, p in IMG]

    # 1) 拼一张放大预览，确认区域位置对不对
    cell_w, cell_h = 300, 220
    canvas = Image.new("RGB", (cell_w * len(REGIONS) + 20, (cell_h + 34) * len(imgs) + 10), (16, 18, 22))
    d = ImageDraw.Draw(canvas)
    f = ImageFont.truetype(FONT, 22)
    for ri, (rn, fx, fy, fw, fh) in enumerate(REGIONS):
        d.text((12 + ri * cell_w, 4), rn, font=f, fill=(85, 224, 200))
    for ii, (iname, im) in enumerate(imgs):
        d.text((4, 30 + ii * (cell_h + 34) + cell_h // 2), iname, font=f, fill=(255, 255, 255))
        for ri, (rn, fx, fy, fw, fh) in enumerate(REGIONS):
            w, h = im.size
            box = (int(fx * w), int(fy * h), int((fx + fw) * w), int((fy + fh) * h))
            crop = im.crop(box).resize((cell_w - 8, cell_h - 8), Image.LANCZOS)
            canvas.paste(crop, (10 + ri * cell_w, 30 + ii * (cell_h + 34)))
    p = os.path.join(OUT, "cells.png")
    canvas.save(p)
    print("saved", p, canvas.size)

    # 2) 距离矩阵
    print("\n=== 16x16 灰度 平均绝对差（越小越像）===")
    for rn, fx, fy, fw, fh in REGIONS:
        grids = [(n, grid16(im, fx, fy, fw, fh)) for n, im in imgs]
        print("\n[" + rn + "]")
        print("        " + "".join("%8s" % n for n, _ in grids))
        for n1, g1 in grids:
            row = "".join("%8d" % mad(g1, g2) for _, g2 in grids)
            print("%-8s%s" % (n1, row))


if __name__ == "__main__":
    main()
