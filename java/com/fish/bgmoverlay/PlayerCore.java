package com.fish.bgmoverlay;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 播放核心。整个 App 只有一个实例、任何时刻最多只有一个 MediaPlayer。
 * 按“分组”播放：组内可以单曲循环 / 列表循环 / 随机。
 */
public final class PlayerCore {

    private static final String TAG = "BgmPlayer";

    public interface Listener {
        void onPlayerState(boolean playing, boolean paused, String groupName, int index, String title);

        void onPlayerError(String message);
    }

    private static PlayerCore instance;

    public static synchronized PlayerCore get(Context ctx) {
        if (instance == null) {
            instance = new PlayerCore(ctx.getApplicationContext());
        }
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Random random = new Random();

    private MediaPlayer player;
    private List<Group> groups = new ArrayList<>();
    private Group currentGroup;
    private int index = -1;
    private boolean playing;
    private boolean paused;
    private float volume = 1f;
    /** 当前这首的响度均衡系数（1 = 不处理）。 */
    private float trackGain = 1f;

    /** 全局音量 × 这首的均衡系数，再写进 MediaPlayer。 */
    private void applyVolume(MediaPlayer mp) {
        if (mp == null) return;
        try {
            float v = Math.max(0f, Math.min(1f, volume * trackGain));
            mp.setVolume(v, v);
        } catch (Throwable ignored) {
        }
    }

    private PlayerCore(Context app) {
        this.app = app;
        refreshFromStore();
    }

    public void refreshFromStore() {
        groups = TrackStore.loadGroups(app);
        volume = TrackStore.getVolume(app);
        if (currentGroup != null) {
            Group again = findByName(currentGroup.name);
            if (again != null) currentGroup = again;
        }
        applyVolume(player);
    }

    private Group findByName(String name) {
        if (name == null) return null;
        for (Group g : groups) {
            if (name.equals(g.name)) return g;
        }
        return null;
    }

    public void setVolume(float v) {
        volume = Math.max(0f, Math.min(1f, v));
        applyVolume(player);
    }

    public void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public boolean isPlaying() {
        return playing;
    }

    public boolean isPausedState() {
        return paused;
    }

    public int currentIndex() {
        return index;
    }

    public String currentGroupName() {
        return currentGroup == null ? null : currentGroup.name;
    }

    public String currentTitle() {
        Group g = currentGroup;
        if (g != null && index >= 0 && index < g.tracks.size()) return g.tracks.get(index).title;
        return "";
    }

    public Group currentGroup() {
        return currentGroup;
    }

    /** 总暂停钮：在放就暂停，暂停中就继续，什么都没有就从上次那组开始。 */
    public synchronized void togglePlayPause() {
        if (playing) {
            pause();
            return;
        }
        if (paused && player != null) {
            resume();
            return;
        }
        Group g = currentGroup;
        if (g == null || g.tracks.isEmpty()) {
            if (groups.isEmpty()) {
                notifyError("还没建分组，先去配置页");
                return;
            }
            g = groups.get(0);
            if (g.tracks.isEmpty()) {
                notifyError("「" + g.name + "」里还没有歌");
                return;
            }
        }
        int idx = g.lastIndex;
        if (idx < 0 || idx >= g.tracks.size()) idx = 0;
        startGroup(g, idx);
    }

    /** 从某组的第 idx 首开始播。 */
    public synchronized void startGroup(Group g, int idx) {
        if (g == null || g.tracks.isEmpty()) {
            notifyError("这个分组里还没有歌");
            return;
        }
        int n = g.tracks.size();
        currentGroup = g;
        index = ((idx % n) + n) % n;
        startTrack(g, index);
    }

    public synchronized void pause() {
        MediaPlayer mp = player;
        if (mp != null && playing) {
            try {
                mp.pause();
            } catch (Throwable ignored) {
            }
        }
        playing = false;
        paused = mp != null;
        notifyState();
    }

    private synchronized void resume() {
        MediaPlayer mp = player;
        if (mp == null) {
            togglePlayPause();
            return;
        }
        try {
            mp.start();
            playing = true;
            paused = false;
        } catch (Throwable t) {
            notifyError("继续播放失败：" + t.getMessage());
            return;
        }
        notifyState();
    }

    public synchronized void stop() {
        releasePlayer();
        index = -1;
        notifyState();
    }

    /** 通知栏的「下一首」：组内按当前模式跳。 */
    public synchronized void next() {
        Group g = currentGroup;
        if (g == null || g.tracks.isEmpty()) return;
        int n = g.tracks.size();
        int nxt;
        if (g.loopMode == Group.LOOP_SHUFFLE && n > 1) {
            int pick;
            int guard = 0;
            do {
                pick = random.nextInt(n);
                guard++;
            } while (pick == index && guard < 12);
            nxt = pick;
        } else {
            nxt = (index + 1) % n;
        }
        startGroup(g, nxt);
    }

    /** 配置页试听：播一小段就停；会先把正在放的那首掐掉，保证不叠音。 */
    public synchronized void preview(Track t, long durationMs) {
        releasePlayer();
        trackGain = TrackStore.normOn(app) ? Math.max(0.05f, Math.min(1f, t.gain)) : 1f;
        MediaPlayer mp = new MediaPlayer();
        player = mp;
        index = -1;
        currentGroup = null;
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setDataSource(app, Uri.parse(t.uri));
            mp.setOnPreparedListener(p -> {
                if (player != p) return;
                applyVolume(p);
                if (t.startMs > 0) {
                    try {
                        p.seekTo((int) Math.min(t.startMs, Integer.MAX_VALUE));
                    } catch (Throwable ignored) {
                    }
                }
                p.start();
            });
            mp.setOnCompletionListener(p -> {
                if (player == p) {
                    releasePlayer();
                    notifyState();
                }
            });
            mp.setOnErrorListener((p, what, extra) -> {
                if (player == p) {
                    releasePlayer();
                    notifyError("试听失败（错误 " + what + "/" + extra + "）");
                }
                return true;
            });
            mp.prepareAsync();
            main.postDelayed(() -> {
                if (player == mp) {
                    releasePlayer();
                    notifyState();
                }
            }, Math.max(1200L, durationMs));
        } catch (Throwable e) {
            releasePlayer();
            notifyError("试听失败：" + e.getMessage());
        }
    }

