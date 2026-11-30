package com.fish.bgmoverlay;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 配置页：分组、组内歌曲与起播点、悬浮按钮外观。 */
public class ConfigActivity extends Activity implements PlayerCore.Listener {

    private static final int REQ_PICK = 2001;
    private static final int REQ_OVERLAY_PERM = 2002;
    private static final int REQ_NOTI = 2003;
    private static final int REQ_PROJ = 2004;
    private static final int REQ_IMAGE = 2005;
    private static final int REQ_REGION = 2006;

    /** 选择器打开的期间 Activity 万一被回收，靠它把目标组找回来。 */
    private static final String PREF_PENDING_GROUP = "pending_group";

    private SharedPreferences prefs;
    private PlayerCore core;
    private List<Group> groups = new ArrayList<>();

    private ScrollView rootScroll;
    private LinearLayout groupContainer;
    private TextView emptyGroups;
    private Button btnOverlay;
    private TextView tvStatus;
    private TextView tvTip;
    private TextView lblSize;
    private TextView lblAlpha;
    private SeekBar seekSize;
    private SeekBar seekAlpha;
    private CheckBox cbLocked;
    private CheckBox cbPauseBtn;
    private CheckBox cbShowName;
    private CheckBox cbShowState;

    private LinearLayout autoContainer;
    private Button btnAddAuto;
    private TextView lblTol;
    private SeekBar seekTol;
    private final List<AutoRule> rules = new ArrayList<>();
    private String pendingAutoName;
    private AutoRule pendingFeatureHost;
    /** >= 0 表示这次框选是替换这一条特征，而不是新增。 */
    private int pendingReplaceIndex = -1;
    /** 哪些识别状态是展开着的（按规则名记）。 */
    private final java.util.Set<String> expandedRules = new java.util.HashSet<>();

    private CheckBox cbNorm;
    private Button btnMeasure;
    private TextView lblNorm;
    private volatile boolean measuring;
    private boolean awaitingPick;
    /** 这次授权只是为了让识别跑起来，不为了框选。 */
    private boolean authOnly;

    /** 每首歌那一行，用来高亮当前播放。 */
    private static class RowRef {
        String group;
        int index;
        OverlayButtonView btn;
        LinearLayout row;

        RowRef(String group, int index, OverlayButtonView btn, LinearLayout row) {
            this.group = group;
            this.index = index;
            this.btn = btn;
            this.row = row;
        }
    }

