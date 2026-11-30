"""先大范围裁，看清楚每个 UI 到底落在哪。"""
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
os.makedirs(OUT, exist_ok=True)


def crop(im, fx, fy, fw, fh, tw, th):
    w, h = im.size
    box = (int(fx * w), int(fy * h), int((fx + fw) * w), int((fy + fh) * h))
    return im.crop(box).resize((tw, th), Image.LANCZOS)


def main():
    # 左下角整块（含摇杆 + 角色栏）
    canvas = Image.new("RGB", (1200, 300 * len(IMG)), (16, 18, 22))
    d = ImageDraw.Draw(canvas)
    f = ImageFont.truetype(FONT, 24)
    for i, (n, p) in enumerate(IMG):
        im = Image.open(p).convert("RGB")
        c = crop(im, 0.14, 0.85, 0.22, 0.15, 1180, 280)
        canvas.paste(c, (10, i * 300))
        d.text((14, i * 300 + 4), n, font=f, fill=(0, 0, 0))
    canvas.save(os.path.join(OUT, "probe_left.png"))
    print("left ok")

    # 右下角（手雷 / 换弹 / 跳跃）
    canvas = Image.new("RGB", (1200, 300 * len(IMG)), (16, 18, 22))
    d = ImageDraw.Draw(canvas)
    for i, (n, p) in enumerate(IMG):
        im = Image.open(p).convert("RGB")
        c = crop(im, 0.78, 0.30, 0.22, 0.45, 1180, 340)
        canvas.paste(c, (10, i * 300))
        d.text((14, i * 300 + 4), n, font=f, fill=(0, 0, 0))
    canvas.save(os.path.join(OUT, "probe_right.png"))
    print("right ok")

    # 右上角（装备槽）
    canvas = Image.new("RGB", (1200, 220 * len(IMG)), (16, 18, 22))
    d = ImageDraw.Draw(canvas)
    for i, (n, p) in enumerate(IMG):
        im = Image.open(p).convert("RGB")
        c = crop(im, 0.78, 0.00, 0.22, 0.22, 1180, 200)
        canvas.paste(c, (10, i * 220))
        d.text((14, i * 220 + 4), n, font=f, fill=(0, 0, 0))
    canvas.save(os.path.join(OUT, "probe_topright.png"))
    print("topright ok")


if __name__ == "__main__":
    main()