    private synchronized void startTrack(final Group g, int i) {
        final Track t = g.tracks.get(i);
        releasePlayer();
        trackGain = TrackStore.normOn(app) ? Math.max(0.05f, Math.min(1f, t.gain)) : 1f;

        MediaPlayer mp = new MediaPlayer();
        player = mp;
        playing = false;
        paused = false;

        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setDataSource(app, Uri.parse(t.uri));
            mp.setOnPreparedListener(p -> {
                if (player != p) return;
                applyVolume(p);
                if (t.startMs > 0) {
                    try {
                        p.seekTo((int) Math.min(t.startMs, Integer.MAX_VALUE));
                    } catch (Throwable ignored) {
                    }
                }
                try {
                    p.start();
                } catch (Throwable e) {
                    notifyError("播放失败：" + t.title);
                    releasePlayer();
                    notifyState();
                    return;
                }
                playing = true;
                paused = false;
                persistLast(g, i);
                notifyState();
            });
            mp.setOnCompletionListener(p -> {
                if (player != p) return;
                playing = false;
                paused = false;
                notifyState();
                final int done = i;
                main.post(() -> {
                    if (player != p) return;
                    advance(g, done);
                });
            });
            mp.setOnErrorListener((p, what, extra) -> {
                Log.w(TAG, "MediaPlayer error " + what + "/" + extra + " on " + t.uri);
                if (player == p) {
                    releasePlayer();
                    notifyError("放不了这首：" + t.title + "（错误 " + what + "/" + extra + "）");
                    notifyState();
                }
                return true;
            });
            mp.prepareAsync();
            notifyState();
        } catch (Throwable e) {
            Log.w(TAG, "startTrack failed", e);
            releasePlayer();
            notifyError("打不开文件：" + t.title);
            notifyState();
        }
    }

    /** 一首播完之后按组的模式决定下一首。 */
    private void advance(Group g, int done) {
        int n = g.tracks.size();
        if (n <= 0) return;
        int next;
        if (g.loopMode == Group.LOOP_ONE) {
            next = done;
        } else if (g.loopMode == Group.LOOP_SHUFFLE) {
            if (n == 1) {
                next = done;
            } else {
                int pick;
                int guard = 0;
                do {
                    pick = random.nextInt(n);
                    guard++;
                } while (pick == done && guard < 12);
                next = pick;
            }
        } else {
            next = (done + 1) % n;
        }
        if (next < 0 || next >= n) next = 0;
        index = next;
        startTrack(g, next);
    }

    private void persistLast(Group g, int i) {
        g.lastIndex = i;
        try {
            List<Group> all = TrackStore.loadGroups(app);
            for (Group x : all) {
                if (x.name.equals(g.name)) {
                    x.lastIndex = i;
                    break;
                }
            }
            TrackStore.saveGroups(app, all);
        } catch (Throwable ignored) {
        }
    }

    private void releasePlayer() {
        MediaPlayer mp = player;
        player = null;
        playing = false;
        paused = false;
        if (mp == null) return;
        try {
            mp.setOnPreparedListener(null);
            mp.setOnCompletionListener(null);
            mp.setOnErrorListener(null);
            mp.reset();
        } catch (Throwable ignored) {
        }
        try {
            mp.release();
        } catch (Throwable ignored) {
        }
    }

    private void notifyState() {
        final boolean p = playing;
        final boolean pa = paused;
        final int idx = index;
        final String gname = currentGroupName();
        final String title = currentTitle();
        main.post(() -> {
            for (Listener l : listeners) {
                try {
                    l.onPlayerState(p, pa, gname, idx, title);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private void notifyError(String msg) {
        Log.w(TAG, "error: " + msg);
        main.post(() -> {
            for (Listener l : listeners) {
                try {
                    l.onPlayerError(msg);
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
