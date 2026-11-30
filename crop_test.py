"""把四张截图的左下状态栏、右侧按键区、底部技能区裁出来拼一张对比图。"""
import os
from PIL import Image, ImageDraw, ImageFont

FONT = r"C:\Windows\Fonts\msyhbd.ttc"
IMG = [
    ("1_图1", r"C:\Users\Administrator\.dsh\attachments\v1\objects\10\10a2c13a6f6e1c3d051fdb7ab7ac13f282e473a32f7a5eafc704fba9086a95b0"),
    ("2_图2", r"C:\Users\Administrator\.dsh\attachments\v1\objects\ad\ad9c38a64ee9b5566f8cfa6d87c19970a06458971b3123d5d303208479de2a92"),
    ("3_图3", r"C:\Users\Administrator\.dsh\attachments\v1\objects\7c\7c69d611ec088c51b6b6b76ebc30c5a6b136edbe38f0ec10f6df0d32bba493a8"),
    ("4_图4", r"C:\Users\Administrator\.dsh\attachments\v1\objects\b9\b940e051332e03656905edf36a4ebef28ae1454560d615ae23cedaf8b5818f14"),
]

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "test")
os.makedirs(OUT, exist_ok=True)


def load(path):
    im = Image.open(path).convert("RGB")
    return im


def crop_region(im, fx, fy, fw, fh):
    w, h = im.size
    box = (int(fx * w), int(fy * h), int((fx + fw) * w), int((fy + fh) * h))
    return im.crop(box)


def main():
    rows = []
    for name, path in IMG:
        im = load(path)
        print(name, im.size)
        left = crop_region(im, 0.16, 0.76, 0.16, 0.22).resize((420, 260), Image.LANCZOS)
        right = crop_region(im, 0.74, 0.42, 0.22, 0.42).resize((420, 420), Image.LANCZOS)
        bottom = crop_region(im, 0.38, 0.80, 0.24, 0.16).resize((520, 200), Image.LANCZOS)
        top = crop_region(im, 0.72, 0.00, 0.28, 0.22).resize((420, 200), Image.LANCZOS)

        strip = Image.new("RGB", (2040, 440), (20, 22, 26))
        d = ImageDraw.Draw(strip)
        f = ImageFont.truetype(FONT, 26)
        d.text((10, 8), name, font=f, fill=(255, 255, 255))
        strip.paste(left, (10, 50))
        d.text((10, 356), "左下状态栏", font=f, fill=(85, 224, 200))
        strip.paste(top, (540, 50))
        d.text((540, 256), "右上装备槽", font=f, fill=(85, 224, 200))
        strip.paste(right, (970, 10))
        d.text((970, 436 - 30), "右侧按键", font=f, fill=(85, 224, 200))
        strip.paste(bottom, (1400, 50))
        d.text((1400, 256), "底部技能位", font=f, fill=(85, 224, 200))
        rows.append(strip)

    out = Image.new("RGB", (2040, 440 * len(rows) + 10), (12, 14, 18))
    y = 0
    for r in rows:
        out.paste(r, (0, y))
        y += 440 + 10
    p = os.path.join(OUT, "regions.png")
    out.save(p)
    print("saved", p, out.size)


if __name__ == "__main__":
    main()
