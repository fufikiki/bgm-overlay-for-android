"""按代码里的真实尺寸/颜色画 UI 示意图（不是截图，因为本机跑不了 Android）。"""
import os
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(ROOT, "preview")
os.makedirs(OUT, exist_ok=True)

BG = (14, 17, 22)
CARD = (23, 27, 34)
CARD2 = (32, 38, 49)
LINE = (42, 49, 64)
TEXT = (233, 238, 245)
DIM = (147, 160, 180)
ACCENT = (85, 224, 200)
DANGER = (255, 107, 107)
WARN = (255, 178, 94)

FONT = r"C:\Windows\Fonts\msyh.ttc"
FONT_B = r"C:\Windows\Fonts\msyhbd.ttc"


def f(size, bold=False):
    return ImageFont.truetype(FONT_B if bold else FONT, size)


def rr(d, box, r, fill=None, outline=None, w=1):
    d.rounded_rectangle(box, radius=r, fill=fill, outline=outline, width=w)


def slider(d, x, y, w, frac):
    rr(d, [x, y, x + w, y + 12], 6, fill=(50, 58, 72))
    rr(d, [x, y, x + int(w * frac), y + 12], 6, fill=ACCENT)
    cx = x + int(w * frac)
    d.ellipse([cx - 26, y - 20, cx + 26, y + 32], fill=ACCENT)


def checkbox(d, x, y, checked):
    rr(d, [x, y, x + 42, y + 42], 8, outline=(120, 132, 150), w=3)
    if checked:
        d.line([(x + 10, y + 22), (x + 18, y + 31), (x + 32, y + 12)], fill=ACCENT, width=6)


def chip(d, x, y, text, on=False, color=TEXT, size=28):
    tw = d.textlength(text, font=f(size))
    rr(d, [x, y, x + tw + 44, y + 58], 20,
       fill=(27, 58, 56) if on else (34, 42, 54),
       outline=ACCENT if on else None, w=2)
    d.text((x + 22, y + 12), text, font=f(size), fill=ACCENT if on else color)
    return x + tw + 44 + 12


def play_btn(d, cx, cy, r, playing=False, active=False, label=None):
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=(22, 26, 36))
    d.ellipse([cx - r + 7, cy - r + 7, cx + r - 7, cy + r - 7], fill=(36, 41, 54))
    ring = ACCENT if active else (205, 210, 220)
    d.ellipse([cx - r + 3, cy - r + 3, cx + r - 3, cy + r - 3], outline=ring,
              width=6 if active else 4)
    if playing:
        d.rounded_rectangle([cx - 11, cy - 17, cx - 4, cy + 17], radius=4, fill=(236, 244, 255))
        d.rounded_rectangle([cx + 4, cy - 17, cx + 11, cy + 17], radius=4, fill=(236, 244, 255))
    else:
        d.polygon([(cx - 8, cy - 17), (cx - 8, cy + 17), (cx + 17, cy)], fill=(236, 244, 255))


def capsule(d, x, cy, size, label, active=False, playing=False, fs=26):
    """圆 + 右边一条标签，和 App 里的组钮同构。"""
    r = size // 2
    tx = x + r
    tw = d.textlength(label, font=f(fs))
    lx = tx + r + 2
    rr(d, [lx, cy - 30, lx + tw + 52, cy + 30], 30, fill=(22, 26, 36))
    d.text((lx + 26, cy - 17), label, font=f(fs),
           fill=ACCENT if active else (238, 244, 252))
    play_btn(d, tx, cy, r, playing=playing, active=active)
    return lx + tw + 52


