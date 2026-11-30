"""把默认规则的 16x16 模板还原成图，确认框到了什么。"""
import os
from PIL import Image, ImageDraw, ImageFont

FONT = r"C:\Windows\Fonts\msyhbd.ttc"
IMG = {
    "图1幽灵": r"C:\Users\Administrator\.dsh\attachments\v1\objects\10\10a2c13a6f6e1c3d051fdb7ab7ac13f282e473a32f7a5eafc704fba9086a95b0",
    "图2": r"C:\Users\Administrator\.dsh\attachments\v1\objects\ad\ad9c38a64ee9b5566f8cfa6d87c19970a06458971b3123d5d303208479de2a92",
    "图3": r"C:\Users\Administrator\.dsh\attachments\v1\objects\7c\7c69d611ec088c51b6b6b76ebc30c5a6b136edbe38f0ec10f6df0d32bba493a8",
    "图4佣兵": r"C:\Users\Administrator\.dsh\attachments\v1\objects\b9\b940e051332e03656905edf36a4ebef28ae1454560d615ae23cedaf8b5818f14",
}
REGIONS = [
    ("头像", 0.195, 0.875, 0.075, 0.120),
    ("装备槽", 0.865, 0.015, 0.130, 0.230),
    ("技能位", 0.505, 0.895, 0.145, 0.100),
]
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "test")

cell = 190
canvas = Image.new("RGB", (cell * len(REGIONS) + 10, (cell + 30) * len(IMG) + 10), (16, 18, 22))
d = ImageDraw.Draw(canvas)
f = ImageFont.truetype(FONT, 20)
for ri, (rn, *_r) in enumerate(REGIONS):
    d.text((10 + ri * cell, 4), rn, font=f, fill=(85, 224, 200))

for ii, (iname, path) in enumerate(IMG.items()):
    im = Image.open(path).convert("RGB")
    w, h = im.size
    d.text((4, 30 + ii * (cell + 30) + 4), iname, font=f, fill=(255, 255, 255))
    for ri, (rn, fx, fy, fw, fh) in enumerate(REGIONS):
        c = im.crop((int(fx * w), int(fy * h), int((fx + fw) * w), int((fy + fh) * h)))
        # 左边原样，右边 16x16 灰度还原
        big = c.resize((cell - 8, cell - 8), Image.LANCZOS)
        small = c.convert("L").resize((16, 16), Image.BILINEAR).resize((cell - 8, cell - 8), Image.NEAREST).convert("RGB")
        combo = Image.new("RGB", ((cell - 8), cell - 8), (0, 0, 0))
        combo.paste(big.crop((0, 0, (cell - 8) // 2, cell - 8)), (0, 0))
        combo.paste(small.crop((0, 0, (cell - 8) // 2, cell - 8)), ((cell - 8) // 2, 0))
        canvas.paste(combo, (10 + ri * cell, 30 + ii * (cell + 30)))

p = os.path.join(OUT, "default_tpl_check.png")
canvas.save(p)
print("saved", p, canvas.size)
