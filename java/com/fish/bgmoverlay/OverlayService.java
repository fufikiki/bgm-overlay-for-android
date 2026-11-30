package com.fish.bgmoverlay;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 常驻前台服务：
 * 每个分组一颗组钮（圆 + “组名 · 曲名”），点开是组内歌单；
 * 外加一颗总暂停钮。横竖屏各记一套位置。
 */
public class OverlayService extends Service implements PlayerCore.Listener {

    private static final String TAG = "BgmOverlayService";

    public static final String ACTION_SHOW = "com.fish.bgmoverlay.action.SHOW";
    public static final String ACTION_HIDE = "com.fish.bgmoverlay.action.HIDE";
    public static final String ACTION_TOGGLE = "com.fish.bgmoverlay.action.TOGGLE";
    public static final String ACTION_PAUSE = "com.fish.bgmoverlay.action.PAUSE";
    public static final String ACTION_NEXT = "com.fish.bgmoverlay.action.NEXT";
    public static final String ACTION_REFRESH = "com.fish.bgmoverlay.action.REFRESH";
    public static final String ACTION_ARM_AUTO = "com.fish.bgmoverlay.action.ARM_AUTO";

    private static final String CHANNEL_ID = "bgm_overlay";
    private static final int NOTI_ID = 4101;

    private static final int KIND_GROUP = 0;
    private static final int KIND_PAUSE = 1;
    private static final int KIND_STATUS = 2;
    private static final int KIND_TRACK = 3;

    /** 一颗单曲钮：点一下直接播这首歌。 */
    private static final class TrackBtn {
        final OverlayButtonView view;
        final WindowManager.LayoutParams lp;
        final String group;
        final int idx;

        TrackBtn(OverlayButtonView view, WindowManager.LayoutParams lp, String group, int idx) {
            this.view = view;
            this.lp = lp;
            this.group = group;
            this.idx = idx;
        }
    }

    private static volatile boolean running;

    public static boolean isRunning() {
        return running;
    }

    private SharedPreferences prefs;
    private WindowManager wm;
    private DisplayManager dm;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private PlayerCore core;

    private final List<Group> groups = new ArrayList<>();
    private final List<OverlayButtonView> groupBtns = new ArrayList<>();
    private final List<WindowManager.LayoutParams> groupLps = new ArrayList<>();
    private final List<String> groupNames = new ArrayList<>();
    private final List<TrackBtn> trackBtns = new ArrayList<>();

    /** 双击检测：上一颗组钮按下的时刻和编号。 */
    private long lastGroupTapMs;
    private int lastGroupTapIdx = -1;

    private OverlayButtonView pauseBtn;
    private WindowManager.LayoutParams pauseLp;

    /** 识别状态小窗。 */
    private TextView statusView;
    private WindowManager.LayoutParams statusLp;
    private String statusText = "—";
    private long lastHitAt;
    private long scanCount;

    private LinearLayout panel;
    private WindowManager.LayoutParams panelLp;
    private String panelGroup;

    private int sizePx;
    private int touchSlop;
    private boolean landscape;

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {
        }

        @Override
        public void onDisplayRemoved(int displayId) {
        }

