package com.fish.bgmoverlay;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.WindowManager;

import java.nio.ByteBuffer;

/**
 * 屏幕捕获（MediaProjection）。整块静态持有：配置页授权后截图取材，
 * 悬浮窗服务跑起来以后同一个实例持续出帧。
 */
public final class AutoCapture {

    private static final String TAG = "BgmAuto";

    private static MediaProjection projection;
    private static MediaProjection pending;
    private static int pendingResultCode;
    private static android.content.Intent pendingData;
    private static VirtualDisplay display;
    private static ImageReader reader;
    private static int width, height;
    private static String lastError = "";
    private static boolean releasing;
    private static android.content.Context appCtx;
    private static int nullFrames;
    private static Image latestImage;
    private static long frameCount;

    private AutoCapture() {
    }

    public static synchronized String lastError() {
        return lastError;
    }

    /**
     * 保存授权结果。注意：Android 14 要求「先有 mediaProjection 类型的前台服务」，
     * 才能调用 MediaProjectionManager.getMediaProjection() —— 所以这一步只能把
     * resultCode/data 暂存起来，交给服务在进入前台之后再取。
     */
    public static synchronized void setPendingRequest(int resultCode, android.content.Intent data) {
        pendingResultCode = resultCode;
        pendingData = data;
    }

    public static synchronized int pendingResultCode() {
        return pendingResultCode;
    }

    public static synchronized android.content.Intent pendingData() {
        return pendingData;
    }

    public static synchronized void clearPendingRequest() {
        pendingData = null;
    }

    public static synchronized void setPending(MediaProjection mp) {
        pending = mp;
    }

    public static synchronized MediaProjection takePending() {
        MediaProjection p = pending;
        pending = null;
        return p;
    }

    public static synchronized boolean hasPending() {
        return pending != null;
    }

    public static synchronized boolean isReady() {
        return reader != null;
    }

    public static synchronized int[] size() {
        return new int[]{width, height};
    }

