package com.fish.bgmoverlay;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 在一张截图上拖框，定下要盯的区域。
 * 同一张图可以连续框好几块，「完成」时一次带回。
 */
public class PickRegionActivity extends Activity {

    public static Bitmap sBitmap;
    /** 这次框出来的所有特征（带各自的 要像/不像）。取消返回时为 null。 */
    public static List<AutoRule.Feature> sResults;

    /** 用 startActivityForResult 拉起，结果在 onActivityResult 里取。 */
    public static void start(Activity act, Bitmap bmp, String name, int reqCode) {
        sBitmap = bmp;
        sResults = null;
        Intent i = new Intent(act, PickRegionActivity.class);
        i.putExtra("name", name);
        try {
            act.startActivityForResult(i, reqCode);
        } catch (Throwable t) {
            sBitmap = null;
        }
    }

    private PickerView picker;
    private TextView info;
    private TextView kindChip;
    private LinearLayout bar;
    private String ruleName = "状态";

    private final List<AutoRule.Feature> results = new ArrayList<>();
    private boolean negateMode;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 全屏横屏：截图是 2376x1080，竖着放只有一半宽，框不准
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN,
                android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);

        ruleName = getIntent().getStringExtra("name");
        if (ruleName == null) ruleName = "状态";

        if (sBitmap == null) {
            finish();
            return;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        picker = new PickerView(this, sBitmap);
        root.addView(picker, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        android.graphics.drawable.GradientDrawable barBg =
                new android.graphics.drawable.GradientDrawable();
        barBg.setColor(0xE60E1116);
        barBg.setCornerRadius(dp(12));
        barBg.setStroke(dp(1), 0xFF2A3140);
        bar.setBackground(barBg);
        bar.setPadding(dp(12), dp(7), dp(10), dp(7));
        // 一开始藏起来：框的时候别挡画面
        bar.setVisibility(View.GONE);

        info = new TextView(this);
        info.setText("拖一个框");
        info.setTextColor(0xFF93A0B4);
        info.setTextSize(12);
        info.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bar.addView(info);

        // 这块是「要像」还是「不像」——一次截图就能连着框好几块，各自不同
        kindChip = new TextView(this);
        kindChip.setText("要像");
        kindChip.setTextSize(12);
        kindChip.setPadding(dp(10), dp(6), dp(10), dp(6));
        kindChip.setBackgroundResource(R.drawable.chip_bg);
        kindChip.setTextColor(0xFF55E0C8);
        kindChip.setClickable(true);
        LinearLayout.LayoutParams kclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kclp.leftMargin = dp(8);
        kindChip.setLayoutParams(kclp);
        kindChip.setOnClickListener(v -> {
            negateMode = !negateMode;
            kindChip.setText(negateMode ? "不像" : "要像");
            kindChip.setTextColor(negateMode ? 0xFFFF8A65 : 0xFF55E0C8);
        });
        bar.addView(kindChip);

        Button reset = new Button(this);
        reset.setText("重来");
        reset.setAllCaps(false);
        reset.setTextSize(13);
        reset.setTextColor(0xFFE9EEF5);
        reset.setBackgroundResource(R.drawable.btn_ghost);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dp(66), dp(40));
        rlp.leftMargin = dp(8);
        reset.setLayoutParams(rlp);
        reset.setOnClickListener(v -> picker.clear());
        bar.addView(reset);

        Button add = new Button(this);
        add.setText("加入");
        add.setAllCaps(false);
        add.setTextSize(13);
        add.setTextColor(0xFF07211D);
        add.setBackgroundResource(R.drawable.btn_primary);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(72), dp(40));
        alp.leftMargin = dp(8);
        add.setLayoutParams(alp);
        add.setOnClickListener(v -> addSelection());
        bar.addView(add);

        Button done = new Button(this);
        done.setText("完成");
        done.setAllCaps(false);
        done.setTextSize(13);
        done.setTextColor(0xFF55E0C8);
        done.setBackgroundResource(R.drawable.btn_ghost);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(72), dp(40));
        dlp.leftMargin = dp(8);
        done.setLayoutParams(dlp);
        done.setOnClickListener(v -> done());
        bar.addView(done);

        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.gravity = Gravity.BOTTOM | Gravity.END;
        barLp.setMargins(0, 0, dp(14), dp(14));
        root.addView(bar, barLp);

        setContentView(root);
    }

    private void showBar() {
        if (bar != null && bar.getVisibility() != View.VISIBLE) {
            bar.setVisibility(View.VISIBLE);
        }
    }

    private void hideBar() {
        if (bar != null && bar.getVisibility() != View.GONE) {
            bar.setVisibility(View.GONE);
        }
    }

    private void updateInfo() {
        if (info == null) return;
        StringBuilder sb = new StringBuilder();
        if (results.isEmpty()) {
            sb.append("拖一个框");
        } else {
            sb.append("已加 ").append(results.size()).append(" 块");
        }
        if (picker != null && picker.hasSel()) {
            RectF sel = picker.selectionInBitmap();
            if (sel != null && sel.width() > 4 && sel.height() > 4) {
                sb.append(" · 这块 ")
                        .append(Math.round(sel.width() / sBitmap.getWidth() * 100))
                        .append("%×")
                        .append(Math.round(sel.height() / sBitmap.getHeight() * 100))
                        .append("%");
            }
        }
        info.setText(sb.toString());
    }

    /** 把当前框收下一块，清掉选区继续框下一块。 */
    private void addSelection() {
        RectF sel = picker.selectionInBitmap();
        if (sel == null || sel.width() < 6 || sel.height() < 6) {
            info.setText("先拖一个框出来");
            showBar();
            return;
        }
        AutoRule.Feature f = buildFeature(sel);
        f.negate = negateMode;
        results.add(f);
        picker.clear();
        updateInfo();
        showBar();
    }

    private void done() {
        if (results.isEmpty()) {
            info.setText("还一块都没加");
            showBar();
            return;
        }
        sResults = new ArrayList<>(results);
        sBitmap = null;
        finish();
    }

    private AutoRule.Feature buildFeature(RectF sel) {
        Bitmap bmp = sBitmap;
        int bw = bmp.getWidth();
        int bh = bmp.getHeight();

        AutoRule.Feature f = new AutoRule.Feature();
        f.fx = Math.max(0f, Math.min(1f, sel.left / bw));
        f.fy = Math.max(0f, Math.min(1f, sel.top / bh));
        f.fw = Math.max(0.01f, Math.min(1f - f.fx, sel.width() / bw));
        f.fh = Math.max(0.01f, Math.min(1f - f.fy, sel.height() / bh));
        f.tpls.add(sampleTemplate(bmp, sel));
        f.etpls.add(sampleEdge(bmp, sel));
        return f;
    }

    private int[] sampleTemplate(Bitmap bmp, RectF roi) {
        int g = AutoRule.GRID;
        int[] out = new int[g * g];
        int bw = bmp.getWidth();
        int bh = bmp.getHeight();
        for (int ty = 0; ty < g; ty++) {
            for (int tx = 0; tx < g; tx++) {
                int sx = (int) (roi.left + tx * roi.width() / g);
                int sy = (int) (roi.top + ty * roi.height() / g);
                sx = Math.max(0, Math.min(bw - 1, sx));
                sy = Math.max(0, Math.min(bh - 1, sy));
                int c = bmp.getPixel(sx, sy);
                int r = (c >> 16) & 0xFF;
                int gg = (c >> 8) & 0xFF;
                int b = c & 0xFF;
                out[ty * g + tx] = (r * 299 + gg * 587 + b * 114) / 1000;
            }
        }
        return out;
    }

    /** 同一块区域的边缘强度模板：UI 边框会亮，平滑场景会暗。 */
    private int[] sampleEdge(Bitmap bmp, RectF roi) {
        final int n = 32;
        int g = AutoRule.GRID;
        int bw = bmp.getWidth();
        int bh = bmp.getHeight();
        int[] src = new int[n * n];
        for (int ty = 0; ty < n; ty++) {
            for (int tx = 0; tx < n; tx++) {
                int sx = (int) (roi.left + tx * roi.width() / n);
                int sy = (int) (roi.top + ty * roi.height() / n);
                sx = Math.max(0, Math.min(bw - 1, sx));
                sy = Math.max(0, Math.min(bh - 1, sy));
                int c = bmp.getPixel(sx, sy);
                int r = (c >> 16) & 0xFF;
                int gg = (c >> 8) & 0xFF;
                int b = c & 0xFF;
                src[ty * n + tx] = (r * 299 + gg * 587 + b * 114) / 1000;
            }
        }
        int[] out = new int[g * g];
        for (int y = 0; y < g; y++) {
            for (int x = 0; x < g; x++) {
                int acc = 0;
                int cnt = 0;
                for (int dy = 0; dy < 2; dy++) {
                    for (int dx = 0; dx < 2; dx++) {
                        int px = x * 2 + dx;
                        int py = y * 2 + dy;
                        if (px < 1 || px >= n - 1 || py < 1 || py >= n - 1) continue;
                        int gx = src[py * n + px + 1] - src[py * n + px - 1];
                        int gy = src[(py + 1) * n + px] - src[(py - 1) * n + px];
                        acc += Math.min(255, Math.abs(gx) + Math.abs(gy));
                        cnt++;
                    }
                }
                out[y * g + x] = cnt > 0 ? acc / cnt : 0;
            }
        }
        return out;
    }

    /** 拿到焦点后再钉一次全屏，有些机器 onCreate 里设会被状态栏抢回来。 */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) return;
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onBackPressed() {
        // 直接返回 = 取消这次框选，不带回任何特征
        sResults = null;
        sBitmap = null;
        super.onBackPressed();
    }

    /** 显示整屏截图，手指拖出选区。 */
    private class PickerView extends View {
        private final Bitmap bmp;
        private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint dimPaint = new Paint();
        private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF dst = new RectF();
        private final RectF sel = new RectF();
        private boolean hasSel;
        private boolean dragging;
        private float startX, startY;

        PickerView(Context c, Bitmap b) {
            super(c);
            this.bmp = b;
            dimPaint.setColor(0x99000000);
            edgePaint.setStyle(Paint.Style.STROKE);
            edgePaint.setStrokeWidth(3f);
            edgePaint.setColor(0xFF55E0C8);
            gridPaint.setStyle(Paint.Style.STROKE);
            gridPaint.setStrokeWidth(1f);
            gridPaint.setColor(0x8055E0C8);
        }

        boolean hasSel() {
            return hasSel;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int vw = getWidth();
            int vh = getHeight();
            if (vw == 0 || vh == 0) return;
            float scale = Math.min(vw / (float) bmp.getWidth(), vh / (float) bmp.getHeight());
            float w = bmp.getWidth() * scale;
            float h = bmp.getHeight() * scale;
            dst.set((vw - w) / 2f, (vh - h) / 2f, (vw - w) / 2f + w, (vh - h) / 2f + h);
            canvas.drawBitmap(bmp, null, dst, bmpPaint);

            if (!hasSel) return;

            // 选区外压暗
            canvas.save();
            canvas.clipRect(sel, android.graphics.Region.Op.DIFFERENCE);
            canvas.drawRect(dst, dimPaint);
            canvas.restore();

            canvas.drawRect(sel, edgePaint);
            float cx = sel.centerX();
            float cy = sel.centerY();
            canvas.drawLine(cx, sel.top, cx, sel.bottom, gridPaint);
            canvas.drawLine(sel.left, cy, sel.right, cy, gridPaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    // 先别动现有选区，也不收确认条 —— 等确认真的在拖再说
                    startX = e.getX();
                    startY = e.getY();
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging && Math.hypot(e.getX() - startX, e.getY() - startY) > dp(8)) {
                        dragging = true;
                        hideBar();
                    }
                    if (!dragging) return true;
                    sel.set(Math.min(startX, e.getX()), Math.min(startY, e.getY()),
                            Math.max(startX, e.getX()), Math.max(startY, e.getY()));
                    hasSel = true;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!dragging) return true;
                    dragging = false;
                    boolean bigEnough = sel.width() > dp(12) && sel.height() > dp(12);
                    if (!bigEnough && info != null) {
                        info.setText("框太小了，再拖大一点");
                    }
                    updateInfo();
                    showBar();
                    invalidate();
                    return true;
            }
            return super.onTouchEvent(e);
        }

        void clear() {
            hasSel = false;
            sel.setEmpty();
            hideBar();
            updateInfo();
            invalidate();
        }

        /** 选区换算成 bitmap 像素坐标。 */
        RectF selectionInBitmap() {
            if (!hasSel || dst.width() <= 0) return null;
            float sx = bmp.getWidth() / dst.width();
            float sy = bmp.getHeight() / dst.height();
            return new RectF(
                    (sel.left - dst.left) * sx,
                    (sel.top - dst.top) * sy,
                    (sel.right - dst.left) * sx,
                    (sel.bottom - dst.top) * sy);
        }
    }
}
