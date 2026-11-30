package com.fish.bgmoverlay;

import org.json.JSONException;
import org.json.JSONObject;

/** 一首歌：内容 URI + 显示名 + 起播点（毫秒）+ 可选自己的悬浮钮。 */
public class Track {
    public String uri;
    public String title;
    public long startMs;

    /** 是否单独给这首歌一个悬浮钮，点一下直接播它。 */
    public boolean showFloat = false;
    /**
     * 响度均衡系数：测出来这首歌比参考低多少 dB，就乘多少。
     * 1 = 不改；小于 1 = 这首偏响，压下来。
     */
    public float gain = 1f;
    /** 测出来的原始电平（RMS），-1 = 还没测。 */
    public float rms = -1f;
    /** 这个单曲钮的位置比例，横竖屏各一套，-1 = 没摆过。 */
    public float px = -1f, py = -1f;
    public float lx = -1f, ly = -1f;

    public Track(String uri, String title, long startMs) {
        this.uri = uri;
        this.title = title;
        this.startMs = Math.max(0, startMs);
    }

    /** 这个方向有没有摆过位置。 */
    public boolean hasPos(boolean landscape) {
        return landscape ? (lx >= 0f || ly >= 0f) : (px >= 0f || py >= 0f);
    }

    public float posX(boolean landscape) {
        if (landscape) return lx >= 0f ? lx : px;
        return px;
    }

    public float posY(boolean landscape) {
        if (landscape) return ly >= 0f ? ly : py;
        return py;
    }

    public void setPos(boolean landscape, float x, float y) {
        if (landscape) {
            lx = x;
            ly = y;
        } else {
            px = x;
            py = y;
        }
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("uri", uri);
            o.put("title", title);
            o.put("start", startMs);
            o.put("float", showFloat);
            o.put("gain", gain);
            o.put("rms", rms);
            o.put("px", px);
            o.put("py", py);
            o.put("lx", lx);
            o.put("ly", ly);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static Track fromJson(JSONObject o) {
        if (o == null) return null;
        String uri = o.optString("uri", "");
        if (uri.isEmpty()) return null;
        Track t = new Track(uri, o.optString("title", "未命名"), o.optLong("start", 0));
        t.showFloat = o.optBoolean("float", false);
        t.gain = (float) o.optDouble("gain", 1);
        t.rms = (float) o.optDouble("rms", -1);
        t.px = (float) o.optDouble("px", -1);
        t.py = (float) o.optDouble("py", -1);
        t.lx = (float) o.optDouble("lx", -1);
        t.ly = (float) o.optDouble("ly", -1);
        return t;
    }

    public Track copy() {
        Track t = new Track(uri, title, startMs);
        t.showFloat = showFloat;
        t.gain = gain;
        t.rms = rms;
        t.px = px;
        t.py = py;
        t.lx = lx;
        t.ly = ly;
        return t;
    }
}