def make_config():
    W, H = 1080, 2760
    img = Image.new("RGB", (W, H), BG)
    d = ImageDraw.Draw(img)
    x = 48

    d.text((x, 84), "BGM 悬浮播放器", font=f(72, True), fill=TEXT)
    d.text((x, 186), "歌曲分进小组，每组在游戏里对应一颗钮。", font=f(34), fill=DIM)
    d.text((x, 236), "点钮展开歌单，点歌开播；暂停用总暂停钮。", font=f(34), fill=DIM)

    def group_card(y, name, mode, songs, mode_on):
        h = 300 + len(songs) * 150 + 60
        rr(d, [x, y, W - x, y + h], 54, fill=CARD, outline=(26, 35, 48), w=3)
        d.text((x + 28, y + 30), name, font=f(42, True), fill=TEXT)
        cx = W - x - 60
        cy = y + 26
        for label, color in [("删组", DANGER), ("改名", TEXT)]:
            tw = d.textlength(label, font=f(26))
            rr(d, [cx - tw - 34, cy, cx, cy + 54], 18, fill=(34, 42, 54))
            d.text((cx - tw - 17, cy + 12), label, font=f(26), fill=color)
            cx = cx - tw - 48
        d.text((x + 28, y + 96), "组内播放：" + mode, font=f(28), fill=DIM)
        mx = x + 28
        my = y + 136
        for m in ["单曲", "列表", "随机"]:
            mx = chip(d, mx, my, m, on=(m == mode_on))
        sy = y + 214
        for i, (t, start) in enumerate(songs):
            rr(d, [x + 20, sy, W - x - 20, sy + 140], 34, fill=CARD2)
            play_btn(d, x + 20 + 50, sy + 70, 34)
            d.text((x + 118, sy + 26), t, font=f(34), fill=TEXT)
            d.text((x + 118, sy + 78), "起播 " + start, font=f(26), fill=DIM)
            tx = W - x - 60
            for label in ["删", "改"]:
                tw = d.textlength(label, font=f(26))
                rr(d, [tx - tw - 30, sy + 44, tx, sy + 98], 18, fill=(34, 42, 54))
                d.text((tx - tw - 15, sy + 56), label, font=f(26),
                       fill=DANGER if label == "删" else TEXT)
                tx = tx - tw - 44
            sy += 158
        rr(d, [x + 20, sy + 4, W - x - 20, sy + 78], 32, fill=(26, 31, 40), outline=LINE, w=2)
        d.text((W // 2 - 140, sy + 18), "＋ 添加歌曲到这个组", font=f(30), fill=ACCENT)
        return y + h + 18

    y = 320
    y = group_card(y, "战斗", "列表循环", [
        ("战场女武神 - 主题曲", "1:23.5"),
        ("突击 - 主题", "0:00"),
        ("Boss 战 - 终曲", "0:42.0"),
    ], "列表")
    y = group_card(y, "日常", "随机", [
        ("雨落 - 钢琴", "0:00"),
        ("旧街角 - 吉他", "0:18.5"),
    ], "随机")

    rr(d, [x, y, W - x, y + 96], 36, fill=(26, 31, 40), outline=LINE, w=2)
    d.text((W // 2 - 120, y + 26), "＋ 新建分组", font=f(32), fill=ACCENT)
    y += 130

    # 悬浮按钮卡片
    h = 640
    rr(d, [x, y, W - x, y + h], 54, fill=CARD, outline=(26, 35, 48), w=3)
    d.text((x + 28, y + 30), "悬浮按钮", font=f(40, True), fill=TEXT)
    d.text((x + 28, y + 104), "按钮大小  64 dp", font=f(30), fill=DIM)
    slider(d, x + 28, y + 158, W - 2 * x - 56, 0.43)
    d.text((x + 28, y + 226), "不透明度  55%", font=f(30), fill=DIM)
    slider(d, x + 28, y + 280, W - 2 * x - 56, 0.55)
    checkbox(d, x + 28, y + 352, False)
    d.text((x + 90, y + 352), "锁定位置（锁定后不能拖动、不能缩放）", font=f(30), fill=TEXT)
    checkbox(d, x + 28, y + 420, True)
    d.text((x + 90, y + 420), "显示总暂停钮", font=f(30), fill=TEXT)
    checkbox(d, x + 28, y + 488, True)
    d.text((x + 90, y + 488), "在组钮上显示“组名 · 曲名”", font=f(30), fill=TEXT)
    y += h + 26

    d.text((x, y), "悬浮按钮运行中 · 正在播放：战斗 / 战场女武神 - 主题曲", font=f(26), fill=ACCENT)
    rr(d, [x, y + 52, W - x, y + 172], 42, fill=ACCENT)
    txt = "关闭悬浮窗"
    tw = d.textlength(txt, font=f(40, True))
    d.text(((W - tw) / 2, y + 88), txt, font=f(40, True), fill=(7, 33, 29))
    return img


def make_overlay():
    W, H = 1080, 2340
    img = Image.new("RGB", (W, H), (10, 12, 18))
    d = ImageDraw.Draw(img)

    # 假游戏画面
    for y in range(H):
        t = y / H
        d.line([(0, y), (W, y)], fill=(int(18 + 26 * t), int(22 + 18 * t), int(30 + 30 * t)))
    d.rectangle([0, 0, W, 170], fill=(12, 15, 21))
    d.text((56, 56), "GAME", font=f(44, True), fill=(60, 68, 84))
    rr(d, [80, H - 400, 470, H - 344], 18, fill=(40, 46, 58))
    rr(d, [80, H - 400, 360, H - 344], 18, fill=(200, 90, 90))
    for i in range(5):
        cx = 790 + i * 58
        d.ellipse([cx - 24, H - 408, cx + 24, H - 360], fill=(52, 60, 74))

    d.text((56, 200), "组钮 + 展开的歌单", font=f(56, True), fill=(210, 220, 235))
    d.text((56, 276), "点组钮展开，点歌名开播，点外面收起", font=f(30), fill=(150, 162, 180))

    # 组钮 1（战斗，展开中）
    gx = 70
    gy = 520
    gsize = 124
    capsule(d, gx, gy, gsize, "战斗 · 第3号曲", active=True, playing=True)

    # 展开的面板
    px = gx
    py = gy + gsize // 2 + 40
    pw = 600
    rows = [("战场女武神 - 主题曲", True), ("突击 - 主题", False), ("Boss 战 - 终曲", False)]
    ph = 46 + len(rows) * 76 + 20
    rr(d, [px, py, px + pw, py + ph], 30, fill=(18, 22, 30), outline=(42, 49, 64), w=3)
    d.text((px + 26, py + 20), "战斗", font=f(26, True), fill=ACCENT)
    d.text((px + 26 + d.textlength("战斗", font=f(26, True)) + 22, py + 20),
           "列表循环", font=f(22), fill=DIM)
    for i, (t, cur) in enumerate(rows):
        ry = py + 62 + i * 76
        if cur:
            rr(d, [px + 12, ry, px + pw - 12, ry + 66], 18, fill=(20, 44, 43))
            d.polygon([(px + 30, ry + 22), (px + 30, ry + 44), (px + 48, ry + 33)], fill=ACCENT)
            tx = px + 58
        else:
            tx = px + 30
        d.text((tx, ry + 14), t, font=f(26), fill=ACCENT if cur else TEXT)

    # 组钮 2（日常）
    capsule(d, gx, py + ph + 80, gsize, "日常 · 雨落")

    # 总暂停钮（右下角）
    cx, cy, r = W - 130, H - 470, 66
    play_btn(d, cx, cy, r, playing=True)
    d.text((cx - 34, cy + r + 18), "总暂停", font=f(24), fill=(150, 162, 180))

    return img


def watermark(img, text):
    d = ImageDraw.Draw(img)
    tw = d.textlength(text, font=f(30))
    d.text((img.width - tw - 44, img.height - 66), text, font=f(30), fill=(255, 255, 255))


def main():
    cfg = make_config()
    watermark(cfg, "示意图 · 尺寸颜色取自实际代码")
    p = os.path.join(OUT, "config-page.png")
    cfg.resize((540, 1380), Image.LANCZOS).save(p)
    print("saved", p)

    ov = make_overlay()
    watermark(ov, "示意图 · 非真实截图")
    p2 = os.path.join(OUT, "overlay-on-game.png")
    ov.resize((540, 1170), Image.LANCZOS).save(p2)
    print("saved", p2)


if __name__ == "__main__":
    main()
