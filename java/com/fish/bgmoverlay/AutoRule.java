package com.fish.bgmoverlay;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 一条自动识别规则：屏幕上若干特征块，全部满足才算这个状态。
 * 每块可以设「要像它」或「要不像它」，一块还能存多个模板（同一区域换形态时，命中任一即可）。
 * 模板统一缩成 16x16 灰度，存成 512 位 hex。
 */
public class AutoRule {

    public static final int GRID = 16;

    /** 一个特征块。同一块区域可以有多个模板（灰度形态 + 边缘形态）。 */
    public static class Feature {
        public float fx, fy, fw, fh;
        /** 灰度模板，命中的是"颜色/明暗"。 */
        public final List<int[]> tpls = new ArrayList<>();
        /** 边缘模板，命中的是"这里有没有 UI 边框"。对背景颜色不敏感。 */
        public final List<int[]> etpls = new ArrayList<>();
        /** true = 必须「不像」这一块。 */
        public boolean negate;

        public boolean isEmpty() {
            return tpls.isEmpty() && etpls.isEmpty();
        }

        /** 给人看的一句话：在哪个角、多大、要像还是不像。 */
        public String describe() {
            double cx = fx + fw / 2.0;
            double cy = fy + fh / 2.0;
            String corner;
            if (cy < 0.34) corner = "上";
            else if (cy > 0.66) corner = "下";
            else corner = "中";
            if (cx < 0.34) corner = "左" + corner;
            else if (cx > 0.66) corner = "右" + corner;
            else corner = "中" + corner;
            int samples = tpls.size() + etpls.size();
            return (negate ? "不像" : "要像") + " · " + corner
                    + String.format(java.util.Locale.US, " %.0f%%×%.0f%%",
                    fw * 100, fh * 100)
                    + (samples > 2 ? " · 多模板" : "");
        }

        /** 返回当前画面与这块所有模板的距离。灰度和边缘两边都要像，取更差的那个。 */
        public int bestDist(int[] gray, int[] edge) {
            int bg = 255;
            int be = 255;
            if (gray != null) {
                for (int[] t : tpls) {
                    int d = mad(gray, t);
                    if (d < bg) bg = d;
                }
            }
            if (edge != null) {
                for (int[] t : etpls) {
                    int d = mad(edge, t);
                    if (d < be) be = d;
                }
            }
            if (bg == 255) return be;
            if (be == 255) return bg;
            // 只要有一边不像，这块就不算像 —— 之前取 min 导致幽灵那张乱七八糟的左下
            // 也能"像"人类头像，于是被认成佣兵。
            return Math.max(bg, be);
        }

        /** 两块区域重合度（用于判断"这是同一块区域，该合并成多模板"）。 */        public boolean sameRegion(Feature other) {
            float l = Math.max(fx, other.fx);
            float t = Math.max(fy, other.fy);
            float r = Math.min(fx + fw, other.fx + other.fw);
            float b = Math.min(fy + fh, other.fy + other.fh);
            if (r <= l || b <= t) return false;
            float inter = (r - l) * (b - t);
            float uni = fw * fh + other.fw * other.fh - inter;
            return uni > 0 && inter / uni > 0.6f;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("fx", fx);
                o.put("fy", fy);
                o.put("fw", fw);
                o.put("fh", fh);
                o.put("neg", negate);
                JSONArray garr = new JSONArray();
                for (int[] t : tpls) garr.put(tplToString(t));
                o.put("tpls", garr);
                JSONArray earr = new JSONArray();
                for (int[] t : etpls) earr.put(tplToString(t));
                o.put("etpls", earr);
            } catch (JSONException ignored) {
            }
            return o;
        }

