package com.fish.bgmoverlay;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * 悬浮圆钮。左侧永远是那颗半透明圆，右侧可以挂一条歌名标签（宽度不够时自动省略）。
 * 不带标签时就是一整颗居中的圆。
 */
public class OverlayButtonView extends View {

    public static final int KIND_PLAY = 0;
    public static final int KIND_PAUSE = 1;

    private final int kind;
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path glyph = new Path();
    private final RectF tmpRect = new RectF();

    private boolean playing;
    private boolean locked;
    private boolean active;
    private boolean dimmed;
    private int fillAlpha = 140;
    private float pressScale = 1f;
    private ValueAnimator pressAnim;
    private String label;

    public OverlayButtonView(Context c, int kind) {
        super(c);
        this.kind = kind;
        fillPaint.setStyle(Paint.Style.FILL);
        ringPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStyle(Paint.Style.FILL);
        dotPaint.setStyle(Paint.Style.FILL);
        labelBgPaint.setStyle(Paint.Style.FILL);
        labelPaint.setAntiAlias(true);
        labelPaint.setFakeBoldText(true);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        updateAlpha(1f);
    }

    public void setPlaying(boolean playing) {
        if (this.playing != playing) {
            this.playing = playing;
            invalidate();
        }
    }

    public void setLocked(boolean locked) {
        if (this.locked != locked) {
            this.locked = locked;
            invalidate();
        }
    }

    /** 这一颗就是当前正在响的那首：描边点亮成青色。 */
    public void setActive(boolean active) {
        if (this.active != active) {
            this.active = active;
            invalidate();
        }
    }

    /** 挂在圆右边的歌名；null/空 = 纯圆钮。 */
    public void setLabel(String label) {
        if (label == null) label = "";
        if (!label.equals(this.label == null ? "" : this.label)) {
            this.label = label;
            invalidate();
        }
    }

    /** 0..1 的填充不透明度。 */
    public void updateAlpha(float a) {
        a = Math.max(0.12f, Math.min(1f, a));
        fillAlpha = (int) (a * 190);
        invalidate();
    }

    public void setDimmed(boolean dimmed) {
        if (this.dimmed != dimmed) {
            this.dimmed = dimmed;
            invalidate();
        }
    }

    public void pressFeedback(boolean down) {
        float target = down ? 0.95f : 1f;
        if (pressAnim != null) pressAnim.cancel();
        pressAnim = ValueAnimator.ofFloat(pressScale, target);
        pressAnim.setDuration(90);
        pressAnim.setInterpolator(new DecelerateInterpolator());
        pressAnim.addUpdateListener(a -> {
            pressScale = (float) a.getAnimatedValue();
            setScaleX(pressScale);
            setScaleY(pressScale);
        });
        pressAnim.start();
    }

    private float dp(float v) {
        return getResources().getDisplayMetrics().density * v;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;

        float size = Math.min(w, h);
        float stroke = Math.max(1.5f, size * 0.022f);
        boolean hasLabel = label != null && !label.isEmpty();
        float cx = w / 2f;
        float cy = h / 2f;
        float radius = size / 2f - stroke;

        // 底色：近黑半透明
        int baseAlpha = (int) (fillAlpha * (dimmed ? 0.45f : 1f));
        fillPaint.setColor(Color.argb(baseAlpha, 12, 16, 22));
        canvas.drawCircle(cx, cy, radius, fillPaint);

        // 内层柔光，让按钮在亮画面上也不糊
        fillPaint.setColor(Color.argb((int) (baseAlpha * 0.55f), 255, 255, 255));
        canvas.drawCircle(cx, cy, radius * 0.92f, fillPaint);

        // 描边：激活时青色，锁定时琥珀色
        int ringColor;
        if (active) {
            ringColor = Color.argb(dimmed ? 150 : 235, 85, 224, 200);
        } else if (locked) {
            ringColor = Color.argb(dimmed ? 120 : 210, 255, 178, 94);
        } else {
            ringColor = Color.argb(dimmed ? 90 : 190, 255, 255, 255);
        }
        ringPaint.setColor(ringColor);
        ringPaint.setStrokeWidth(stroke);
        canvas.drawCircle(cx, cy, radius - stroke / 2f, ringPaint);

        // 图标
        int iconColor = Color.argb(dimmed ? 150 : 245, 236, 244, 255);
        iconPaint.setColor(iconColor);

        if (hasLabel) {
            // 有名字就把名字放进圆里，不再在外面挂一条胶囊
            drawLabelInside(canvas, cx, cy, radius, dimmed);
        } else {
            boolean drawPauseBars = (kind == KIND_PAUSE) || playing;
            if (drawPauseBars) {
                drawPauseBars(canvas, cx, cy, radius);
            } else {
                drawPlayTriangle(canvas, cx, cy, radius);
            }
        }

        // 锁定时右下角小锁点
        if (locked) {
            dotPaint.setColor(Color.argb(220, 255, 178, 94));
            float dotR = Math.max(1.6f, radius * 0.075f);
            canvas.drawCircle(cx + radius * 0.62f, cy + radius * 0.62f, dotR, dotPaint);
        }
    }

