"""把生成的模板拼成 DefaultRules.java。"""
import os

ROOT = os.path.dirname(os.path.abspath(__file__))
tpl = open(os.path.join(ROOT, "test", "templates.java.txt"), encoding="utf-8").read().strip()

java = '''package com.fish.bgmoverlay;

import java.util.ArrayList;
import java.util.List;

/**
 * 内置的默认识别规则（从四张游戏截图采样得来）。
 * 区域按屏幕比例存；模板是 16x16 灰度 + 16x16 边缘，双份。
 * 想微调就在配置页改，这里只作为“开箱可用”的起点。
 */
public final class DefaultRules {

    // 左下头像块
    static final float HEAD_X = 0.195f, HEAD_Y = 0.875f, HEAD_W = 0.075f, HEAD_H = 0.120f;
    // 右上装备槽
    static final float SLOT_X = 0.865f, SLOT_Y = 0.015f, SLOT_W = 0.130f, SLOT_H = 0.230f;
    // 底部技能位
    static final float SKILL_X = 0.505f, SKILL_Y = 0.895f, SKILL_W = 0.145f, SKILL_H = 0.100f;

__TPL__

    public static List<AutoRule> build() {
        List<AutoRule> out = new ArrayList<>();

        // 佣兵：左下有人头像 + 右上装备槽在
        AutoRule merc = new AutoRule("佣兵");
        merc.features.add(feat(HEAD_X, HEAD_Y, HEAD_W, HEAD_H, HEAD_HUMAN_G, HEAD_HUMAN_E, false));
        merc.features.add(feat(SLOT_X, SLOT_Y, SLOT_W, SLOT_H, SLOT_ON_G, SLOT_ON_E, false));
        out.add(merc);

        // 幽灵猎手：有人头像 + 没装备槽 + 技能位是空的
        AutoRule hunter = new AutoRule("幽灵猎手");
        hunter.features.add(feat(HEAD_X, HEAD_Y, HEAD_W, HEAD_H, HEAD_HUMAN_G, HEAD_HUMAN_E, false));
        hunter.features.add(feat(SLOT_X, SLOT_Y, SLOT_W, SLOT_H, SLOT_ON_G, SLOT_ON_E, true));
        hunter.features.add(feat(SKILL_X, SKILL_Y, SKILL_W, SKILL_H, SKILL_EMPTY_G, SKILL_EMPTY_E, false));
        out.add(hunter);

        // 终极英雄：有人头像 + 没装备槽 + 技能位不是空的
        AutoRule hero = new AutoRule("终极英雄");
        hero.features.add(feat(HEAD_X, HEAD_Y, HEAD_W, HEAD_H, HEAD_HUMAN_G, HEAD_HUMAN_E, false));
        hero.features.add(feat(SLOT_X, SLOT_Y, SLOT_W, SLOT_H, SLOT_ON_G, SLOT_ON_E, true));
        hero.features.add(feat(SKILL_X, SKILL_Y, SKILL_W, SKILL_H, SKILL_EMPTY_G, SKILL_EMPTY_E, true));
        out.add(hero);

        // 幽灵：没有人头像 + 没装备槽（立绘/技能长什么样都不用管）
        AutoRule ghost = new AutoRule("幽灵");
        ghost.features.add(feat(HEAD_X, HEAD_Y, HEAD_W, HEAD_H, HEAD_HUMAN_G, HEAD_HUMAN_E, true));
        ghost.features.add(feat(SLOT_X, SLOT_Y, SLOT_W, SLOT_H, SLOT_ON_G, SLOT_ON_E, true));
        out.add(ghost);

        return out;
    }

    private static AutoRule.Feature feat(float x, float y, float w, float h,
                                         String grayHex, String edgeHex, boolean negate) {
        AutoRule.Feature f = new AutoRule.Feature();
        f.fx = x;
        f.fy = y;
        f.fw = w;
        f.fh = h;
        f.negate = negate;
        int[] g = AutoRule.tplFromString(grayHex);
        if (g != null) f.tpls.add(g);
        int[] e = AutoRule.tplFromString(edgeHex);
        if (e != null) f.etpls.add(e);
        return f;
    }

    private DefaultRules() {
    }
}
'''

java = java.replace("__TPL__", tpl)
p = os.path.join(ROOT, "java", "com", "fish", "bgmoverlay", "DefaultRules.java")
with open(p, "w", encoding="utf-8") as f:
    f.write(java)
print("written", p, len(java))
