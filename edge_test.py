"""灰度平均差被背景冲掉了，试试边缘密度——UI 边框有强边缘，场景相对平滑。"""
import os
from PIL import Image, ImageFilter, ImageDraw, ImageFont

FONT = r"C:\Windows\Fonts\msyhbd.ttc"
IMG = [
    ("图1幽灵?", r"C:\Users\Administrator\.dsh\attachments\v1\objects\10\10a2c13a6f6e1c3d051fdb7ab7ac13f282e473a32f7a5eafc704fba9086a95b0"),
    ("图2", r"C:\Users\Administrator\.dsh\attachments\v1\objects\ad\ad9c38a64ee9b5566f8cfa6d87c19970a06458971b3123d5d303208479de2a92"),
    ("图3", r"C:\Users\Administrator\.dsh\attachments\v1\objects\7c\7c69d611ec088c51b6b6b76ebc30c5a6b136edbe38f0ec10f6df0d32bba493a8"),
    ("图4佣兵?", r"C:\Users\Administrator\.dsh\attachments\v1\objects\b9\b940e051332e03656905edf36a4ebef28ae1454560d615ae23cedaf8b5818f14"),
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


def edge_stats(im, fx, fy, fw, fh, size=96):
    c = crop(im, fx, fy, fw, fh).convert("L").resize((size, size), Image.BILINEAR)
    e = c.filter(ImageFilter.FIND_EDGES)
    px = list(e.getdata())
    strong = sum(1 for v in px if v > 45)
    return strong / float(len(px)), sum(px) / float(len(px))


def main():
    imgs = [(n, Image.open(p).convert("RGB")) for n, p in IMG]
    for rn, fx, fy, fw, fh in REGIONS:
        print("\n===== %s =====" % rn)
        for n, im in imgs:
            dense, mean = edge_stats(im, fx, fy, fw, fh)
            print("  %-8s 边缘密度 %5.1f%%   边缘均值 %5.1f" % (n, dense * 100, mean))

    # 拼一张边缘可视化
    cell = 240
    canvas = Image.new("RGB", (cell * len(REGIONS), (cell + 28) * len(imgs)), (16, 18, 22))
    d = ImageDraw.Draw(canvas)
    f = ImageFont.truetype(FONT, 20)
    for ri, (rn, *_ ) in enumerate(REGIONS):
        d.text((ri * cell + 6, 4), rn, font=f, fill=(85, 224, 200))
    for ii, (iname, im) in enumerate(imgs):
        for ri, (rn, fx, fy, fw, fh) in enumerate(REGIONS):
            c = crop(im, fx, fy, fw, fh).convert("L").resize((cell - 8, cell - 8), Image.BILINEAR)
            e = c.filter(ImageFilter.FIND_EDGES).point(lambda v: min(255, v * 3))
            canvas.paste(e.convert("RGB"), (ri * cell + 4, (ii + 1) * (cell + 28) - 24 + 4))
    p = os.path.join(OUT, "edges.png")
    canvas.save(p)
    print("\nsaved", p)


if __name__ == "__main__":
    main()
