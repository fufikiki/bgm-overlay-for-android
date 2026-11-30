package com.fish.bgmoverlay;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 一个分组：名字 + 循环模式 + 里面的歌 + 悬浮钮位置（横竖屏各一套比例）。 */
public class Group {

    public static final int LOOP_LIST = 0;
    public static final int LOOP_ONE = 1;
    public static final int LOOP_SHUFFLE = 2;

    public String name;
    public int loopMode = LOOP_LIST;
    public boolean showFloat = true;
    /** 上次放到第几首（组钮标签显示它）。 */
    public int lastIndex = 0;

    /** 竖屏位置比例（0..1），-1 = 没摆过。 */
    public float px = -1f, py = -1f;
    /** 横屏位置比例。 */
    public float lx = -1f, ly = -1f;

    public final List<Track> tracks = new ArrayList<>();

    public Group(String name) {
        this.name = name;
    }

    public static String modeName(int mode) {
        if (mode == LOOP_ONE) return "单曲循环";
        if (mode == LOOP_SHUFFLE) return "随机";
        return "列表循环";
    }

    public static String modeShort(int mode) {
        if (mode == LOOP_ONE) return "单曲";
        if (mode == LOOP_SHUFFLE) return "随机";
        return "列表";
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

    /** 当前该显示的曲名：正放的是这组就用正在播的，否则用上次那首。 */
    public String displayTrack(PlayerCore core) {
        if (tracks.isEmpty()) return "空";
        int idx = lastIndex;
        if (core != null && core.currentGroupName() != null && core.currentGroupName().equals(name)) {
            int cur = core.currentIndex();
            if (cur >= 0 && cur < tracks.size()) idx = cur;
        }
        if (idx < 0 || idx >= tracks.size()) idx = 0;
        return tracks.get(idx).title;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("name", name);
            o.put("loop", loopMode);
            o.put("float", showFloat);
            o.put("last", lastIndex);
            o.put("px", px);
            o.put("py", py);
            o.put("lx", lx);
            o.put("ly", ly);
            JSONArray arr = new JSONArray();
            for (Track t : tracks) arr.put(t.toJson());
            o.put("tracks", arr);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static Group fromJson(JSONObject o) {
        if (o == null) return null;
        Group g = new Group(o.optString("name", "未命名分组"));
        g.loopMode = o.optInt("loop", LOOP_LIST);
        g.showFloat = o.optBoolean("float", true);
        g.lastIndex = o.optInt("last", 0);
        g.px = (float) o.optDouble("px", -1);
        g.py = (float) o.optDouble("py", -1);
        g.lx = (float) o.optDouble("lx", -1);
        g.ly = (float) o.optDouble("ly", -1);
        JSONArray arr = o.optJSONArray("tracks");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                Track t = Track.fromJson(arr.optJSONObject(i));
                if (t != null) g.tracks.add(t);
            }
        }
        return g;
    }
}
