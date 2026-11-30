"""用更大区域 + 平均色，看哪种特征能把四张图分开。"""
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

REGIONS = [
    ("左下头像块", 0.195, 0.845, 0.090, 0.150),
    ("右上装备槽", 0.860, 0.010, 0.140, 0.230),
    ("底部技能位", 0.470, 0.860, 0.190, 0.135),
]


def crop(im, fx, fy, fw, fh):
    w, h = im.size
    return im.crop((int(fx * w), int(fy * h), int((fx + fw) * w), int((fy + fh) * h)))


def grid(im, n, fx, fy, fw, fh):
    c = crop(im, fx, fy, fw, fh).convert("L").resize((n, n), Image.BILINEAR)
    return list(c.getdata())


def avg_color(im, fx, fy, fw, fh):
    c = crop(im, fx, fy, fw, fh).convert("RGB")
    data = list(c.getdata())
    n = len(data)
    r = sum(p[0] for p in data) // n
    g = sum(p[1] for p in data) // n
    b = sum(p[2] for p in data) // n
    return r, g, b


def mad(a, b):
    return sum(abs(x - y) for x, y in zip(a, b)) // len(a)


def main():
    imgs = [(n, Image.open(p).convert("RGB")) for n, p in IMG]

    for rn, fx, fy, fw, fh in REGIONS:
        print("\n===== %s =====" % rn)
        # 平均色
        print("平均 RGB:")
        cols = []
        for n, im in imgs:
            c = avg_color(im, fx, fy, fw, fh)
            cols.append((n, c))
            print("   %-4s R%3d G%3d B%3d   亮度 %3d" % (n, c[0], c[1], c[2], (c[0] * 299 + c[1] * 587 + c[2] * 114) // 1000))

        for nsz in (8, 16):
            grids = [(n, grid(im, nsz, fx, fy, fw, fh)) for n, im in imgs]
            print("\n%d x %d 灰度矩阵:" % (nsz, nsz))
            print("        " + "".join("%7s" % n for n, _ in grids))
            for n1, g1 in grids:
                print("%-8s%s" % (n1, "".join("%7d" % mad(g1, g2) for _, g2 in grids)))


if __name__ == "__main__":
    main()