        public static Feature fromJson(JSONObject o) {
            if (o == null) return null;
            Feature f = new Feature();
            f.fx = (float) o.optDouble("fx", 0);
            f.fy = (float) o.optDouble("fy", 0);
            f.fw = (float) o.optDouble("fw", 0.1);
            f.fh = (float) o.optDouble("fh", 0.1);
            f.negate = o.optBoolean("neg", false);

            JSONArray garr = o.optJSONArray("tpls");
            if (garr != null) {
                for (int i = 0; i < garr.length(); i++) {
                    int[] t = tplFromString(garr.optString(i, ""));
                    if (t != null) f.tpls.add(t);
                }
            }
            JSONArray earr = o.optJSONArray("etpls");
            if (earr != null) {
                for (int i = 0; i < earr.length(); i++) {
                    int[] t = tplFromString(earr.optString(i, ""));
                    if (t != null) f.etpls.add(t);
                }
            }
            if (f.isEmpty()) {
                int[] t = tplFromString(o.optString("tpl", ""));
                if (t != null) f.tpls.add(t);
            }
            return f;
        }
    }

    public String name = "";
    /** 命中后播放哪个分组；空字符串 = 只切状态不切歌。 */
    public String groupName = "";
    public boolean enabled = true;
    public final List<Feature> features = new ArrayList<>();

    public AutoRule() {
    }

    public AutoRule(String name) {
        this.name = name;
    }

    public boolean isEmpty() {
        return features.isEmpty();
    }

    /** 全部特征都满足才算命中。 */
    public boolean matches(int tolerance) {
        if (features.isEmpty()) return false;
        for (Feature f : features) {
            if (f.isEmpty()) return false;
            int[] g = AutoCapture.grab(f.fx, f.fy, f.fw, f.fh);
            if (g == null) return false;
            int[] e = f.etpls.isEmpty()
                    ? null : AutoCapture.grabEdge(f.fx, f.fy, f.fw, f.fh);
            int d = f.bestDist(g, e);
            if (f.negate) {
                if (d <= tolerance) return false;
            } else {
                if (d > tolerance) return false;
            }
        }
        return true;
    }

    /** 给界面用的简短描述。 */
    public String featureSummary() {
        if (features.isEmpty()) return "没有特征";
        int pos = 0;
        int neg = 0;
        int extra = 0;
        for (Feature f : features) {
            if (f.negate) neg++;
            else pos++;
            extra += Math.max(0, f.tpls.size() + f.etpls.size() - 1);
        }
        StringBuilder sb = new StringBuilder();
        sb.append(pos).append(" 个要像");
        if (neg > 0) sb.append(" · ").append(neg).append(" 个不像");
        if (extra > 0) sb.append(" · 多模板 ").append(extra);
        return sb.toString();
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("name", name);
            o.put("group", groupName);
            o.put("en", enabled);
            JSONArray arr = new JSONArray();
            for (Feature f : features) arr.put(f.toJson());
            o.put("feats", arr);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static AutoRule fromJson(JSONObject o) {
        if (o == null) return null;
        AutoRule r = new AutoRule(o.optString("name", "状态"));
        r.groupName = o.optString("group", "");
        r.enabled = o.optBoolean("en", true);

        JSONArray arr = o.optJSONArray("feats");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                Feature f = Feature.fromJson(arr.optJSONObject(i));
                if (f != null && !f.tpls.isEmpty()) r.features.add(f);
            }
        }
        // 兼容 1.6 的单模板格式
        if (r.features.isEmpty() && o.has("tpl")) {
            Feature f = new Feature();
            f.fx = (float) o.optDouble("fx", 0);
            f.fy = (float) o.optDouble("fy", 0);
            f.fw = (float) o.optDouble("fw", 0.1);
            f.fh = (float) o.optDouble("fh", 0.1);
            int[] t = tplFromString(o.optString("tpl", ""));
            if (t != null) {
                f.tpls.add(t);
                r.features.add(f);
            }
        }
        return r;
    }

    public static String tplToString(int[] tpl) {
        StringBuilder sb = new StringBuilder(tpl.length * 2);
        for (int v : tpl) {
            int x = Math.max(0, Math.min(255, v));
            sb.append(Character.forDigit(x >> 4, 16));
            sb.append(Character.forDigit(x & 0xF, 16));
        }
        return sb.toString();
    }

    public static int[] tplFromString(String s) {
        if (s == null || s.length() < GRID * GRID * 2) return null;
        int[] out = new int[GRID * GRID];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(s.charAt(i * 2), 16);
            int lo = Character.digit(s.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) return null;
            out[i] = hi * 16 + lo;
        }
        return out;
    }

    /** 平均绝对差，0 最像，255 最不像。 */
    public static int mad(int[] a, int[] b) {
        if (a == null || b == null || a.length != b.length) return 255;
        long sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += Math.abs(a[i] - b[i]);
        }
        return (int) (sum / a.length);
    }
}