    public static synchronized boolean install(Context ctx, MediaProjection mp) {
        release();
        if (mp == null) return false;
        projection = mp;
        appCtx = ctx.getApplicationContext();
        nullFrames = 0;

        try {
            // Android 14 强制要求：createVirtualDisplay 之前必须先注册回调，
            // 否则抛 IllegalStateException("Must register a callback before starting capture...")。
            projection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    Log.d(TAG, "projection stopped by system");
                    lastError = "投屏被系统停止";
                    release();
                }
            }, new Handler(Looper.getMainLooper()));        } catch (Throwable t) {
            Log.w(TAG, "registerCallback failed", t);
        }

        return openSession(ctx);
    }

    /**
     * 屏幕转了个方向之后重建一次：虚显的宽高是建的时候定死的，
     * 方向一变就对不上，系统会停止推帧（表现就是一直取帧失败）。
     */
    public static synchronized boolean rebuild(Context ctx) {
        if (projection == null) return false;
        try {
            if (display != null) display.release();
        } catch (Throwable ignored) {
        }
        display = null;
        try {
            if (reader != null) reader.close();
        } catch (Throwable ignored) {
        }
        reader = null;
        return openSession(ctx);
    }

    private static boolean openSession(Context ctx) {
        if (projection == null) return false;
        // 重建前先把旧的收掉，否则 createVirtualDisplay 会和旧会话打架
        try {
            if (display != null) display.release();
        } catch (Throwable ignored) {
        }
        display = null;
        try {
            if (reader != null) reader.close();
        } catch (Throwable ignored) {
        }
        reader = null;

        int w, h;
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            android.util.DisplayMetrics m = new android.util.DisplayMetrics();
            //noinspection deprecation
            wm.getDefaultDisplay().getRealMetrics(m);
            // 游戏是横屏：虚显一律按「长边 x 短边」建，这样竖屏授权、横屏开打也能对得上。
            // 竖屏时截出来的画面会横着，不影响识别（区域存的是比例）。
            w = Math.max(m.widthPixels, m.heightPixels);
            h = Math.min(m.widthPixels, m.heightPixels);
        } catch (Throwable t) {
            int a = ctx.getResources().getDisplayMetrics().widthPixels;
            int b = ctx.getResources().getDisplayMetrics().heightPixels;
            w = Math.max(a, b);
            h = Math.min(a, b);
        }
        if (w <= 0 || h <= 0) {
            lastError = "尺寸无效 " + w + "x" + h;
            return false;
        }
        int dpi = ctx.getResources().getDisplayMetrics().densityDpi;

        try {
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
            // 让 ImageReader 自己报帧：比轮询抢帧可靠，也能看出到底有没有帧进来
            reader.setOnImageAvailableListener(r -> {
                Image img = null;
                try {
                    img = r.acquireLatestImage();
                } catch (Throwable t) {
                    return;
                }
                if (img == null) return;
                frameCount++;
                synchronized (AutoCapture.class) {
                    Image old = latestImage;
                    latestImage = img;
                    if (old != null) {
                        try {
                            old.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }, new Handler(Looper.getMainLooper()));

            display = projection.createVirtualDisplay("bgm-capture", w, h, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.getSurface(), null, new Handler(Looper.getMainLooper()));
            width = w;
            height = h;
            lastError = "";
            Log.d(TAG, "session opened " + w + "x" + h + " dpi " + dpi);
            return true;
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            Log.w(TAG, "open session failed (" + w + "x" + h + " dpi " + dpi + ")", t);
            return false;
        }
    }

    public static synchronized void release() {
        if (releasing) return;
        releasing = true;
        try {
            synchronized (AutoCapture.class) {
                if (latestImage != null) {
                    try {
                        latestImage.close();
                    } catch (Throwable ignored) {
                    }
                    latestImage = null;
                }
            }
            try {
                if (display != null) display.release();
            } catch (Throwable ignored) {
            }
            display = null;
            try {
                if (reader != null) reader.close();
            } catch (Throwable ignored) {
            }
            reader = null;
            try {
                if (projection != null) projection.stop();
            } catch (Throwable ignored) {
            }
            projection = null;
            width = height = 0;
        } finally {
            releasing = false;
        }
    }

    /**
     * 取一块区域（屏幕比例），缩成 16x16 灰度。
     * 返回 null 表示这一帧拿不到（刚启动/被回收）。
     */
    public static synchronized int[] grab(float fx, float fy, float fw, float fh) {
        return grabGrid(fx, fy, fw, fh, AutoRule.GRID);
    }

    /** 取同一块区域的 16x16 边缘强度图：UI 边框会亮，平滑场景会暗。 */
    public static synchronized int[] grabEdge(float fx, float fy, float fw, float fh) {
        final int n = 32;
        int[] g = grabGrid(fx, fy, fw, fh, n);
        if (g == null) return null;
        int[] out = new int[AutoRule.GRID * AutoRule.GRID];
        for (int y = 0; y < AutoRule.GRID; y++) {
            for (int x = 0; x < AutoRule.GRID; x++) {
                int acc = 0;
                int cnt = 0;
                for (int dy = 0; dy < 2; dy++) {
                    for (int dx = 0; dx < 2; dx++) {
                        int px = x * 2 + dx;
                        int py = y * 2 + dy;
                        if (px < 1 || px >= n - 1 || py < 1 || py >= n - 1) continue;
                        int gx = g[py * n + px + 1] - g[py * n + px - 1];
                        int gy = g[(py + 1) * n + px] - g[(py - 1) * n + px];
                        acc += Math.min(255, Math.abs(gx) + Math.abs(gy));
                        cnt++;
                    }
                }
                out[y * AutoRule.GRID + x] = cnt > 0 ? acc / cnt : 0;
            }
        }
        return out;
    }

    private static int[] grabGrid(float fx, float fy, float fw, float fh, int n) {
        if (reader == null) return null;
        Image img;
        synchronized (AutoCapture.class) {
            img = latestImage;
        }
        if (img == null) {
            lastError = "无帧";
            nullFrames++;
            if (nullFrames >= 10 && projection != null && appCtx != null) {
                nullFrames = 0;
                Log.w(TAG, "too many empty frames, rebuilding session");
                openSession(appCtx);
            }
            return null;
        }
        nullFrames = 0;
        if (img == null) return null;
        try {
            Image.Plane plane = img.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int rowStride = plane.getRowStride();
            int pxStride = plane.getPixelStride();
            int iw = img.getWidth();
            int ih = img.getHeight();
            if (iw <= 0 || ih <= 0) return null;

            int x0 = clampInt((int) (fx * iw), 0, iw - 1);
            int y0 = clampInt((int) (fy * ih), 0, ih - 1);
            int rw = Math.max(1, (int) (fw * iw));
            int rh = Math.max(1, (int) (fh * ih));
            if (x0 + rw > iw) rw = iw - x0;
            if (y0 + rh > ih) rh = ih - y0;

            int limit = buf.limit();
            int[] out = new int[n * n];
            for (int ty = 0; ty < n; ty++) {
                int sy = y0 + ty * rh / n;
                int rowOff = sy * rowStride;
                for (int tx = 0; tx < n; tx++) {
                    int sx = x0 + tx * rw / n;
                    int idx = rowOff + sx * pxStride;
                    if (idx < 0 || idx + 2 >= limit) {
                        out[ty * n + tx] = 0;
                        continue;
                    }
                    int r = buf.get(idx) & 0xFF;
                    int g2 = buf.get(idx + 1) & 0xFF;
                    int b = buf.get(idx + 2) & 0xFF;
                    out[ty * n + tx] = (r * 299 + g2 * 587 + b * 114) / 1000;
                }
            }
            return out;
        } catch (Throwable t) {
            Log.w(TAG, "grab failed", t);
            return null;
        }
        // 注意：不在这里 close img —— 它是 listener 持有的最新帧，由下一帧替换时才关
    }

    /** 截一帧整屏，给框选用。 */
    public static synchronized Bitmap snapshot() {
        Image img;
        synchronized (AutoCapture.class) {
            img = latestImage;
        }
        if (img == null) return null;
        try {
            Image.Plane plane = img.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int rowStride = plane.getRowStride();
            int pxStride = plane.getPixelStride();
            int iw = img.getWidth();
            int ih = img.getHeight();
            int rowPx = Math.max(iw, rowStride / Math.max(1, pxStride));

            Bitmap raw = Bitmap.createBitmap(rowPx, ih, Bitmap.Config.ARGB_8888);
            buf.rewind();
            raw.copyPixelsFromBuffer(buf);
            if (rowPx == iw) {
                return raw;
            }
            Bitmap out = Bitmap.createBitmap(raw, 0, 0, iw, ih);
            if (out != raw) raw.recycle();
            return out;
        } catch (Throwable t) {
            Log.w(TAG, "snapshot failed", t);
            return null;
        }
        // 同样不 close，交给 listener 处理
    }

    private static int clampInt(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