        @Override
        public void onDisplayChanged(int displayId) {
            ui.postDelayed(OverlayService.this::onScreenChanged, 120);
        }
    };

    // ---------------- 生命周期 ----------------

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = TrackStore.sp(this);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        core = PlayerCore.get(this);
        core.addListener(this);
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        landscape = screenW() > screenH();
        if (dm != null) {
            dm.registerDisplayListener(displayListener, ui);
        }
        createChannel();
        Notification n = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTI_ID, n);
            }
        } catch (Throwable t) {
            Log.w(TAG, "startForeground with mediaPlayback type failed, retry plain", t);
            try {
                startForeground(NOTI_ID, n);
            } catch (Throwable ignored) {
            }
        }
        running = true;
        prefs.edit().putBoolean(TrackStore.KEY_SERVICE_ON, true).apply();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_SHOW : intent.getAction();
        if (action == null) action = ACTION_SHOW;

        if (ACTION_HIDE.equals(action)) {
            core.stop();
            hideOverlay();
            prefs.edit().putBoolean(TrackStore.KEY_SERVICE_ON, false).apply();
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
            stopSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_SHOW.equals(action)) {
            core.refreshFromStore();
            showOverlay();
        } else if (ACTION_TOGGLE.equals(action)) {
            core.togglePlayPause();
        } else if (ACTION_PAUSE.equals(action)) {
            core.pause();
        } else if (ACTION_NEXT.equals(action)) {
            core.next();
        } else if (ACTION_ARM_AUTO.equals(action)) {
            armCapture();
        } else if (ACTION_REFRESH.equals(action)) {
            core.refreshFromStore();
            core.setVolume(TrackStore.getVolume(this));
            if (pauseBtn != null) {
                pauseBtn.setVisibility(prefs.getBoolean(TrackStore.KEY_SHOW_PAUSE, true)
                        ? View.VISIBLE : View.GONE);
            }
            int size = prefs.getInt(TrackStore.KEY_SIZE, dp(64));
            if (sizePx != size && pauseLp != null) resizeAll(size);
            boolean showState = prefs.getBoolean(TrackStore.KEY_SHOW_STATE, true);
            if (!showState) {
                removeStatusBadge();
            } else if (statusView == null && pauseBtn != null) {
                buildStatusBadge();
            }
            buildGroupButtons();
        }
        updateNotification();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        stopAutoLoop();
        AutoCapture.release();
        if (dm != null) {
            try {
                dm.unregisterDisplayListener(displayListener);
            } catch (Throwable ignored) {
            }
        }
        core.removeListener(this);
        hideOverlay();
        core.stop();
        prefs.edit().putBoolean(TrackStore.KEY_SERVICE_ON, false).apply();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------------- 悬浮窗 ----------------

    private boolean hasOverlayPermission() {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
    }

    /**
     * 按钮上要不要写字。
     * 以前这是个可关的开关，关掉后钮只剩一个圆，很容易以为"字丢了"。
     * 现在恒定显示：字就是按钮的标识，不该有隐形开关。
     */
    private boolean showName() {
        return true;
    }

    private void showOverlay() {
        if (!hasOverlayPermission()) {
            Toast.makeText(this, "还差「显示在其他应用上层」权限，回配置页打开", Toast.LENGTH_LONG).show();
            return;
        }
        sizePx = clamp(prefs.getInt(TrackStore.KEY_SIZE, dp(64)), dp(36), dp(120));
        landscape = screenW() > screenH();

        if (pauseBtn == null) {
            int ps = Math.max(dp(30), (int) (sizePx * 0.56f));
            pauseBtn = new OverlayButtonView(this, OverlayButtonView.KIND_PLAY);
            pauseLp = baseLp(ps, ps, 0, 0);
            pauseBtn.setOnTouchListener(new DragHandler(KIND_PAUSE, -1));
            pauseBtn.setVisibility(prefs.getBoolean(TrackStore.KEY_SHOW_PAUSE, true)
                    ? View.VISIBLE : View.GONE);
            placePause(pauseLp);
            wm.addView(pauseBtn, pauseLp);
        }

        applyStyles();
        buildGroupButtons();
        buildStatusBadge();

        int shown = groupBtns.size();
        int singles = trackBtns.size();
        String tip;
        if (shown == 0 && singles == 0) {
            tip = "还没有显示中的分组，去配置页建一个";
        } else if (singles > 0) {
            tip = "组钮 " + shown + " 颗 · 单曲钮 " + singles + " 颗（点一下直接播）";
        } else {
            tip = "组钮 " + shown + " 颗。单击展开歌单，双击播第一首";
        }
        Toast.makeText(this, tip, Toast.LENGTH_SHORT).show();
    }

    private void hideOverlay() {
        closePanel();
        removeStatusBadge();
        for (OverlayButtonView v : groupBtns) {
            try {
                wm.removeView(v);
            } catch (Throwable ignored) {
            }
        }
        groupBtns.clear();
        groupLps.clear();
        groupNames.clear();
        groups.clear();
        for (TrackBtn b : trackBtns) {
            try {
                wm.removeView(b.view);
            } catch (Throwable ignored) {
            }
        }
        trackBtns.clear();

        if (pauseBtn != null) {
            try {
                wm.removeView(pauseBtn);
            } catch (Throwable ignored) {
            }
            pauseBtn = null;
        }
    }

    /** 按分组重建组钮。 */
    private void buildGroupButtons() {
        if (wm == null) return;
        if (pauseBtn == null) return;

        for (OverlayButtonView v : groupBtns) {
            try {
                wm.removeView(v);
            } catch (Throwable ignored) {
            }
        }
        groupBtns.clear();
        groupLps.clear();
        groupNames.clear();
        groups.clear();
        for (TrackBtn b : trackBtns) {
            try {
                wm.removeView(b.view);
            } catch (Throwable ignored) {
            }
        }
        trackBtns.clear();

        groups.addAll(TrackStore.loadGroups(this));
        sizePx = clamp(prefs.getInt(TrackStore.KEY_SIZE, dp(64)), dp(36), dp(120));
        landscape = screenW() > screenH();

        int n = 0;
        for (Group g : groups) {
            if (!g.showFloat) continue;
            int w = sizePx;
            OverlayButtonView v = new OverlayButtonView(this, OverlayButtonView.KIND_PLAY);
            String labelText = g.name + " · " + g.displayTrack(core);
            v.setLabel(showName() ? labelText : null);
            WindowManager.LayoutParams lp = baseLp(w, sizePx, 0, 0);
            placeGroup(n, g, lp);
            v.setContentDescription(g.name);
            v.setOnTouchListener(new DragHandler(KIND_GROUP, groupBtns.size()));
            try {
                wm.addView(v, lp);
            } catch (Throwable e) {
                Log.w(TAG, "add group button failed", e);
                continue;
            }
            groupBtns.add(v);
            groupLps.add(lp);
            groupNames.add(g.name);
            n++;
        }
        buildTrackButtons();
        applyStyles();
        updateGroupState();
    }

    /** 给勾了「单独悬浮」的歌各建一颗钮，点一下直接播。 */
    private void buildTrackButtons() {
        for (Group g : groups) {
            int inGroup = 0;
            for (int i = 0; i < g.tracks.size(); i++) {
                Track t = g.tracks.get(i);
                if (!t.showFloat) continue;
                int w = sizePx;

                OverlayButtonView v = new OverlayButtonView(this, OverlayButtonView.KIND_PLAY);
                v.setLabel(showName() ? t.title : null);
                WindowManager.LayoutParams lp = baseLp(w, sizePx, 0, 0);
                placeTrack(inGroup, g, t, lp);
                v.setContentDescription(g.name + " 的 " + t.title);
                final TrackBtn btn = new TrackBtn(v, lp, g.name, i);
                v.setOnTouchListener(new DragHandler(KIND_TRACK, trackBtns.size()));
                try {
                    wm.addView(v, lp);
                } catch (Throwable e) {
                    Log.w(TAG, "add track button failed", e);
                    continue;
                }
                trackBtns.add(btn);
                inGroup++;
            }
        }
    }

    private void placeTrack(int orderInGroup, Group g, Track t, WindowManager.LayoutParams lp) {
        int sw = screenW();
        int sh = screenH();
        lp.height = sizePx;
        if (t.hasPos(landscape)) {
            lp.x = Math.round(t.posX(landscape) * sw);
            lp.y = Math.round(t.posY(landscape) * sh);
        } else {
            // 没摆过：贴着所属组的组钮往下排
            int baseY = (int) (sh * 0.30f);
            int groupOrder = 0;
            for (Group o : groups) {
                if (o == g) break;
                if (o.showFloat) groupOrder++;
            }
            lp.x = dp(10);
            lp.y = baseY + groupOrder * (sizePx + dp(10))
                    + (orderInGroup + 1) * (sizePx + dp(6));
        }
        lp.x = clamp(lp.x, 0, Math.max(0, sw - lp.width));
        lp.y = clamp(lp.y, 0, Math.max(0, sh - lp.height));
    }

    private WindowManager.LayoutParams baseLp(int w, int h, int x, int y) {
        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                w, h, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = x;
        lp.y = y;
        return lp;
    }

    private int labelWidth(int size, Group g, boolean showName) {
        if (!showName) return size;
        return labelWidthFor(size, g.name + " · " + g.displayTrack(core));
    }

    private int labelWidthFor(int size, String text) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(Math.max(dp(10), size * 0.3f));
        p.setFakeBoldText(true);
        float tw = p.measureText(text);
        return size + dp(6) + (int) Math.min(tw + dp(18), dp(160));
    }

    private void placeGroup(int order, Group g, WindowManager.LayoutParams lp) {
        int sw = screenW();
        int sh = screenH();
        lp.height = sizePx;
        if (g.hasPos(landscape)) {
            lp.x = Math.round(g.posX(landscape) * sw);
            lp.y = Math.round(g.posY(landscape) * sh);
        } else {
            lp.x = dp(10);
            lp.y = (int) (sh * 0.30f) + order * (sizePx + dp(10));
        }
        lp.x = clamp(lp.x, 0, Math.max(0, sw - lp.width));
        lp.y = clamp(lp.y, 0, Math.max(0, sh - lp.height));
    }

    private void placePause(WindowManager.LayoutParams lp) {
        int sw = screenW();
        int sh = screenH();
        float fx = prefs.getFloat(landscape ? TrackStore.KEY_PAUSE_LX : TrackStore.KEY_PAUSE_PX, -1f);
        float fy = prefs.getFloat(landscape ? TrackStore.KEY_PAUSE_LY : TrackStore.KEY_PAUSE_PY, -1f);
        if (fx >= 0f && fy >= 0f) {
            lp.x = Math.round(fx * sw);
            lp.y = Math.round(fy * sh);
        } else if (landscape) {
            lp.x = sw - lp.width - dp(14);
            lp.y = sh - lp.height - dp(14);
        } else {
            lp.x = sw - lp.width - dp(14);
            lp.y = (int) (sh * 0.62f);
        }
        lp.x = clamp(lp.x, 0, Math.max(0, sw - lp.width));
        lp.y = clamp(lp.y, 0, Math.max(0, sh - lp.height));
    }

    private void applyStyles() {
        boolean locked = prefs.getBoolean(TrackStore.KEY_LOCKED, false);
        float a = prefs.getInt(TrackStore.KEY_ALPHA, 55) / 100f;
        for (OverlayButtonView v : groupBtns) {
            v.setLocked(locked);
            v.updateAlpha(a);
        }
        for (TrackBtn b : trackBtns) {
            b.view.setLocked(locked);
            b.view.updateAlpha(a);
        }
        if (pauseBtn != null) {
            pauseBtn.setLocked(locked);
            pauseBtn.updateAlpha(a);
            pauseBtn.setVisibility(prefs.getBoolean(TrackStore.KEY_SHOW_PAUSE, true)
                    ? View.VISIBLE : View.GONE);
        }
    }

    private String trackTitle(TrackBtn b) {
        for (Group g : groups) {
            if (g.name.equals(b.group) && b.idx >= 0 && b.idx < g.tracks.size()) {
                return g.tracks.get(b.idx).title;
            }
        }
        return "";
    }

    private void resizeAll(int newSize) {
        sizePx = clamp(newSize, dp(36), dp(120));
        int ps = Math.max(dp(30), (int) (sizePx * 0.56f));
        if (pauseLp != null && pauseBtn != null) {
            pauseLp.width = ps;
            pauseLp.height = ps;
            try {
                wm.updateViewLayout(pauseBtn, pauseLp);
            } catch (Throwable ignored) {
            }
        }
        for (int i = 0; i < groupBtns.size(); i++) {
            Group g = groupAt(i);
            if (g == null) continue;
            WindowManager.LayoutParams lp = groupLps.get(i);
            lp.width = sizePx;
            lp.height = sizePx;
            lp.x = clamp(lp.x, 0, Math.max(0, screenW() - sizePx));
            try {
                wm.updateViewLayout(groupBtns.get(i), lp);
            } catch (Throwable ignored) {
            }
        }
        for (TrackBtn b : trackBtns) {
            b.lp.width = sizePx;
            b.lp.height = sizePx;
            b.lp.x = clamp(b.lp.x, 0, Math.max(0, screenW() - sizePx));
            try {
                wm.updateViewLayout(b.view, b.lp);
            } catch (Throwable ignored) {
            }
        }
        prefs.edit().putInt(TrackStore.KEY_SIZE, sizePx).apply();
    }

    private Group groupAt(int i) {
        if (i < 0 || i >= groupNames.size()) return null;
        return groupByName(groupNames.get(i));
    }

    private Group groupByName(String name) {
        if (name == null) return null;
        for (Group g : groups) {
            if (g.name.equals(name)) return g;
        }
        return null;
    }

    private Track findTrack(String group, int idx) {
        Group g = groupByName(group);
        if (g == null || idx < 0 || idx >= g.tracks.size()) return null;
        return g.tracks.get(idx);
    }

    private WindowManager.LayoutParams groupLpFor(String name) {
        for (int i = 0; i < groupNames.size(); i++) {
            if (groupNames.get(i).equals(name)) return groupLps.get(i);
        }
        return null;
    }

    // ---------------- 组钮状态 ----------------

    private void updateGroupState() {
        boolean showName = showName();
        boolean locked = prefs.getBoolean(TrackStore.KEY_LOCKED, false);
        String curGroup = core.currentGroupName();
        boolean live = core.isPlaying() || core.isPausedState();

        for (int i = 0; i < groupBtns.size(); i++) {
            Group g = groupAt(i);
            if (g == null) continue;
            boolean isCur = live && g.name.equals(curGroup);
            groupBtns.get(i).setActive(isCur);
            groupBtns.get(i).setPlaying(core.isPlaying() && g.name.equals(curGroup));
            groupBtns.get(i).setLocked(locked);
            String label = showName ? (g.name + " · " + g.displayTrack(core)) : null;
            groupBtns.get(i).setLabel(label);
            int w = sizePx;
            WindowManager.LayoutParams lp = groupLps.get(i);
            if (lp.width != w) {
                lp.width = w;
                lp.x = clamp(lp.x, 0, Math.max(0, screenW() - w));
                try {
                    wm.updateViewLayout(groupBtns.get(i), lp);
                } catch (Throwable ignored) {
                }
            }
        }
        if (pauseBtn != null) {
            pauseBtn.setPlaying(core.isPlaying());
        }
        for (TrackBtn b : trackBtns) {
            boolean isCur = live && b.group.equals(curGroup) && core.currentIndex() == b.idx;
            b.view.setActive(isCur);
            b.view.setPlaying(core.isPlaying() && isCur);
        }
    }

    /** 组钮：单击展开歌单，双击直接播第一首。 */
    private void handleGroupTap(int idx) {
        Group g = groupAt(idx);
        if (g == null) return;
        long now = android.os.SystemClock.uptimeMillis();
        boolean dbl = lastGroupTapIdx == idx && (now - lastGroupTapMs) < 340;
        lastGroupTapMs = dbl ? 0 : now;
        lastGroupTapIdx = idx;
        if (dbl) {
            closePanel();
            if (g.tracks.isEmpty()) {
                Toast.makeText(this, "「" + g.name + "」还没有歌", Toast.LENGTH_SHORT).show();
                return;
            }
            Group fresh = TrackStore.findByPosition(this, g.name);
            core.startGroup(fresh != null ? fresh : g, 0);
        } else {
            togglePanel(g);
        }
    }

    /** 单曲钮：点一下直接播这首歌。 */
    private void playTrackButton(int btnIdx) {
        if (btnIdx < 0 || btnIdx >= trackBtns.size()) return;
        TrackBtn b = trackBtns.get(btnIdx);
        Group fresh = TrackStore.findByPosition(this, b.group);
        if (fresh == null) fresh = groupByName(b.group);
        if (fresh == null || b.idx < 0 || b.idx >= fresh.tracks.size()) return;
        closePanel();
        core.startGroup(fresh, b.idx);
    }

    // ---------------- 展开的歌单 ----------------

    private void togglePanel(Group g) {
        if (g == null) return;
        if (g.name.equals(panelGroup)) {
            closePanel();
        } else {
            openPanel(g);
        }
    }

    private void openPanel(Group g) {
        closePanel();
        int sw = screenW();
        int sh = screenH();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF012161E);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), 0xFF2A3140);
        root.setBackground(bg);
        root.setPadding(dp(10), dp(9), dp(10), dp(6));

        TextView title = new TextView(this);
        title.setText(g.name + "   " + Group.modeName(g.loopMode));
        title.setTextColor(0xFF55E0C8);
        title.setTextSize(12.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(title);

        ScrollView sc = new ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        sc.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        listLp.topMargin = dp(4);
        list.setLayoutParams(listLp);

        if (g.tracks.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("（这个组还没有歌）");
            empty.setTextColor(0xFF93A0B4);
            empty.setTextSize(12);
            empty.setPadding(dp(6), dp(10), dp(6), dp(10));
            list.addView(empty);
        }

        boolean live = core.isPlaying() || core.isPausedState();
        boolean sameGroup = live && g.name.equals(core.currentGroupName());
        for (int i = 0; i < g.tracks.size(); i++) {
            final int idx = i;
            Track t = g.tracks.get(i);
            boolean cur = sameGroup && core.currentIndex() == i;

            TextView row = new TextView(this);
            row.setText((cur ? "▶ " : "   ") + t.title);
            row.setTextColor(cur ? 0xFF55E0C8 : 0xFFE9EEF5);
            row.setTextSize(13);
            row.setSingleLine(true);
            row.setEllipsize(TextUtils.TruncateAt.END);
            row.setPadding(dp(6), dp(9), dp(6), dp(9));
            row.setBackgroundColor(cur ? 0x1F55E0C8 : 0x00000000);
            row.setOnClickListener(v -> {
                Group fresh = TrackStore.findByPosition(OverlayService.this, g.name);
                core.startGroup(fresh != null ? fresh : g, idx);
                closePanel();
            });
            list.addView(row);
        }

        sc.addView(list);
        root.addView(sc);

        root.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                closePanel();
            }
            return false;
        });

        int rows = Math.max(1, Math.min(g.tracks.size(), 9));
        int h = dp(34) + rows * dp(38) + dp(12);
        h = Math.min(h, (int) (sh * 0.62f));
        int w = Math.min(dp(230), (int) (sw * 0.8f));

        panelLp = baseLp(w, h, 0, 0);
        panelLp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;

        WindowManager.LayoutParams glp = groupLpFor(g.name);
        int gx = glp != null ? glp.x : dp(10);
        int gy = glp != null ? glp.y : (int) (sh * 0.4f);
        int gh = glp != null ? glp.height : sizePx;

        int px = gx;
        int py = gy + gh + dp(8);
        if (py + h > sh - dp(8)) {
            py = gy - h - dp(8);
        }
        px = clamp(px, 0, Math.max(0, sw - w));
        py = clamp(py, 0, Math.max(0, sh - h));
        panelLp.x = px;
        panelLp.y = py;

        panel = root;
        panelGroup = g.name;
        try {
            wm.addView(panel, panelLp);
        } catch (Throwable e) {
            Log.w(TAG, "add panel failed", e);
            panel = null;
            panelGroup = null;
        }
    }

    private void closePanel() {
        if (panel != null) {
            try {
                wm.removeView(panel);
            } catch (Throwable ignored) {
            }
        }
        panel = null;
        panelGroup = null;
    }

    // ---------------- 横竖屏 ----------------

    private void onScreenChanged() {
        boolean nowLand = screenW() > screenH();
        // DisplayListener 不只在旋转时回调：刷新率、亮度变化都会触发。
        // 只有横竖真的换了才重建虚显，否则会一直释放/重建，永远拿不到帧。
        boolean rotated = (nowLand != landscape);
        landscape = nowLand;
        closePanel();
        for (int i = 0; i < groupBtns.size(); i++) {
            Group g = groupAt(i);
            if (g == null) continue;
            WindowManager.LayoutParams lp = groupLps.get(i);
            placeGroup(i, g, lp);
            try {
                wm.updateViewLayout(groupBtns.get(i), lp);
            } catch (Throwable ignored) {
            }
        }
        for (TrackBtn b : trackBtns) {
            Track t = findTrack(b.group, b.idx);
            Group gg = groupByName(b.group);
            if (t == null || gg == null) continue;
            int inGroup = 0;
            for (int i = 0; i < gg.tracks.size() && i < b.idx; i++) {
                if (gg.tracks.get(i).showFloat) inGroup++;
            }
            placeTrack(inGroup, gg, t, b.lp);
            try {
                wm.updateViewLayout(b.view, b.lp);
            } catch (Throwable ignored) {
            }
        }
        if (pauseBtn != null && pauseLp != null) {
            placePause(pauseLp);
            try {
                wm.updateViewLayout(pauseBtn, pauseLp);
            } catch (Throwable ignored) {
            }
        }
        if (statusView != null && statusLp != null) {
            placeStatus(statusLp);
            try {
                wm.updateViewLayout(statusView, statusLp);
            } catch (Throwable ignored) {
            }
        }
        if (rotated && autoOn && AutoCapture.isReady()) {
            // 不在这里重建：旋转过程中系统正忙，createVirtualDisplay 很容易失败。
            // 交给 AutoCapture 在连续拿不到帧时自己重建。
            Log.d(TAG, "screen rotated, session will self-heal if frames stop");
        }
    }

    // ---------------- 触摸 ----------------

    private final class DragHandler implements View.OnTouchListener {
        private final int kind;
        private final int btnIdx;

        private float downRawX, downRawY;
        private int startX, startY, startSize;
        private int startMainSize;
        private float span0;
        private boolean dragged, scaled, longFired;
        private final Runnable longPress;

        DragHandler(int kind, int btnIdx) {
            this.kind = kind;
            this.btnIdx = btnIdx;
            longPress = () -> {
                if (!dragged && !scaled) {
                    longFired = true;
                    if (kind == KIND_PAUSE) {
                        openConfig();
                    } else if (kind == KIND_STATUS) {
                        // 状态窗长按直接进配置页（以前是锁按钮，太容易误触）
                        openConfig();
                    } else {
                        toggleLock();
                    }
                }
            };
        }

        private WindowManager.LayoutParams lp() {
            if (kind == KIND_PAUSE) return pauseLp;
            if (kind == KIND_STATUS) return statusLp;
            if (kind == KIND_TRACK) {
                if (btnIdx < 0 || btnIdx >= trackBtns.size()) return null;
                return trackBtns.get(btnIdx).lp;
            }
            if (btnIdx < 0 || btnIdx >= groupLps.size()) return null;
            return groupLps.get(btnIdx);
        }

        /** 状态窗是 TextView，不是 OverlayButtonView —— 不能硬转，转了就崩。 */
        private void feedback(View v, boolean down) {
            if (v instanceof OverlayButtonView) {
                ((OverlayButtonView) v).pressFeedback(down);
            }
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            WindowManager.LayoutParams lp = lp();
            if (lp == null) return false;
            boolean locked = prefs.getBoolean(TrackStore.KEY_LOCKED, false);

            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    feedback(v, true);
                    downRawX = e.getRawX();
                    downRawY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    startSize = lp.width;
                    startMainSize = sizePx;
                    span0 = 0f;
                    dragged = scaled = longFired = false;
                    ui.removeCallbacks(longPress);
                    ui.postDelayed(longPress, 560);
                    return true;

                case MotionEvent.ACTION_POINTER_DOWN:
                    if (!locked && e.getPointerCount() >= 2) {
                        span0 = span(e);
                        startSize = lp.width;
                        scaled = true;
                        ui.removeCallbacks(longPress);
                    }
                    return true;

                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downRawX;
                    float dy = e.getRawY() - downRawY;
                    if (!dragged && Math.hypot(dx, dy) > touchSlop) {
                        dragged = true;
                        ui.removeCallbacks(longPress);
                    }
                    if (locked && kind != KIND_STATUS) return true;
                    if (e.getPointerCount() >= 2 && span0 > 1f && kind == KIND_PAUSE) {
                        // 双指缩放：改的是全局按钮大小，所有钮一起变
                        float s = span(e) / span0;
                        resizeAll(Math.round(startMainSize * s));
                        return true;
                    }
                    lp.x = startX + (int) dx;
                    lp.y = startY + (int) dy;
                    lp.x = clamp(lp.x, 0, Math.max(0, screenW() - lp.width));
                    lp.y = clamp(lp.y, 0, Math.max(0, screenH() - lp.height));
                    wm.updateViewLayout(v, lp);
                    return true;
                }

                case MotionEvent.ACTION_POINTER_UP:
                    span0 = 0f;
                    scaled = false;
                    return true;

                case MotionEvent.ACTION_UP: {
                    ui.removeCallbacks(longPress);
                    feedback(v, false);
                    WindowManager.LayoutParams cur = lp();
                    if (!dragged && !longFired) {
                        if (kind == KIND_PAUSE) {
                            core.togglePlayPause();
                        } else if (kind == KIND_GROUP) {
                            handleGroupTap(btnIdx);
                        } else if (kind == KIND_TRACK) {
                            playTrackButton(btnIdx);
                        } else if (kind == KIND_STATUS) {
                            onStatusTap();
                        }
                        // KIND_STATUS：只显示，不响应单击
                    }
                    if (cur != null) savePos(kind, btnIdx, cur.x, cur.y);
                    return true;
                }

                case MotionEvent.ACTION_CANCEL: {
                    ui.removeCallbacks(longPress);
                    feedback(v, false);
                    WindowManager.LayoutParams cur = lp();
                    if (cur != null) savePos(kind, btnIdx, cur.x, cur.y);
                    return true;
                }
            }
            return false;
        }
    }

    private void savePos(int kind, int btnIdx, int x, int y) {
        int sw = Math.max(1, screenW());
        int sh = Math.max(1, screenH());
        float fx = Math.max(0f, Math.min(1f, x / (float) sw));
        float fy = Math.max(0f, Math.min(1f, y / (float) sh));

        if (kind == KIND_PAUSE) {
            SharedPreferences.Editor ed = prefs.edit();
            if (landscape) {
                ed.putFloat(TrackStore.KEY_PAUSE_LX, fx);
                ed.putFloat(TrackStore.KEY_PAUSE_LY, fy);
            } else {
                ed.putFloat(TrackStore.KEY_PAUSE_PX, fx);
                ed.putFloat(TrackStore.KEY_PAUSE_PY, fy);
            }
            ed.apply();
            return;
        }

        if (kind == KIND_STATUS) {
            SharedPreferences.Editor ed = prefs.edit();
            if (landscape) {
                ed.putFloat(TrackStore.KEY_STATE_LX, fx);
                ed.putFloat(TrackStore.KEY_STATE_LY, fy);
            } else {
                ed.putFloat(TrackStore.KEY_STATE_PX, fx);
                ed.putFloat(TrackStore.KEY_STATE_PY, fy);
            }
            ed.apply();
            return;
        }

        if (kind == KIND_TRACK) {
            if (btnIdx < 0 || btnIdx >= trackBtns.size()) return;
            TrackBtn b = trackBtns.get(btnIdx);
            List<Group> all = TrackStore.loadGroups(this);
            for (Group g : all) {
                if (!g.name.equals(b.group)) continue;
                if (b.idx >= 0 && b.idx < g.tracks.size()) {
                    g.tracks.get(b.idx).setPos(landscape, fx, fy);
                }
                break;
            }
            TrackStore.saveGroups(this, all);
            return;
        }

        if (btnIdx < 0 || btnIdx >= groupNames.size()) return;
        String name = groupNames.get(btnIdx);
        List<Group> all = TrackStore.loadGroups(this);
        for (Group g : all) {
            if (g.name.equals(name)) {
                g.setPos(landscape, fx, fy);
                break;
            }
        }
        TrackStore.saveGroups(this, all);
    }

    private void toggleLock() {
        boolean locked = !prefs.getBoolean(TrackStore.KEY_LOCKED, false);
        prefs.edit().putBoolean(TrackStore.KEY_LOCKED, locked).apply();
        applyStyles();
        Toast.makeText(this, locked ? "已锁定：按钮不会再被拖动" : "已解锁：可以拖动和缩放",
                Toast.LENGTH_SHORT).show();
    }

    private void openConfig() {
        Intent i = new Intent(this, ConfigActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            startActivity(i);
        } catch (Throwable t) {
            Log.w(TAG, "openConfig failed", t);
        }
    }

    private int screenW() {
        if (Build.VERSION.SDK_INT >= 30) {
            return wm.getCurrentWindowMetrics().getBounds().width();
        }
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        //noinspection deprecation
        wm.getDefaultDisplay().getRealMetrics(m);
        return m.widthPixels;
    }

    private int screenH() {
        if (Build.VERSION.SDK_INT >= 30) {
            return wm.getCurrentWindowMetrics().getBounds().height();
        }
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        //noinspection deprecation
        wm.getDefaultDisplay().getRealMetrics(m);
        return m.heightPixels;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float span(MotionEvent e) {
        if (e.getPointerCount() < 2) return 0f;
        float dx = e.getX(0) - e.getX(1);
        float dy = e.getY(0) - e.getY(1);
        return (float) Math.hypot(dx, dy);
    }

    // ---------------- 播放状态 ----------------

    @Override
    public void onPlayerState(boolean playing, boolean paused, String groupName, int index, String title) {
        updateGroupState();
        updateNotification();
    }

    @Override
    public void onPlayerError(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        updateNotification();
    }

    // ---------------- 通知 ----------------

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "BGM 悬浮播放器",
                NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("悬浮按钮与播放控制");
        ch.setShowBadge(false);
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
    }

    private PendingIntent servicePi(String action, int code) {
        Intent i = new Intent(this, OverlayService.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, code, i, flags);
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, ConfigActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent piOpen = PendingIntent.getActivity(this, 0, open, flags);

        boolean playing = core.isPlaying();
        String title;
        if (playing) {
            String g = core.currentGroupName();
            title = "正在播放：" + (g == null ? core.currentTitle() : g + " / " + core.currentTitle());
        } else {
            title = "悬浮按钮待命";
        }
        String text = playing ? "点组钮换歌，点暂停钮停" : "点组钮展开歌单";

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(piOpen)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC);

        b.addAction(new Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this,
                        playing ? R.drawable.ic_pause : R.drawable.ic_play),
                playing ? "暂停" : "继续",
                servicePi(ACTION_TOGGLE, 11)).build());
        b.addAction(new Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_next),
                "下一首",
                servicePi(ACTION_NEXT, 12)).build());
        b.addAction(new Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_close),
                "关闭悬浮窗",
                servicePi(ACTION_HIDE, 13)).build());
        return b.build();
    }

    // ---------------- 自动识别 ----------------

    private boolean autoOn;
    private String lastState;
    /** 上一次自动切组的时刻，避免反复切。 */
    private long lastAutoSwitchAt;
    private final java.util.Random autoRandom = new java.util.Random();

    private final Runnable autoTick = new Runnable() {
        @Override
        public void run() {
            if (!autoOn) return;
            try {
                checkAutoState();
            } catch (Throwable t) {
                Log.w(TAG, "auto tick failed", t);
            }
            ui.postDelayed(this, 500);
        }
    };

    /** 点状态小窗：没在识别就开起来，已经在识别就什么也不做。 */
    private void onStatusTap() {
        if (autoOn && AutoCapture.isReady()) {
            // 已经在识别，点了也不动
            return;
        }
        if (AutoCapture.pendingData() != null) {
            Toast.makeText(this, "启动自动识别…", Toast.LENGTH_SHORT).show();
            armCapture();
        } else {
            Toast.makeText(this, "还没授权屏幕捕获，去配置页点「申请授权」", Toast.LENGTH_LONG).show();
            openConfig();
        }
    }

    private void armCapture() {
        android.content.Intent data = AutoCapture.pendingData();
        int rc = AutoCapture.pendingResultCode();
        if (data == null) {
            Log.w(TAG, "arm: no pending request");
            Toast.makeText(this, "没收到投屏授权，回配置页重来", Toast.LENGTH_SHORT).show();
            return;
        }

        // 关键顺序：Android 14 要求「先以 mediaProjection 类型进前台」，
        // 之后才允许 getMediaProjection()，否则抛 SecurityException。
        try {
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTI_ID, n,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                                | ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            } else {
                startForeground(NOTI_ID, n);
            }
        } catch (Throwable t) {
            Log.e(TAG, "startForeground with projection type failed", t);
            Toast.makeText(this, "进前台失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }

        // 进前台之后缓一小会儿再取：系统标记服务类型需要时间，
        // 太急的话 createVirtualDisplay 会报 "requires a foreground service"。
        ui.postDelayed(() -> realArm(rc, data), 300);
    }

    private void realArm(int rc, Intent data) {
        try {
            android.media.projection.MediaProjectionManager mpm =
                    (android.media.projection.MediaProjectionManager)
                            getSystemService(MEDIA_PROJECTION_SERVICE);
            MediaProjection mp = mpm.getMediaProjection(rc, data);
            AutoCapture.clearPendingRequest();
            if (mp == null) {
                Toast.makeText(this, "系统没给出捕获对象", Toast.LENGTH_LONG).show();
                return;
            }
            boolean ok = AutoCapture.install(this, mp);
            Log.d(TAG, "armCapture installed=" + ok);
            if (ok) {
                Toast.makeText(this, "自动识别已就绪", Toast.LENGTH_SHORT).show();
                autoOn = true;
                prefs.edit().putBoolean(TrackStore.KEY_AUTO_ON, true).apply();
                buildStatusBadge();
                setStatusText("—");
                startAutoLoop();
            } else {
                Toast.makeText(this, "屏幕捕获装不上：" + AutoCapture.lastError(),
                        Toast.LENGTH_LONG).show();
            }
        } catch (Throwable t) {
            Log.e(TAG, "getMediaProjection failed", t);
            Toast.makeText(this, "取投屏失败：" + t.getClass().getSimpleName()
                    + " " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // ---------------- 识别状态小窗 ----------------

    private void buildStatusBadge() {
        if (statusView != null) return;
        if (!prefs.getBoolean(TrackStore.KEY_SHOW_STATE, true)) return;

        TextView tv = new TextView(this);
        tv.setText("识别：" + (autoOn ? ("— #" + scanCount) : "关"));
        tv.setTextSize(11);
        tv.setTextColor(0xFF55E0C8);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xCC12161C);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), 0x552A3140);
        tv.setBackground(bg);
        tv.setPadding(dp(8), 0, dp(8), 0);

        statusLp = baseLp(dp(132), dp(30), 0, 0);
        placeStatus(statusLp);
        tv.setOnTouchListener(new DragHandler(KIND_STATUS, -1));
        try {
            wm.addView(tv, statusLp);
            statusView = tv;
        } catch (Throwable e) {
            Log.w(TAG, "add status badge failed", e);
        }
    }

    private void removeStatusBadge() {
        if (statusView == null) return;
        try {
            wm.removeView(statusView);
        } catch (Throwable ignored) {
        }
        statusView = null;
    }

    private void placeStatus(WindowManager.LayoutParams lp) {
        int sw = screenW();
        int sh = screenH();
        float fx = prefs.getFloat(landscape
                ? TrackStore.KEY_STATE_LX : TrackStore.KEY_STATE_PX, -1f);
        float fy = prefs.getFloat(landscape
                ? TrackStore.KEY_STATE_LY : TrackStore.KEY_STATE_PY, -1f);
        if (fx >= 0f && fy >= 0f) {
            lp.x = Math.round(fx * sw);
            lp.y = Math.round(fy * sh);
        } else {
            lp.x = dp(12);
            lp.y = (int) (sh * 0.10f);
        }
        lp.x = clamp(lp.x, 0, Math.max(0, sw - lp.width));
        lp.y = clamp(lp.y, 0, Math.max(0, sh - lp.height));
    }

    private void setStatusText(String s) {
        statusText = s;
        if (statusView != null) {
            try {
                statusView.setText("识别：" + s);
            } catch (Throwable ignored) {
            }
        }
    }

    private void startAutoLoop() {
        if (!autoOn) return;
        ui.removeCallbacks(autoTick);
        ui.postDelayed(autoTick, 800);
    }

    private void stopAutoLoop() {
        autoOn = false;
        ui.removeCallbacks(autoTick);
    }

    private void checkAutoState() {
        if (!AutoCapture.isReady()) {
            String err = AutoCapture.lastError();
            if (err != null && err.contains("投屏")) {
                setStatusText("投屏被停");
            } else {
                setStatusText("捕获断了");
            }
            return;
        }
        List<AutoRule> rules = TrackStore.loadRules(this);
        if (rules.isEmpty()) {
            setStatusText("没规则");
            return;
        }
        // 特征多的先匹配：更具体的规则优先，免得被宽规则抢走
        try {
            rules.sort((a, b) -> b.features.size() - a.features.size());
        } catch (Throwable ignored) {
        }
        int tol = TrackStore.autoTolerance(this);
        scanCount++;
        for (AutoRule r : rules) {
            if (!r.enabled || r.isEmpty()) continue;
            if (!r.matches(tol)) continue;

            lastHitAt = System.currentTimeMillis();
            long now = System.currentTimeMillis();
            boolean changed = !r.name.equals(lastState);
            // 光看"状态名变没变"不够：用户手动换了歌、或者播完停了，
            // 状态名还是同一个，就永远不再触发。所以再加一条"该组没在响就切回来"。
            boolean needSwitch = needSwitchTo(r);
            boolean fired = false;
            boolean ok = true;
            if (changed || (needSwitch && now - lastAutoSwitchAt > 2500)) {
                lastState = r.name;
                lastAutoSwitchAt = now;
                ok = onStateHit(r);
                fired = true;
            }
            setStatusText(r.name + " #" + scanCount
                    + (fired && ok ? "" : needSwitch ? "" : " ·已就位")
                    + (fired && !ok ? " ·未绑组" : ""));
            return;
        }
        // 3 秒没认出来就显示“— 扫描次数”，数字在跳就说明在跑
        if (System.currentTimeMillis() - lastHitAt > 3000) {
            String err = AutoCapture.lastError();
            if (err != null && !err.isEmpty()) {
                setStatusText("无帧 #" + scanCount);
            } else {
                setStatusText("— #" + scanCount);
            }
        }
    }

    /** 当前是不是已经在这个规则该放的组上（在放或暂停着都算）。 */
    private boolean needSwitchTo(AutoRule r) {
        if (r.groupName == null || r.groupName.isEmpty()) return false;
        String cur = core.currentGroupName();
        if (cur != null && cur.equals(r.groupName)
                && (core.isPlaying() || core.isPausedState())) {
            return false;
        }
        return true;
    }

    /** @return false = 这条规则没绑组 / 组不见了 / 组是空的，没法放。 */
    private boolean onStateHit(AutoRule r) {
        Log.d(TAG, "state hit: " + r.name + " -> " + r.groupName);
        if (r.groupName == null || r.groupName.isEmpty()) {
            Log.d(TAG, "  ...but rule has no group bound");
            return false;
        }

        List<Group> all = TrackStore.loadGroups(this);
        Group g = null;
        for (Group x : all) {
            if (x.name.equals(r.groupName)) {
                g = x;
                break;
            }
        }
        if (g == null) {
            Log.w(TAG, "  ...group not found: " + r.groupName);
            return false;
        }
        if (g.tracks.isEmpty()) {
            Log.w(TAG, "  ...group is empty: " + r.groupName);
            return false;
        }

        // 已经有多个状态会指向同一个组。只要那个组还在放（哪怕暂停着），
        // 就别从头再来一遍 —— 换状态不该把一首歌打断重放。
        if (g.name.equals(core.currentGroupName())
                && (core.isPlaying() || core.isPausedState())) {
            Log.d(TAG, "state " + r.name + " maps to the already-playing group, skip");
            return true;
        }
        int idx = g.tracks.size() > 1 ? autoRandom.nextInt(g.tracks.size()) : 0;
        core.refreshFromStore();
        Group fresh = null;
        for (Group x : TrackStore.loadGroups(this)) {
            if (x.name.equals(g.name)) {
                fresh = x;
                break;
            }
        }
        core.startGroup(fresh != null ? fresh : g, idx);
        return true;
    }

    private void updateNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTI_ID, buildNotification());
        } catch (Throwable ignored) {
        }
    }
}