    /** 把「组名 · 曲名」拆两行塞进圆里，字号按长度自动缩。 */
    private void drawLabelInside(Canvas canvas, float cx, float cy, float radius, boolean dimmed) {
        String[] parts = label.split(" · ", 2);
        String line1 = parts[0];
        String line2 = parts.length > 1 ? parts[1] : null;

        float maxW = radius * 1.66f;
        float ts = Math.max(dp(9), radius * 0.32f);
        labelPaint.setTextSize(ts);
        labelPaint.setTextAlign(Paint.Align.CENTER);

        int guard = 0;
        while (ts > dp(8) && guard++ < 40) {
            boolean fits = labelPaint.measureText(line1) <= maxW
                    && (line2 == null || labelPaint.measureText(line2) <= maxW);
            if (fits) break;
            ts -= 0.5f;
            labelPaint.setTextSize(ts);
        }
        line1 = fitText(line1, maxW);
        if (line2 != null) line2 = fitText(line2, maxW);

        labelPaint.setColor(active
                ? Color.argb(248, 85, 224, 200)
                : Color.argb(dimmed ? 190 : 244, 236, 244, 255));

        float rowH = ts * 1.16f;
        float totalH = line2 != null ? rowH * 2 : rowH;
        float firstBaseline = cy - totalH / 2f + ts * 0.82f;

        canvas.drawText(line1, cx, firstBaseline, labelPaint);
        if (line2 != null) {
            canvas.drawText(line2, cx, firstBaseline + rowH, labelPaint);
        }

        // 正在播的那颗：底部一个小点
        if (playing) {
            dotPaint.setColor(Color.argb(235, 85, 224, 200));
            float dotR = Math.max(1.5f, radius * 0.07f);
            canvas.drawCircle(cx, cy + radius * 0.70f, dotR, dotPaint);
        }
    }

    private String fitText(String s, float maxW) {
        if (labelPaint.measureText(s) <= maxW) return s;
        String t = s;
        while (t.length() > 1 && labelPaint.measureText(t + "…") > maxW) {
            t = t.substring(0, t.length() - 1);
        }
        return t + "…";
    }

    private void drawLabel(Canvas canvas, float left, float w, float cy, float size, int baseAlpha) {
        float h = size * 0.58f;
        float l = left + dp(2);
        float r = w - dp(1);
        if (r - l < dp(12)) return;

        labelBgPaint.setColor(Color.argb(Math.min(255, (int) (baseAlpha * 0.9f)), 12, 16, 22));
        tmpRect.set(l, cy - h / 2f, r, cy + h / 2f);
        canvas.drawRoundRect(tmpRect, h / 2f, h / 2f, labelBgPaint);

        float textSize = Math.max(dp(10), size * 0.3f);
        labelPaint.setTextSize(textSize);
        labelPaint.setColor(Color.argb(dimmed ? 170 : 238, 233, 240, 248));
        if (active) {
            labelPaint.setColor(Color.argb(245, 85, 224, 200));
        }

        float maxW = (r - l) - dp(14);
        String text = label;
        if (labelPaint.measureText(text) > maxW) {
            while (text.length() > 1 && labelPaint.measureText(text + "…") > maxW) {
                text = text.substring(0, text.length() - 1);
            }
            text = text + "…";
        }
        float tw = labelPaint.measureText(text);
        float baseline = cy + textSize * 0.36f;
        canvas.drawText(text, (l + r) / 2f - tw / 2f, baseline, labelPaint);
    }

    private void drawPlayTriangle(Canvas canvas, float cx, float cy, float radius) {
        float r = radius * 0.42f;
        glyph.reset();
        glyph.moveTo(cx - r * 0.62f, cy - r);
        glyph.lineTo(cx - r * 0.62f, cy + r);
        glyph.lineTo(cx + r * 1.02f, cy);
        glyph.close();
        canvas.drawPath(glyph, iconPaint);
    }

    private void drawPauseBars(Canvas canvas, float cx, float cy, float radius) {
        float barH = radius * 0.78f;
        float barW = Math.max(2f, radius * 0.2f);
        float gap = radius * 0.20f;
        float radiusCorner = barW * 0.4f;
        tmpRect.set(cx - gap / 2f - barW, cy - barH / 2f, cx - gap / 2f, cy + barH / 2f);
        canvas.drawRoundRect(tmpRect, radiusCorner, radiusCorner, iconPaint);
        tmpRect.set(cx + gap / 2f, cy - barH / 2f, cx + gap / 2f + barW, cy + barH / 2f);
        canvas.drawRoundRect(tmpRect, radiusCorner, radiusCorner, iconPaint);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (pressAnim != null) pressAnim.cancel();
        super.onDetachedFromWindow();
    }
}
