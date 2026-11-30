package com.fish.bgmoverlay;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 配置存储：分组（组名/循环模式/曲目/悬浮钮位置）+ 悬浮按钮外观。 */
public final class TrackStore {

    private static final String SP = "bgm_overlay";

    /** 新格式：分组数组。 */
    public static final String KEY_GROUPS = "groups";
    /** 旧格式（1.2 及以前）：扁平曲目数组，首次读取时迁移掉。 */
    private static final String KEY_OLD_TRACKS = "tracks";

    public static final String KEY_SIZE = "btn_size_px";
    public static final String KEY_ALPHA = "btn_alpha";
    public static final String KEY_LOCKED = "btn_locked";
    public static final String KEY_SHOW_PAUSE = "show_pause";
    public static final String KEY_SHOW_NAME = "show_name";
    public static final String KEY_SERVICE_ON = "service_on";
    /** 响度均衡总开关。 */
    public static final String KEY_NORM_ON = "norm_on";

    /** 自动识别：规则列表 + 总开关 + 判定阈值 */
    public static final String KEY_AUTO_RULES = "auto_rules";
    public static final String KEY_AUTO_ON = "auto_on";
    public static final String KEY_AUTO_TOL = "auto_tol";
    /** 识别状态小窗（是否显示 + 横竖屏位置） */
    public static final String KEY_SHOW_STATE = "show_state";
    public static final String KEY_STATE_PX = "st_px";
    public static final String KEY_STATE_PY = "st_py";
    public static final String KEY_STATE_LX = "st_lx";
    public static final String KEY_STATE_LY = "st_ly";

    /** 总暂停钮的位置（比例，横竖屏各一套）。 */
    public static final String KEY_PAUSE_PX = "pause_px";
    public static final String KEY_PAUSE_PY = "pause_py";
    public static final String KEY_PAUSE_LX = "pause_lx";
    public static final String KEY_PAUSE_LY = "pause_ly";
    /** 旧版暂停钮的像素坐标，迁移用。 */
    private static final String KEY_PAUSE_X_OLD = "pause_x";
    private static final String KEY_PAUSE_Y_OLD = "pause_y";

    private TrackStore() {
    }

    public static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    // ---------------- 分组 ----------------

    public static List<Group> loadGroups(Context c) {
        SharedPreferences p = sp(c);
        List<Group> out = new ArrayList<>();
        String raw = p.getString(KEY_GROUPS, null);
        if (raw != null) {
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    Group g = Group.fromJson(arr.optJSONObject(i));
                    if (g != null) out.add(g);
                }
            } catch (Exception ignored) {
            }
            return out;
        }
        // 首次升级：把旧版扁平曲目包成一个“默认分组”
        Group migrated = migrateOldTracks(c);
        if (migrated != null) {
            out.add(migrated);
            saveGroups(c, out);
        }
        return out;
    }

    private static Group migrateOldTracks(Context c) {
        String raw = sp(c).getString(KEY_OLD_TRACKS, null);
        if (raw == null) return null;
        Group g = new Group("默认分组");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                Track t = Track.fromJson(arr.optJSONObject(i));
                if (t != null) g.tracks.add(t);
            }
        } catch (Exception ignored) {
        }
        sp(c).edit().remove(KEY_OLD_TRACKS).apply();
        if (g.tracks.isEmpty()) return null;
        return g;
    }

    public static void saveGroups(Context c, List<Group> groups) {
        JSONArray arr = new JSONArray();
        for (Group g : groups) arr.put(g.toJson());
        sp(c).edit().putString(KEY_GROUPS, arr.toString()).apply();
    }

    public static Group findByPosition(Context c, String name) {
        for (Group g : loadGroups(c)) {
            if (g.name.equals(name)) return g;
        }
        return null;
    }

    // ---------------- 自动识别 ----------------

    public static List<AutoRule> loadRules(Context c) {
        List<AutoRule> out = new ArrayList<>();
        String raw = sp(c).getString(KEY_AUTO_RULES, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                AutoRule r = AutoRule.fromJson(arr.optJSONObject(i));
                if (r != null) out.add(r);
            }
        } catch (Throwable ignored) {
        }
        // 第一次打开、还没有任何规则时，铺上内置的四条
        if (out.isEmpty() && !sp(c).getBoolean("defaults_seeded", false)) {
            out = DefaultRules.build();
            saveRules(c, out);
            sp(c).edit().putBoolean("defaults_seeded", true).apply();
        }
        return out;
    }

    public static void saveRules(Context c, List<AutoRule> rules) {
        JSONArray arr = new JSONArray();
        for (AutoRule r : rules) arr.put(r.toJson());
        sp(c).edit().putString(KEY_AUTO_RULES, arr.toString()).apply();
    }

    /** 判定阈值：16x16 灰度平均绝对差小于它就当命中。 */
    public static int autoTolerance(Context c) {
        return sp(c).getInt(KEY_AUTO_TOL, 38);
    }

    // ---------------- 外观 ----------------

    public static float getVolume(Context c) {
        return sp(c).getFloat("volume", 1f);
    }

    /** 响度均衡开着吗。 */
    public static boolean normOn(Context c) {
        return sp(c).getBoolean(KEY_NORM_ON, false);
    }

    // ---------------- 时间 ----------------

    /** 把毫秒格式化成 1:23.4 / 12.3 这种，方便人读和重新输入。 */
    public static String fmtTime(long ms) {
        if (ms < 0) ms = 0;
        long totalSec = ms / 1000;
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        double s = (ms % 60000) / 1000.0;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%04.1f", h, m, s);
        }
        if (m > 0) {
            return String.format(Locale.US, "%d:%04.1f", m, s);
        }
        return String.format(Locale.US, "%.1f", s);
    }

    /** 解析 "1:23.5" / "83.5" / "1:02:03" 这类输入，失败返回 -1。 */
    public static long parseTime(String input) {
        if (input == null) return -1;
        String s = input.trim().replace('：', ':').replace("，", ".").replace(',', '.');
        s = s.replace("秒", "").replace("s", "").replace("S", "").trim();
        if (s.isEmpty()) return 0;
        if (s.startsWith(":")) s = "0" + s;
        String[] parts = s.split(":");
        double sec;
        try {
            if (parts.length == 1) {
                sec = Double.parseDouble(parts[0]);
            } else if (parts.length == 2) {
                sec = Long.parseLong(parts[0].trim()) * 60 + Double.parseDouble(parts[1]);
            } else if (parts.length == 3) {
                sec = Long.parseLong(parts[0].trim()) * 3600
                        + Long.parseLong(parts[1].trim()) * 60
                        + Double.parseDouble(parts[2]);
            } else {
                return -1;
            }
        } catch (NumberFormatException e) {
            return -1;
        }
        if (sec < 0) return -1;
        return Math.round(sec * 1000);
    }
}