    private final List<RowRef> rows = new ArrayList<>();
    private boolean pendingShow = false;
    private String pendingGroupName = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_config);

        prefs = TrackStore.sp(this);
        core = PlayerCore.get(this);
        groups = TrackStore.loadGroups(this);

        rootScroll = findViewById(R.id.root_scroll);
        groupContainer = findViewById(R.id.group_container);
        emptyGroups = findViewById(R.id.empty_groups);
        btnOverlay = findViewById(R.id.btn_overlay);
        tvStatus = findViewById(R.id.tv_status);
        tvTip = findViewById(R.id.tv_tip);
        lblSize = findViewById(R.id.lbl_size);
        lblAlpha = findViewById(R.id.lbl_alpha);
        seekSize = findViewById(R.id.seek_size);
        seekAlpha = findViewById(R.id.seek_alpha);
        cbLocked = findViewById(R.id.cb_locked);
        cbPauseBtn = findViewById(R.id.cb_pause_btn);
        cbShowName = findViewById(R.id.cb_show_name);
        cbShowState = findViewById(R.id.cb_show_state);
        autoContainer = findViewById(R.id.auto_container);
        btnAddAuto = findViewById(R.id.btn_add_auto);
        lblTol = findViewById(R.id.lbl_tol);
        seekTol = findViewById(R.id.seek_tol);
        setupTolerance();
        findViewById(R.id.btn_test_auto).setOnClickListener(v -> testAuto());
        findViewById(R.id.btn_seed_auto).setOnClickListener(v -> seedDefaults());
        android.view.View exportBtn = findViewById(R.id.btn_export);
        if (exportBtn != null) exportBtn.setOnClickListener(v -> exportConfig());
        try {
            bindNormUi();
        } catch (Throwable t) {
            Log.w("BgmCfg", "bindNormUi failed", t);
        }

        findViewById(R.id.btn_add_group).setOnClickListener(v -> showNewGroupDialog());
        btnOverlay.setOnClickListener(v -> onOverlayButton());
        findViewById(R.id.btn_auth).setOnClickListener(v -> {
            authOnly = true;
            pendingAutoName = null;
            pendingFeatureHost = null;
            pendingReplaceIndex = -1;
            toast("系统弹窗里点「允许」");
            requestProjection();
        });
        findViewById(R.id.btn_battery).setOnClickListener(v -> askIgnoreBattery());
        if (btnAddAuto != null) {
            btnAddAuto.setOnClickListener(v -> startAddAuto());
        }

        rules.clear();
        rules.addAll(TrackStore.loadRules(this));
        renderAuto();

        setupSize();
        setupAlpha();
        setupChecks();

        renderGroups();
    }

    @Override
    protected void onResume() {
        super.onResume();
        core.addListener(this);
        groups = TrackStore.loadGroups(this);
        renderGroups();
        refreshOverlayState();
        updateTip();
        updateStatus();
        if (pendingShow) {
            pendingShow = false;
            if (Settings.canDrawOverlays(this)) {
                btnOverlay.postDelayed(this::doShowOverlay, 250);
            }
        }
    }

    @Override
    protected void onPause() {
        core.removeListener(this);
        super.onPause();
    }

    // ---------------- 分组渲染 ----------------

    private void renderGroups() {
        int keepScroll = rootScroll.getScrollY();
        groupContainer.removeAllViews();
        rows.clear();

        if (groups.isEmpty()) {
            emptyGroups.setVisibility(View.VISIBLE);
        } else {
            emptyGroups.setVisibility(View.GONE);
            for (Group g : groups) {
                groupContainer.addView(buildGroupCard(g));
            }
        }
        updateHighlights();
        rootScroll.post(() -> rootScroll.scrollTo(0, keepScroll));
    }

    private View buildGroupCard(final Group g) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(12);
        card.setLayoutParams(clp);

        // 标题行：组名 + 改名 + 删组
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView name = new TextView(this);
        name.setText(g.name);
        name.setTextColor(getColor(R.color.text));
        name.setTextSize(16);
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(name);

        TextView rename = makeChip("改名");
        rename.setOnClickListener(v -> showRenameGroupDialog(g));
        head.addView(rename);

        TextView del = makeChip("删组");
        del.setTextColor(getColor(R.color.danger));
        del.setOnClickListener(v -> confirmDeleteGroup(g));
        head.addView(del);

        card.addView(head);

        // 组钮开关：不勾纸面上就不出现这颗钮
        LinearLayout floatRow = new LinearLayout(this);
        floatRow.setOrientation(LinearLayout.HORIZONTAL);
        floatRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams frlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        frlp.topMargin = dp(6);
        floatRow.setLayoutParams(frlp);

        CheckBox cbGroup = new CheckBox(this);
        cbGroup.setText("显示这颗组钮");
        cbGroup.setTextSize(12.5f);
        cbGroup.setTextColor(getColor(R.color.text));
        cbGroup.setChecked(g.showFloat);
        cbGroup.setPadding(0, 0, dp(8), 0);
        cbGroup.setOnCheckedChangeListener((b, checked) -> {
            g.showFloat = checked;
            saveGroups();
            notifyService();
        });
        floatRow.addView(cbGroup);

        TextView dblHint = new TextView(this);
        dblHint.setText("单击展开歌单 · 双击直接播第一首");
        dblHint.setTextSize(10.5f);
        dblHint.setTextColor(getColor(R.color.textDim));
        floatRow.addView(dblHint);

        card.addView(floatRow);

        // 循环模式
        TextView modeLabel = new TextView(this);
        modeLabel.setText("组内播放：" + Group.modeName(g.loopMode));
        modeLabel.setTextColor(getColor(R.color.textDim));
        modeLabel.setTextSize(11.5f);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(4);
        modeLabel.setLayoutParams(mlp);
        card.addView(modeLabel);

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrlp.topMargin = dp(6);
        modeRow.setLayoutParams(mrlp);

        int[] modes = {Group.LOOP_ONE, Group.LOOP_LIST, Group.LOOP_SHUFFLE};
        for (int mode : modes) {
            TextView chip = makeChip(Group.modeShort(mode));
            if (g.loopMode == mode) {
                chip.setBackgroundResource(R.drawable.chip_active);
                chip.setTextColor(getColor(R.color.accent));
            }
            final int m = mode;
            chip.setOnClickListener(v -> {
                g.loopMode = m;
                saveGroups();
                renderGroups();
                notifyService();
            });
            modeRow.addView(chip);
        }
        card.addView(modeRow);

        // 歌曲
        if (g.tracks.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("这个组还没有歌");
            none.setTextColor(getColor(R.color.textDim));
            none.setTextSize(12);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = dp(10);
            none.setLayoutParams(nlp);
            card.addView(none);
        } else {
            LinearLayout songs = new LinearLayout(this);
            songs.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(8);
            songs.setLayoutParams(slp);
            for (int i = 0; i < g.tracks.size(); i++) {
                songs.addView(buildSongRow(g, i));
            }
            card.addView(songs);
        }

        Button add = new Button(this);
        add.setText("＋ 添加歌曲到这个组");
        add.setTextSize(13);
        add.setAllCaps(false);
        add.setBackgroundResource(R.drawable.btn_ghost);
        add.setTextColor(getColor(R.color.accent));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        alp.topMargin = dp(8);
        add.setLayoutParams(alp);
        add.setOnClickListener(v -> pickSongs(g));
        card.addView(add);

        return card;
    }

    private View buildSongRow(final Group g, final int pos) {
        final Track t = g.tracks.get(pos);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        styleRow(row, false);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(6);
        row.setLayoutParams(rlp);

        final OverlayButtonView play = new OverlayButtonView(this, OverlayButtonView.KIND_PLAY);
        play.updateAlpha(0.8f);
        play.setContentDescription("播放 " + t.title);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(38), dp(38));
        plp.rightMargin = dp(10);
        play.setLayoutParams(plp);
        play.setClickable(true);
        play.setOnClickListener(v -> {
            play.pressFeedback(true);
            play.postDelayed(() -> play.pressFeedback(false), 90);
            toggleTrack(g, pos);
        });
        row.addView(play);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(this);
        title.setText(t.title);
        title.setTextColor(getColor(R.color.text));
        title.setTextSize(14);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        info.addView(title);

        TextView sub = new TextView(this);
        sub.setText("起播 " + TrackStore.fmtTime(t.startMs));
        sub.setTextColor(getColor(R.color.textDim));
        sub.setTextSize(11);
        info.addView(sub);

        row.addView(info);

        TextView edit = makeChip("改");
        edit.setOnClickListener(v -> showEditDialog(g, pos));
        row.addView(edit);

        TextView floatChip = makeChip(t.showFloat ? "● 单曲钮" : "单曲钮");
        if (t.showFloat) {
            floatChip.setBackgroundResource(R.drawable.chip_active);
            floatChip.setTextColor(getColor(R.color.accent));
        }
        floatChip.setOnClickListener(v -> {
            t.showFloat = !t.showFloat;
            saveGroups();
            notifyService();
            renderGroups();
            toast(t.showFloat ? "已给这首歌加一颗悬浮钮" : "已收起这首歌的悬浮钮");
        });
        row.addView(floatChip);

        TextView del = makeChip("删");
        del.setTextColor(getColor(R.color.danger));
        del.setOnClickListener(v -> confirmDeleteTrack(g, pos));
        row.addView(del);

        rows.add(new RowRef(g.name, pos, play, row));
        return row;
    }

    private void styleRow(LinearLayout row, boolean active) {
        row.setBackgroundResource(active ? R.drawable.row_bg_active : R.drawable.row_bg);
        row.setPadding(dp(8), dp(8), dp(8), dp(8));
    }

    /** 正在放的那首：行变青底、播放键变暂停图标。 */
    private void updateHighlights() {
        boolean live = core.isPlaying();
        String gname = core.currentGroupName();
        int idx = core.currentIndex();
        for (RowRef r : rows) {
            boolean on = live && r.group != null && r.group.equals(gname) && r.index == idx;
            r.btn.setPlaying(on);
            r.btn.setActive(on);
            styleRow(r.row, on);
        }
    }

    private void toggleTrack(Group g, int pos) {
        if (core.isPlaying()
                && g.name.equals(core.currentGroupName())
                && core.currentIndex() == pos) {
            core.pause();
        } else {
            Group fresh = null;
            for (Group x : groups) {
                if (x.name.equals(g.name)) {
                    fresh = x;
                    break;
                }
            }
            core.refreshFromStore();
            core.startGroup(fresh != null ? fresh : g, pos);
        }
        updateHighlights();
        updateStatus();
    }

    // ---------------- 分组操作 ----------------

    private void showNewGroupDialog() {
        final EditText et = new EditText(this);
        et.setText("分组 " + (groups.size() + 1));
        et.setSelectAllOnFocus(true);

        new AlertDialog.Builder(this)
                .setTitle("新建分组")
                .setView(et)
                .setPositiveButton("建", (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (name.isEmpty()) name = "分组 " + (groups.size() + 1);
                    for (Group x : groups) {
                        if (x.name.equals(name)) {
                            toast("已经有同名分组了");
                            return;
                        }
                    }
                    groups.add(new Group(name));
                    saveGroups();
                    renderGroups();
                    notifyService();
                    toast("已建组：" + name + "，点它下面的「添加歌曲」");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showRenameGroupDialog(final Group g) {
        final EditText et = new EditText(this);
        et.setText(g.name);
        et.setSelectAllOnFocus(true);

        new AlertDialog.Builder(this)
                .setTitle("改组名")
                .setView(et)
                .setPositiveButton("改", (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (name.isEmpty()) return;
                    for (Group x : groups) {
                        if (x != g && x.name.equals(name)) {
                            toast("已经有同名分组了");
                            return;
                        }
                    }
                    g.name = name;
                    saveGroups();
                    renderGroups();
                    notifyService();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmDeleteGroup(final Group g) {
        new AlertDialog.Builder(this)
                .setTitle("删掉分组")
                .setMessage("「" + g.name + "」和它里面的 " + g.tracks.size() + " 首歌会一起删掉（只删列表，不动文件）。")
                .setPositiveButton("删", (d, w) -> {
                    groups.remove(g);
                    saveGroups();
                    renderGroups();
                    notifyService();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 歌曲操作 ----------------

    private void pickSongs(Group g) {
        pendingGroupName = g.name;
        prefs.edit().putString(PREF_PENDING_GROUP, g.name).apply();
        toast("打开文件选择器：选歌 → 点“选择/打开”");
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_PICK);
        } catch (Throwable t) {
            toast("这台机器没有可用的文件选择器：" + t.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OVERLAY_PERM) {
            updateTip();
            refreshOverlayState();
            return;
        }
        if (requestCode == REQ_PROJ) {
            if (resultCode != RESULT_OK || data == null) {
                toast("没授权屏幕捕获");
                pendingAutoName = null;
                return;
            }
            try {
                // Android 14 不让 Activity 直接 getMediaProjection：
                // 必须由「已在台前的 mediaProjection 类型服务」去取。
                // 这里只把授权结果藏起来，交给服务。
                AutoCapture.setPendingRequest(resultCode, data);
                Intent i = new Intent(this, OverlayService.class)
                        .setAction(OverlayService.ACTION_ARM_AUTO);
                if (OverlayService.isRunning()) {
                    startService(i);
                } else if (Build.VERSION.SDK_INT >= 26) {
                    startForegroundService(i);
                } else {
                    startService(i);
                }
                if (authOnly) {
                    authOnly = false;
                    toast("授权收到，等捕获就绪…");
                    waitReady(40);
                } else {
                    toast("等一帧画面…");
                    waitCapture(40);
                }
            } catch (Throwable t) {
                Log.e("BgmCfg", "capture start failed", t);
                toast("启动捕获失败：" + t.getClass().getSimpleName() + " " + t.getMessage());
                pendingAutoName = null;
            }
            return;
        }
        if (requestCode == REQ_IMAGE) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) {
                pendingAutoName = null;
                pendingFeatureHost = null;
                pendingReplaceIndex = -1;
                return;
            }
            Bitmap bmp = loadBitmap(data.getData());
            if (bmp == null) {
                toast("读不到这张图，换一张试试");
                pendingAutoName = null;
                pendingFeatureHost = null;
                pendingReplaceIndex = -1;
                return;
            }
            awaitingPick = true;
            PickRegionActivity.start(this, bmp,
                    pendingAutoName != null ? pendingAutoName : "特征", REQ_REGION);
            return;
        }
        if (requestCode == REQ_REGION) {
            List<AutoRule.Feature> picked = PickRegionActivity.sResults;
            PickRegionActivity.sResults = null;
            if (picked == null || picked.isEmpty()) {
                pendingAutoName = null;
                pendingFeatureHost = null;
                pendingReplaceIndex = -1;
                toast("没框区域，取消了");
                return;
            }
            if (pendingFeatureHost != null) {
                AutoRule host = pendingFeatureHost;
                pendingFeatureHost = null;
                int replaceAt = pendingReplaceIndex;
                pendingReplaceIndex = -1;
                if (replaceAt >= 0 && replaceAt < host.features.size()) {
                    host.features.set(replaceAt, picked.get(0));
                    TrackStore.saveRules(this, rules);
                    renderAuto();
                    notifyService();
                    toast("已重新框选这块");
                } else {
                    int before = host.features.size();
                    for (AutoRule.Feature f : picked) {
                        addFeatureQuiet(host, f);
                    }
                    TrackStore.saveRules(this, rules);
                    renderAuto();
                    notifyService();
                    toast("加了 " + (host.features.size() - before) + " 个特征");
                }
            } else if (pendingAutoName != null) {
                String name = pendingAutoName;
                pendingAutoName = null;
                createRuleWith(name, picked);
            }
            return;
        }
        if (requestCode != REQ_PICK) return;
        try {
            handlePicked(resultCode, data);
        } catch (Throwable t) {
            Log.e("BgmCfg", "handle picked failed", t);
            toast("加歌时出错：" + t.getClass().getSimpleName() + " " + t.getMessage());
        }
    }

    private void handlePicked(int resultCode, Intent data) {
        if (resultCode != RESULT_OK) {
            noteAdd("取消了选择");
            toast("选择被取消了");
            return;
        }
        if (data == null) {
            noteAdd("选择器没返回数据");
            toast("文件选择器没有返回数据，换一个文件管理器试试");
            return;
        }

        List<Uri> picked = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                ClipData.Item item;
                try {
                    item = clip.getItemAt(i);
                } catch (Throwable t) {
                    item = null;
                }
                Uri u = item == null ? null : item.getUri();
                if (u != null) picked.add(u);
            }
        }
        if (picked.isEmpty() && data.getData() != null) {
            picked.add(data.getData());
        }
        Log.d("BgmCfg", "picked=" + picked.size() + " wantedGroup=" + pendingGroupName);

        if (picked.isEmpty()) {
            noteAdd("没拿到文件");
            toast("没拿到文件（可能选的是文件夹，或者选择器没授权）");
            return;
        }

        String wanted = pendingGroupName;
        if (wanted == null) {
            wanted = prefs.getString(PREF_PENDING_GROUP, null);
        }
        groups = TrackStore.loadGroups(this);

        // 注意：必须在 groups 这份列表里找目标组。
        // 之前用 TrackStore.findByPosition()，它内部又 load 了一次，
        // 返回的是另一个列表里的对象 —— 歌加到那个临时对象上，
        // 而 saveGroups() 保存的是 groups，于是永远存不进去。
        Group target = null;
        if (wanted != null) {
            for (Group g : groups) {
                if (g.name.equals(wanted)) {
                    target = g;
                    break;
                }
            }
        }

        if (target == null) {
            if (groups.isEmpty()) {
                target = new Group("分组 1");
                groups.add(target);
            } else {
                noteAdd("找不到目标组「" + wanted + "」");
                toast("找不到「" + wanted + "」这个组，回列表重新点一次那组的添加按钮");
                return;
            }
        }

        int added = 0;
        int failed = 0;
        for (Uri u : picked) {
            try {
                getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored) {
            }
            try {
                target.tracks.add(new Track(u.toString(), queryName(u), 0));
                added++;
            } catch (Throwable t) {
                failed++;
            }
        }

        if (added > 0) {
            saveGroups();
            core.refreshFromStore();
            renderGroups();
            notifyService();
            prefs.edit().remove(PREF_PENDING_GROUP).apply();
            String msg = "往「" + target.name + "」加了 " + added + " 首";
            if (failed > 0) msg += "（" + failed + " 个失败）";
            noteAdd(msg);
            toast(msg);
        } else {
            noteAdd("一个都没加进去");
            toast("一个都没加进去");
        }
    }

    /** 把最近一次加歌的结果记下来，显示在页面底部，方便对着说清卡在哪一步。 */
    private void noteAdd(String msg) {
        prefs.edit().putString("last_add", msg).apply();
        updateTip();
    }

    private String queryName(Uri uri) {
        String result = null;
        try (Cursor c = getContentResolver().query(uri,
                new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                result = c.getString(0);
            }
        } catch (Throwable ignored) {
        }
        if (result == null || result.trim().isEmpty()) {
            String last = uri.getLastPathSegment();
            result = last != null ? last : "未命名";
        }
        return result.replaceAll("\\.[A-Za-z0-9]{2,5}$", "");
    }

    private void confirmDeleteTrack(final Group g, final int pos) {
        final Track t = g.tracks.get(pos);
        new AlertDialog.Builder(this)
                .setTitle("删除歌曲")
                .setMessage("从「" + g.name + "」里去掉「" + t.title + "」？")
                .setPositiveButton("删除", (d, w) -> {
                    g.tracks.remove(pos);
                    saveGroups();
                    core.refreshFromStore();
                    renderGroups();
                    notifyService();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showEditDialog(final Group g, final int pos) {
        final Track t = g.tracks.get(pos);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(10), dp(22), 0);

        TextView lblTitle = new TextView(this);
        lblTitle.setText("歌曲名称");
        lblTitle.setTextColor(getColor(R.color.textDim));
        lblTitle.setTextSize(12);
        box.addView(lblTitle);

        final EditText etTitle = new EditText(this);
        etTitle.setText(t.title);
        etTitle.setTextColor(getColor(R.color.text));
        etTitle.setTextSize(15);
        etTitle.setSingleLine(true);
        box.addView(etTitle);

        TextView lblStart = new TextView(this);
        lblStart.setText("起播点（0:00 = 从头；支持 1:23.5 / 83.5 / 0:01:02）");
        lblStart.setTextColor(getColor(R.color.textDim));
        lblStart.setTextSize(12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        lblStart.setLayoutParams(lp);
        box.addView(lblStart);

        final EditText etStart = new EditText(this);
        etStart.setText(t.startMs > 0 ? TrackStore.fmtTime(t.startMs) : "0:00");
        etStart.setTextColor(getColor(R.color.text));
        etStart.setTextSize(15);
        etStart.setSingleLine(true);
        etStart.setInputType(InputType.TYPE_CLASS_TEXT);
        box.addView(etStart);

        final TextView tvParsed = new TextView(this);
        tvParsed.setTextColor(getColor(R.color.accent));
        tvParsed.setTextSize(12);
        box.addView(tvParsed);

        final Runnable refreshParsed = () -> {
            long ms = TrackStore.parseTime(etStart.getText().toString());
            if (ms < 0) {
                tvParsed.setTextColor(getColor(R.color.danger));
                tvParsed.setText("格式看不懂，写成 1:23.5 或 83.5（秒）");
            } else {
                tvParsed.setTextColor(getColor(R.color.accent));
                tvParsed.setText("= " + String.format(Locale.US, "%.1f", ms / 1000.0) + " 秒");
            }
        };
        refreshParsed.run();

        etStart.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                refreshParsed.run();
            }
        });

        Button btnPreview = new Button(this);
        btnPreview.setText("试听这一段（会先掐掉正在播的）");
        btnPreview.setTextSize(12.5f);
        btnPreview.setAllCaps(false);
        btnPreview.setBackgroundResource(R.drawable.btn_ghost);
        btnPreview.setTextColor(getColor(R.color.accent));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        plp.topMargin = dp(8);
        btnPreview.setLayoutParams(plp);
        btnPreview.setOnClickListener(v -> {
            long ms = TrackStore.parseTime(etStart.getText().toString());
            if (ms < 0) {
                toast("起播点格式不对");
                return;
            }
            core.preview(new Track(t.uri, t.title, ms), 4500);
            toast("试听 " + TrackStore.fmtTime(ms) + " 起 4 秒");
        });
        box.addView(btnPreview);

        new AlertDialog.Builder(this)
                .setTitle("编辑歌曲")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    long ms = TrackStore.parseTime(etStart.getText().toString());
                    if (ms < 0) {
                        toast("起播点格式不对，先没保存");
                        return;
                    }
                    String name = etTitle.getText().toString().trim();
                    t.title = name.isEmpty() ? t.title : name;
                    t.startMs = ms;
                    saveGroups();
                    core.refreshFromStore();
                    renderGroups();
                    notifyService();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 设置控件 ----------------

    private void setupSize() {
        int sizePx = prefs.getInt(TrackStore.KEY_SIZE, dp(64));
        int sizeDp = Math.round(sizePx / getResources().getDisplayMetrics().density);
        int progress = Math.max(0, Math.min(56, sizeDp - 40));
        seekSize.setProgress(progress);
        lblSize.setText("按钮大小  " + (40 + progress) + " dp");
        seekSize.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                int d = 40 + p;
                lblSize.setText("按钮大小  " + d + " dp");
                prefs.edit().putInt(TrackStore.KEY_SIZE, dp(d)).apply();
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                notifyService();
            }
        });
    }

    private void setupAlpha() {
        int a = prefs.getInt(TrackStore.KEY_ALPHA, 55);
        seekAlpha.setProgress(a);
        lblAlpha.setText("不透明度  " + a + "%");
        seekAlpha.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                int v = Math.max(15, p);
                lblAlpha.setText("不透明度  " + v + "%");
                prefs.edit().putInt(TrackStore.KEY_ALPHA, v).apply();
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                notifyService();
            }
        });
    }

    private void setupChecks() {
        cbLocked.setChecked(prefs.getBoolean(TrackStore.KEY_LOCKED, false));
        cbPauseBtn.setChecked(prefs.getBoolean(TrackStore.KEY_SHOW_PAUSE, true));
        cbShowName = findViewById(R.id.cb_show_name);
        if (cbShowName != null) {
            cbShowName.setChecked(prefs.getBoolean(TrackStore.KEY_SHOW_NAME, true));
            cbShowName.setOnCheckedChangeListener((b, checked) -> {
                prefs.edit().putBoolean(TrackStore.KEY_SHOW_NAME, checked).apply();
                notifyService();
            });
        }
        cbLocked.setOnCheckedChangeListener((b, checked) -> {
            prefs.edit().putBoolean(TrackStore.KEY_LOCKED, checked).apply();
            notifyService();
        });
        cbPauseBtn.setOnCheckedChangeListener((b, checked) -> {
            prefs.edit().putBoolean(TrackStore.KEY_SHOW_PAUSE, checked).apply();
            notifyService();
        });
        if (cbShowState != null) {
            cbShowState.setChecked(prefs.getBoolean(TrackStore.KEY_SHOW_STATE, true));
            cbShowState.setOnCheckedChangeListener((b, checked) -> {
                prefs.edit().putBoolean(TrackStore.KEY_SHOW_STATE, checked).apply();
                notifyService();
            });
        }
    }

    // ---------------- 悬浮窗开关 ----------------

    private boolean serviceOn() {
        return OverlayService.isRunning();
    }

    private void onOverlayButton() {
        if (serviceOn()) {
            Intent i = new Intent(this, OverlayService.class).setAction(OverlayService.ACTION_HIDE);
            try {
                startService(i);
            } catch (Throwable ignored) {
            }
            refreshOverlayState();
            return;
        }

        if (groups.isEmpty()) {
            toast("先建个分组、加首歌");
            return;
        }

        if (!Settings.canDrawOverlays(this)) {
            pendingShow = true;
            toast("先允许「显示在其他应用上层」，回来会自动继续");
            try {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())), REQ_OVERLAY_PERM);
            } catch (Throwable t) {
                try {
                    startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION), REQ_OVERLAY_PERM);
                } catch (Throwable ignored) {
                }
            }
            return;
        }

        doShowOverlay();
    }

    private void doShowOverlay() {
        if (groups.isEmpty()) {
            toast("先建个分组、加首歌");
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTI);
        }
        Intent i = new Intent(this, OverlayService.class).setAction(OverlayService.ACTION_SHOW);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(i);
            } else {
                startService(i);
            }
        } catch (Throwable t) {
            toast("悬浮窗起不来：" + t.getMessage());
            return;
        }
        waitServiceUp(8);
    }

    private void waitServiceUp(int tries) {
        if (OverlayService.isRunning()) {
            refreshOverlayState();
            updateStatus();
            return;
        }
        if (tries <= 0) {
            refreshOverlayState();
            return;
        }
        btnOverlay.postDelayed(() -> waitServiceUp(tries - 1), 200);
    }

    private void refreshOverlayState() {
        boolean on = serviceOn();
        btnOverlay.setText(on ? "关闭悬浮窗" : "唤出悬浮按钮");
        if (on) {
            btnOverlay.setBackgroundResource(R.drawable.btn_ghost);
            btnOverlay.setTextColor(getColor(R.color.accent));
        } else {
            btnOverlay.setBackgroundResource(R.drawable.btn_primary);
            btnOverlay.setTextColor(0xFF07211D);
        }
        updateStatus();
    }

    private void updateStatus() {
        if (!serviceOn()) {
            tvStatus.setText("悬浮窗：未开启");
            tvStatus.setTextColor(getColor(R.color.textDim));
            return;
        }
        if (core.isPlaying()) {
            tvStatus.setText("悬浮按钮运行中 · 正在播放：" + core.currentGroupName() + " / " + core.currentTitle());
            tvStatus.setTextColor(getColor(R.color.accent));
        } else {
            tvStatus.setText("悬浮按钮运行中 · 回游戏点组钮");
            tvStatus.setTextColor(getColor(R.color.accent));
        }
    }

    private void updateTip() {
        StringBuilder sb = new StringBuilder();
        if (!Settings.canDrawOverlays(this)) {
            sb.append("· 还缺「显示在其他应用上层」权限，点下面按钮时会带你授权\n");
        }
        sb.append("· 部分手机要额外允许「后台运行」或「自启动」，否则切到游戏后按钮会被收走\n");
        sb.append("· 全屏游戏里如果看不到按钮，试着退出全屏或换无边框窗口模式");
        String last = prefs.getString("last_add", null);
        if (last != null) {
            sb.append("\n· 上次加歌：").append(last);
        }
        tvTip.setText(sb.toString());
    }

    private void notifyService() {
        if (!serviceOn()) return;
        try {
            Intent i = new Intent(this, OverlayService.class).setAction(OverlayService.ACTION_REFRESH);
            startService(i);
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 自动识别 ----------------

    private void setupTolerance() {
        if (seekTol == null) return;
        int tol = TrackStore.autoTolerance(this);
        seekTol.setProgress(Math.max(0, Math.min(50, tol - 20)));
        lblTol.setText("匹配阈值  " + tol + "（数字越小越严）");
        seekTol.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                int v = 20 + p;
                lblTol.setText("匹配阈值  " + v + "（数字越小越严）");
                prefs.edit().putInt(TrackStore.KEY_AUTO_TOL, v).apply();
            }
        });
    }

    private void testAuto() {        if (rules.isEmpty()) {
            toast("先加一个识别状态");
            return;
        }
        if (!AutoCapture.isReady()) {
            toast("屏幕捕获还没开，先加一个状态走一遍授权");
            return;
        }
        int tol = TrackStore.autoTolerance(this);
        StringBuilder sb = new StringBuilder();
        sb.append("当前阈值 ").append(tol).append("\n\n");
        for (AutoRule r : rules) {
            if (r.isEmpty()) continue;
            sb.append(r.name).append("：");
            for (AutoRule.Feature f : r.features) {
                int[] g = AutoCapture.grab(f.fx, f.fy, f.fw, f.fh);
                if (g == null) {
                    sb.append("取帧失败  ");
                    continue;
                }
                int[] e = f.etpls.isEmpty()
                        ? null : AutoCapture.grabEdge(f.fx, f.fy, f.fw, f.fh);
                int best = f.bestDist(g, e);
                boolean ok = f.negate ? (best > tol) : (best <= tol);
                sb.append(best).append(f.negate ? "(不像)" : "(要像)").append(ok ? " ✓" : " ✗");
                sb.append("  ");
            }
            sb.append("\n");
        }
        sb.append("\n距离 ≤ 阈值算命中；都很大就往下调阈值，或重新框更稳的地方。");
        new AlertDialog.Builder(this)
                .setTitle("测一下")
                .setMessage(sb.toString())
                .setPositiveButton("知道了", null)
                .show();
    }

    /** 载入内置的四条默认规则（同名的跳过，不覆盖你调过的）。 */
    private void seedDefaults() {
        List<AutoRule> defs = DefaultRules.build();
        int added = 0;
        for (AutoRule r : defs) {
            boolean exists = false;
            for (AutoRule x : rules) {
                if (x.name.equals(r.name)) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                rules.add(r);
                added++;
            }
        }
        TrackStore.saveRules(this, rules);
        renderAuto();
        notifyService();
        if (added > 0) {
            toast("载入 " + added + " 条默认规则，给每条绑个组就能用");
        } else {
            toast("四条默认规则都已经在了");
        }
    }

    private void renderAuto() {
        if (autoContainer == null) return;
        // 展开/收起会重建整列，不记住位置的话滚动条会跳回顶上
        final int keepScroll = rootScroll != null ? rootScroll.getScrollY() : 0;
        autoContainer.removeAllViews();
        if (rules.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("还没有识别状态");
            none.setTextColor(getColor(R.color.textDim));
            none.setTextSize(12);
            autoContainer.addView(none);
            if (rootScroll != null) rootScroll.post(() -> rootScroll.scrollTo(0, keepScroll));
            return;
        }
        for (final AutoRule r : rules) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setGravity(Gravity.START);
            row.setBackgroundResource(R.drawable.row_bg);
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(6);
            row.setLayoutParams(rlp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView name = new TextView(this);
            name.setText(r.name);
            name.setTextColor(getColor(R.color.text));
            name.setTextSize(14);
            info.addView(name);

            final boolean expanded = expandedRules.contains(r.name);

            TextView grp = new TextView(this);
            grp.setText(r.features.size() + " 块特征"
                    + (r.groupName == null || r.groupName.isEmpty()
                    ? " · 未绑组" : " · 放「" + r.groupName + "」"));
            grp.setTextColor(r.groupName == null || r.groupName.isEmpty()
                    ? getColor(R.color.warn) : getColor(R.color.accent));
            grp.setTextSize(11.5f);
            info.addView(grp);

            if (expanded) {
                for (int fi = 0; fi < r.features.size(); fi++) {
                    final int fidx = fi;
                    AutoRule.Feature f = r.features.get(fi);
                    LinearLayout frow = new LinearLayout(this);
                    frow.setOrientation(LinearLayout.HORIZONTAL);
                    frow.setGravity(Gravity.CENTER_VERTICAL);
                    LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    flp.topMargin = dp(5);
                    frow.setLayoutParams(flp);

                    // 缩略图：一块小屏幕 + 高亮这块区域，区域里是采到的画面
                    ImageView thumb = new ImageView(this);
                    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(92), dp(52));
                    tlp.rightMargin = dp(8);
                    thumb.setLayoutParams(tlp);
                    thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    thumb.setImageBitmap(featureThumb(f));
                    thumb.setClickable(true);
                    thumb.setOnClickListener(v -> showFeaturePreview(r, fidx));
                    frow.addView(thumb);

                    LinearLayout col = new LinearLayout(this);
                    col.setOrientation(LinearLayout.VERTICAL);
                    col.setLayoutParams(new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    TextView fl = new TextView(this);
                    fl.setText((fi + 1) + ". " + f.describe());
                    fl.setTextColor(f.negate ? 0xFFFF8A65 : getColor(R.color.text));
                    fl.setTextSize(11.5f);
                    fl.setSingleLine(true);
                    fl.setEllipsize(TextUtils.TruncateAt.END);
                    col.addView(fl);

                    int samples = f.tpls.size() + f.etpls.size();
                    TextView fsub = new TextView(this);
                    fsub.setText("灰度 " + f.tpls.size() + " · 边缘 " + f.etpls.size()
                            + (samples > 2 ? " · 多点样" : ""));
                    fsub.setTextColor(getColor(R.color.textDim));
                    fsub.setTextSize(10);
                    col.addView(fsub);

                    LinearLayout fbtns = new LinearLayout(this);
                    fbtns.setOrientation(LinearLayout.HORIZONTAL);
                    fbtns.setGravity(Gravity.CENTER_VERTICAL);
                    LinearLayout.LayoutParams fblp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    fblp.topMargin = dp(3);
                    fbtns.setLayoutParams(fblp);

                    TextView re = makeChip("重框");
                    re.setTextSize(10.5f);
                    re.setOnClickListener(v -> startAddFeature(r, fidx));
                    fbtns.addView(re);

                    TextView fd = makeChip("删");
                    fd.setTextSize(10.5f);
                    fd.setTextColor(getColor(R.color.danger));
                    fd.setOnClickListener(v -> {
                        if (fidx >= 0 && fidx < r.features.size()) {
                            r.features.remove(fidx);
                            TrackStore.saveRules(this, rules);
                            renderAuto();
                            notifyService();
                            toast("删掉了第 " + (fidx + 1) + " 块特征");
                        }
                    });
                    fbtns.addView(fd);

                    col.addView(fbtns);
                    frow.addView(col);

                    info.addView(frow);
                }
            }
            row.addView(info);

            // 按钮单独一行，别和特征挤在一起
            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            brlp.topMargin = dp(6);
            btnRow.setLayoutParams(brlp);

            TextView toggle = makeChip(expanded ? "收起" : "展开");
            toggle.setTextSize(11.5f);
            toggle.setOnClickListener(v -> {
                if (expanded) expandedRules.remove(r.name);
                else expandedRules.add(r.name);
                renderAuto();
            });
            btnRow.addView(toggle);

            if (expanded) {
                TextView addFeat = makeChip("＋特征");
                addFeat.setTextSize(11.5f);
                addFeat.setOnClickListener(v -> startAddFeature(r, -1));
                btnRow.addView(addFeat);

                TextView pickGroup = makeChip("绑组");
                pickGroup.setTextSize(11.5f);
                pickGroup.setOnClickListener(v -> chooseGroupFor(r));
                btnRow.addView(pickGroup);
            }

            TextView del = makeChip("删");
            del.setTextSize(11.5f);
            del.setTextColor(getColor(R.color.danger));
            del.setOnClickListener(v -> {
                rules.remove(r);
                TrackStore.saveRules(this, rules);
                renderAuto();
                notifyService();
            });
            btnRow.addView(del);

            row.addView(btnRow);

            autoContainer.addView(row);
            if (rootScroll != null) {
                rootScroll.post(() -> rootScroll.scrollTo(0, keepScroll));
            }
        }
    }

    /** 缩略图：一块小屏幕 + 高亮这块区域，区域里填当初采到的灰度内容。 */
    private Bitmap featureThumb(AutoRule.Feature f) {
        return featureThumb(f, 132, 74, false);
    }

    /** grid=true 时画出 16x16 的采样网格，放大看时能知道每个格子就是一个采样点。 */
    private Bitmap featureThumb(AutoRule.Feature f, int W, int H, boolean grid) {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF0B0E13);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1);
        p.setColor(0xFF2A3140);
        c.drawRect(0.5f, 0.5f, W - 0.5f, H - 0.5f, p);

        float l = f.fx * W;
        float t = f.fy * H;
        float rw = Math.max(4f, f.fw * W);
        float rh = Math.max(4f, f.fh * H);
        if (l + rw > W) rw = W - l;
        if (t + rh > H) rh = H - t;

        int g = AutoRule.GRID;
        int[] tpl = null;
        if (!f.tpls.isEmpty()) tpl = f.tpls.get(0);
        else if (!f.etpls.isEmpty()) tpl = f.etpls.get(0);

        Paint cell = new Paint();
        for (int ty = 0; ty < g; ty++) {
            for (int tx = 0; tx < g; tx++) {
                int v = 90;
                if (tpl != null && ty * g + tx < tpl.length) {
                    v = Math.max(0, Math.min(255, tpl[ty * g + tx]));
                }
                cell.setColor(0xFF000000 | (v << 16) | (v << 8) | v);
                float x0 = l + rw * tx / g;
                float y0 = t + rh * ty / g;
                float x1 = l + rw * (tx + 1) / g;
                float y1 = t + rh * (ty + 1) / g;
                c.drawRect(x0, y0, x1, y1, cell);
            }
        }

        if (grid) {
            Paint gl = new Paint();
            gl.setStyle(Paint.Style.STROKE);
            gl.setStrokeWidth(1);
            gl.setColor(0x2255E0C8);
            for (int i = 1; i < g; i++) {
                float x = l + rw * i / g;
                float y = t + rh * i / g;
                c.drawLine(x, t, x, t + rh, gl);
                c.drawLine(l, y, l + rw, y, gl);
            }
        }

        Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(grid ? 3 : 2);
        edge.setColor(f.negate ? 0xFFFF8A65 : 0xFF55E0C8);
        c.drawRect(l, t, l + rw, t + rh, edge);
        return b;
    }

    /** 点缩略图 → 放大看这块到底框了什么。 */
    private void showFeaturePreview(final AutoRule host, final int index) {
        if (index < 0 || index >= host.features.size()) return;
        final AutoRule.Feature f = host.features.get(index);

        ImageView iv = new ImageView(this);
        iv.setImageBitmap(featureThumb(f, 660, 371, true));
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setPadding(dp(10), dp(10), dp(10), dp(6));

        new AlertDialog.Builder(this)
                .setTitle(host.name + " · 第 " + (index + 1) + " 块")
                .setMessage(f.describe()
                        + "\n灰度模板 " + f.tpls.size() + " 份 · 边缘模板 " + f.etpls.size()
                        + " 份 · 网格 = 16×16 采样点")
                .setView(iv)
                .setPositiveButton("关闭", null)
                .setNeutralButton("重框这块", (d, w) -> startAddFeature(host, index))
                .show();
    }

    private void startAddAuto() {        if (groups.isEmpty()) {
            toast("先建个分组、放几首歌");
            return;
        }
        final EditText et = new EditText(this);
        et.setText("佣兵");
        et.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this)
                .setTitle("识别状态")
                .setMessage("给这个状态起个名字。下一步会截一帧画面让你框选它出现时的特征。")
                .setView(et)
                .setPositiveButton("下一步", (d, w) -> {
                    String n = et.getText().toString().trim();
                    if (n.isEmpty()) return;
                    pendingAutoName = n;
                    pendingFeatureHost = null;
                    askSource();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void bindNormUi() {
        cbNorm = findViewById(R.id.cb_norm);
        btnMeasure = findViewById(R.id.btn_measure);
        lblNorm = findViewById(R.id.lbl_norm);
        if (cbNorm == null || btnMeasure == null || lblNorm == null) return;

        // 总音量
        SeekBar sv = findViewById(R.id.seek_vol);
        TextView lv = findViewById(R.id.lbl_vol);
        if (sv != null && lv != null) {
            float vol = TrackStore.getVolume(this);
            int pct = Math.round(vol * 100);
            sv.setProgress(pct);
            lv.setText("总音量  " + pct + "%");
            sv.setOnSeekBarChangeListener(new SimpleSeek() {
                @Override
                public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                    lv.setText("总音量  " + p + "%");
                    core.setVolume(p / 100f);
                    TrackStore.sp(ConfigActivity.this).edit()
                            .putFloat("volume", p / 100f).apply();
                }
            });
        }

        cbNorm.setChecked(TrackStore.normOn(this));
        cbNorm.setOnCheckedChangeListener((b, checked) -> {
            TrackStore.sp(this).edit().putBoolean(TrackStore.KEY_NORM_ON, checked).apply();
            notifyService();
            if (checked && !hasAnyMeasurement()) {
                toast("还没测过响度，点下面「测一遍所有歌」");
            }
        });
        btnMeasure.setOnClickListener(v -> measureAll());
        refreshNormLabel();
    }

    private boolean hasAnyMeasurement() {
        for (Group g : groups) {
            for (Track t : g.tracks) {
                if (t.rms > 0.001f) return true;
            }
        }
        return false;
    }

    private void refreshNormLabel() {
        if (lblNorm == null) return;
        int total = 0;
        int measured = 0;
        int shaped = 0;
        float peak = 0f;
        for (Group g : groups) {
            for (Track t : g.tracks) {
                total++;
                if (t.rms > 0.001f) measured++;
                if (t.gain < 0.995f) shaped++;
                if (t.rms > peak) peak = t.rms;
            }
        }
        if (total == 0) {
            lblNorm.setText("还没有歌可测");
        } else if (measured == 0) {
            lblNorm.setText("共 " + total + " 首，还没测过");
        } else {
            lblNorm.setText("共 " + total + " 首 · 已测 " + measured
                    + " 首 · 已压低 " + shaped + " 首\n参考电平 " + fmtDb(peak));
        }
    }

    private String fmtDb(float rms) {
        if (rms <= 0.0001f) return "—";
        return String.format(java.util.Locale.US, "%.1f dBFS",
                20 * Math.log10(rms));
    }

    /** 逐首解码测电平，然后以最响那首为基准把别的压下来。 */
    private void measureAll() {
        if (measuring) {
            toast("正在测，等它跑完");
            return;
        }
        final List<Track> all = new java.util.ArrayList<>();
        for (Group g : groups) all.addAll(g.tracks);
        if (all.isEmpty()) {
            toast("还没有歌");
            return;
        }

        measuring = true;
        btnMeasure.setEnabled(false);
        final int total = all.size();

        new Thread(() -> {
            int readable = 0;
            for (int i = 0; i < all.size(); i++) {
                Track t = all.get(i);
                float rms = AudioLevel.measure(ConfigActivity.this, t.uri, 8000);
                t.rms = rms;
                if (rms > 0.001f) readable++;
                final int done = i + 1;
                final int okNow = readable;
                runOnUiThread(() -> lblNorm.setText("测量中 " + done + "/" + total
                        + "（能读 " + okNow + "）"));
            }

            float peak = 0f;
            for (Track t : all) {
                if (t.rms > peak) peak = t.rms;
            }
            int shaped = 0;
            if (peak > 0.005f) {
                for (Track t : all) {
                    if (t.rms <= 0.005f) {
                        t.gain = 1f;
                        continue;
                    }
                    float gg = Math.max(0.12f, Math.min(1f, peak / t.rms));
                    t.gain = gg;
                    if (gg < 0.995f) shaped++;
                }
            }

            final int okFinal = readable;
            final int shapedFinal = shaped;
            final float peakFinal = peak;
            runOnUiThread(() -> {
                measuring = false;
                btnMeasure.setEnabled(true);
                saveGroups();
                refreshNormLabel();
                notifyService();
                if (peakFinal <= 0.005f) {
                    lblNorm.setText("一首都没测出电平，可能这些文件编码特殊");
                    toast("没测出电平");
                } else {
                    toast("测完：" + okFinal + "/" + total + " 首，压低 " + shapedFinal + " 首");
                }
            });
        }, "loudness-measure").start();
    }

    /** 把当前全部配置写成一份文本，扔进「下载」，方便用电脑拉出来排查。 */
    private void exportConfig() {
        String text = buildConfigDump();
        // 同时打到 logcat，电脑端 adb logcat 直接能读，不依赖文件权限
        for (String line : text.split("\n")) {
            Log.i("BgmCfgDump", line);
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                        "bgm_overlay_export.txt");
                cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_DOWNLOADS);
                Uri uri = getContentResolver().insert(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                    if (os != null) {
                        os.write(text.getBytes("UTF-8"));
                        os.close();
                    }
                    toast("已导出到「下载」：bgm_overlay_export.txt");
                    return;
                }
            }
            java.io.File dir = android.os.Environment
                    .getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS);
            java.io.File f = new java.io.File(dir, "bgm_overlay_export.txt");
            java.io.FileWriter w = new java.io.FileWriter(f, false);
            w.write(text);
            w.close();
            toast("已导出到 " + f.getAbsolutePath());
        } catch (Throwable t) {
            toast("导出失败：" + t.getClass().getSimpleName() + " " + t.getMessage());
        }
    }

    private String buildConfigDump() {
        StringBuilder sb = new StringBuilder();
        sb.append("== 外观/音量 ==\n");
        sb.append("volume=").append(TrackStore.getVolume(this)).append('\n');
        sb.append("normOn=").append(TrackStore.normOn(this)).append('\n');
        sb.append("show_name=").append(prefs.getBoolean(TrackStore.KEY_SHOW_NAME, true)).append('\n');
        sb.append("show_state=").append(prefs.getBoolean(TrackStore.KEY_SHOW_STATE, true)).append('\n');
        sb.append("locked=").append(prefs.getBoolean(TrackStore.KEY_LOCKED, false)).append('\n');
        sb.append("auto_tol=").append(TrackStore.autoTolerance(this)).append('\n');
        sb.append("btnsize=").append(prefs.getInt(TrackStore.KEY_SIZE, -1)).append('\n');

        sb.append("\n== 分组 ==\n");
        for (Group g : groups) {
            sb.append("group=").append(g.name)
                    .append(" | tracks=").append(g.tracks.size())
                    .append(" | loop=").append(g.loopMode)
                    .append(" | float=").append(g.showFloat)
                    .append(" | last=").append(g.lastIndex).append('\n');
            for (Track t : g.tracks) {
                sb.append("   t=").append(t.title)
                        .append(" | start=").append(t.startMs)
                        .append(" | gain=").append(t.gain)
                        .append(" | rms=").append(t.rms)
                        .append(" | float=").append(t.showFloat).append('\n');
                sb.append("     uri=").append(t.uri).append('\n');
            }
        }

        sb.append("\n== 识别规则 ==\n");
        for (AutoRule r : rules) {
            sb.append("rule=").append(r.name)
                    .append(" | group=").append(r.groupName == null ? "(null)" : r.groupName)
                    .append(" | enabled=").append(r.enabled)
                    .append(" | feats=").append(r.features.size()).append('\n');
            for (AutoRule.Feature f : r.features) {
                sb.append("   f=").append(f.describe())
                        .append(" | tpls=").append(f.tpls.size())
                        .append(" | etpls=").append(f.etpls.size()).append('\n');
            }
        }
        return sb.toString();
    }

    private void requestProjection() {
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (mpm == null) {
            toast("这台机器不支持屏幕捕获");
            return;
        }
        try {
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJ);
        } catch (Throwable t) {
            toast("打不开屏幕捕获授权：" + t.getMessage());
        }
    }

    /** 切到游戏后被冻结/杀掉是最常见的问题，直接把用户送到电池优化白名单。 */
    private void askIgnoreBattery() {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
            toast("点「允许」，之后切到游戏不会被冻结");
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                toast("在列表里找到本应用，选「不限制」");
            } catch (Throwable t2) {
                toast("这台机器没有这个设置页，去「设置 → 应用 → 电池」手动改");
            }
        }
    }

    /** 只申请授权、不框选时用：等捕获就绪，然后报告结果。 */
    private void waitReady(int tries) {
        if (AutoCapture.isReady()) {
            toast("屏幕捕获已就绪，识别每半秒扫一次");
            findViewsRefresh();
            return;
        }
        String err = AutoCapture.lastError();
        if (tries <= 0) {
            toast("捕获没起来：" + (err == null || err.isEmpty() ? "未知原因" : err));
            return;
        }
        btnOverlay.postDelayed(() -> waitReady(tries - 1), 200);
    }

    private void findViewsRefresh() {
        refreshOverlayState();
        updateStatus();
    }

    private void waitCapture(int tries) {
        if (AutoCapture.isReady()) {
            Bitmap bmp = AutoCapture.snapshot();
            if (bmp != null) {
                awaitingPick = true;
                PickRegionActivity.start(this, bmp,
                        pendingAutoName != null ? pendingAutoName : "特征", REQ_REGION);
                return;
            }
        }
        if (tries <= 0) {
            toast("屏幕捕获没起来，回配置页重来一次");
            return;
        }
        btnOverlay.postDelayed(() -> waitCapture(tries - 1), 200);
    }

    /** 已经授权过就直接截图，否则先要授权。 */
    private void captureForPick() {
        if (AutoCapture.isReady()) {
            Bitmap bmp = AutoCapture.snapshot();
            if (bmp != null) {
                awaitingPick = true;
                PickRegionActivity.start(this, bmp,
                        pendingAutoName != null ? pendingAutoName : "特征", REQ_REGION);
                return;
            }
        }
        requestProjection();
    }

    private void askNegate(final AutoRule host, final AutoRule.Feature f) {
        // 现在「要像/不像」在框选界面里当场选，这个弹窗留给旧流程兜底
        addFeatureQuiet(host, f);
        TrackStore.saveRules(this, rules);
        renderAuto();
        notifyService();
    }

    private void askNegateNew(final String name, final AutoRule.Feature f) {
        List<AutoRule.Feature> one = new java.util.ArrayList<>();
        one.add(f);
        createRuleWith(name, one);
    }

    private void createRuleWith(String name, List<AutoRule.Feature> feats) {
        AutoRule r = new AutoRule(name);
        r.features.addAll(feats);
        rules.add(r);
        TrackStore.saveRules(this, rules);
        renderAuto();
        notifyService();
        chooseGroupFor(r);
    }

    /** 往规则里塞一块特征：同区域同方向的自动并成多模板，其余新增。 */
    private void addFeatureQuiet(AutoRule host, AutoRule.Feature f) {
        for (AutoRule.Feature exist : host.features) {
            if (exist.negate == f.negate && exist.sameRegion(f) && !f.isEmpty()) {
                exist.tpls.addAll(f.tpls);
                exist.etpls.addAll(f.etpls);
                return;
            }
        }
        host.features.add(f);
    }

    /** replaceIndex >= 0 时是重框某一条，否则是新增。 */
    private void startAddFeature(final AutoRule r, int replaceIndex) {
        pendingFeatureHost = r;
        pendingReplaceIndex = replaceIndex;
        pendingAutoName = null;
        askSource();
    }

    /** 图从哪来：截当前屏幕，还是从相册拿一张游戏截图。 */
    private void askSource() {
        new AlertDialog.Builder(this)
                .setTitle("用哪张画面来框")
                .setItems(new String[]{
                        "截当前屏幕（游戏画面要在前面）",
                        "从相册选一张游戏截图"
                }, (d, which) -> {
                    if (which == 0) {
                        captureForPick();
                    } else {
                        pickImage();
                    }
                })
                .setNegativeButton("取消", (d, w) -> {
                    pendingAutoName = null;
                    pendingFeatureHost = null;
                    pendingReplaceIndex = -1;
                })
                .show();
    }

    private void pickImage() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(i, REQ_IMAGE);
        } catch (Throwable t) {
            toast("没有可用的图片选择器");
        }
    }

    /** 读一张图，太大就降采样，免得撑爆内存。 */
    private Bitmap loadBitmap(Uri uri) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            java.io.InputStream in = getContentResolver().openInputStream(uri);
            BitmapFactory.decodeStream(in, null, bounds);
            if (in != null) in.close();

            int sample = 1;
            int longest = Math.max(bounds.outWidth, bounds.outHeight);
            while (longest / sample > 4000) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            in = getContentResolver().openInputStream(uri);
            Bitmap bmp = BitmapFactory.decodeStream(in, null, opts);
            if (in != null) in.close();
            return bmp;
        } catch (Throwable t) {
            Log.w("BgmCfg", "load image failed", t);
            return null;
        }
    }

    private void chooseGroupFor(final AutoRule r) {
        if (groups.isEmpty()) {
            toast("还没有分组");
            return;
        }
        String[] names = new String[groups.size()];
        for (int i = 0; i < groups.size(); i++) names[i] = groups.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("「" + r.name + "」出现时放哪个组")
                .setItems(names, (d, which) -> {
                    r.groupName = names[which];
                    TrackStore.saveRules(this, rules);
                    renderAuto();
                    notifyService();
                    toast("已绑到「" + names[which] + "」");
                })
                .setNegativeButton("先不绑", null)
                .show();
    }

    // ---------------- 播放状态回调 ----------------

    @Override
    public void onPlayerState(boolean playing, boolean paused, String groupName, int index, String title) {
        updateStatus();
        updateHighlights();
    }

    @Override
    public void onPlayerError(String message) {
        toast(message);
    }

    // ---------------- 杂项 ----------------

    private void saveGroups() {
        TrackStore.saveGroups(this, groups);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView makeChip(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(getColor(R.color.text));
        tv.setBackgroundResource(R.drawable.chip_bg);
        tv.setPadding(dp(10), dp(6), dp(10), dp(6));
        tv.setClickable(true);
        tv.setFocusable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private abstract class SimpleSeek implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }
}
