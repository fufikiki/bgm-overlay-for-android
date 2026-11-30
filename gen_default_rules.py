"""从四张游戏截图里采样，生成 App 内置的默认识别规则（Java 常量）。"""
import os
from PIL import Image

IMG = {
    "g1": r"C:\Users\Administrator\.dsh\attachments\v1\objects\10\10a2c13a6f6e1c3d051fdb7ab7ac13f282e473a32f7a5eafc704fba9086a95b0",
    "g2": r"C:\Users\Administrator\.dsh\attachments\v1\objects\ad\ad9c38a64ee9b5566f8cfa6d87c19970a06458971b3123d5d303208479de2a92",
    "g3": r"C:\Users\Administrator\.dsh\attachments\v1\objects\7c\7c69d611ec088c51b6b6b76ebc30c5a6b136edbe38f0ec10f6df0d32bba493a8",
    "g4": r"C:\Users\Administrator\.dsh\attachments\v1\objects\b9\b940e051332e03656905edf36a4ebef28ae1454560d615ae23cedaf8b5818f14",
}

# 区域（屏幕比例）
HEAD = (0.200, 0.855, 0.075, 0.135)
SLOT = (0.872, 0.020, 0.124, 0.210)
SKILL = (0.500, 0.895, 0.140, 0.100)

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "test")
os.makedirs(OUT, exist_ok=True)


def crop(im, r):
    fx, fy, fw, fh = r
    w, h = im.size
    return im.crop((int(fx * w), int(fy * h), int((fx + fw) * w), int((fy + fh) * h)))


def gray_grid(im, r, n=16):
    g = crop(im, r).convert("L").resize((n, n), Image.BILINEAR)
    return list(g.getdata())


def edge_grid(im, r, n=16, src=32):
    g = crop(im, r).convert("L").resize((src, src), Image.BILINEAR)
    px = list(g.getdata())
    out = []
    for y in range(n):
        for x in range(n):
            acc = 0
            cnt = 0
            for dy in range(2):
                for dx in range(2):
                    pxx = x * 2 + dx
                    pyy = y * 2 + dy
                    if pxx < 1 or pxx >= src - 1 or pyy < 1 or pyy >= src - 1:
                        continue
                    gx = px[pyy * src + pxx + 1] - px[pyy * src + pxx - 1]
                    gy = px[(pyy + 1) * src + pxx] - px[(pyy - 1) * src + pxx]
                    acc += min(255, abs(gx) + abs(gy))
                    cnt += 1
            out.append(acc // cnt if cnt else 0)
    return out


def hexs(vals):
    return "".join("%02x" % max(0, min(255, v)) for v in vals)


def main():
    imgs = {k: Image.open(v).convert("RGB") for k, v in IMG.items()}

    parts = []
    for name, img, region in [
        ("HEAD_HUMAN", "g3", HEAD),
        ("SLOT_ON", "g4", SLOT),
        ("SKILL_EMPTY", "g2", SKILL),
        ("SKILL_ON", "g1", SKILL),
        ("HEAD_EMPTY", "g1", HEAD),
    ]:
        im = imgs[img]
        g = gray_grid(im, region)
        e = edge_grid(im, region)
        parts.append("    static final String %s_G = \"%s\";" % (name, hexs(g)))
        parts.append("    static final String %s_E = \"%s\";" % (name, hexs(e)))

    java = "\n".join(parts)
    p = os.path.join(OUT, "templates.java.txt")
    with open(p, "w", encoding="utf-8") as f:
        f.write(java)
    print("saved", p)

    # 顺便打印四个区域在每张图上的采样亮度，确认区域选得对
    for rn, r in [("HEAD", HEAD), ("SLOT", SLOT), ("SKILL", SKILL)]:
        print("\n[%s] 平均亮度" % rn)
        for k, im in imgs.items():
            vals = gray_grid(im, r)
            print("  %s  %3d" % (k, sum(vals) // len(vals)))


if __name__ == "__main__":
    main()
