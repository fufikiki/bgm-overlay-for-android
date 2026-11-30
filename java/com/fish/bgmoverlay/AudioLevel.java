package com.fish.bgmoverlay;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * 粗略测一首歌有多响：解码开头一段，算 RMS（均方根电平）。
 * 不做 EBU R128 那种积分响度，够用来把不同来源的 BGM 拉平就行。
 */
public final class AudioLevel {

    private AudioLevel() {
    }

    /**
     * @return 0..1 的 RMS；失败（格式不支持、文件坏、超时）返回 -1。
     */
    public static float measure(Context ctx, String uriStr, long budgetMs) {
        MediaExtractor ex = null;
        MediaCodec codec = null;
        try {
            ex = new MediaExtractor();
            ex.setDataSource(ctx, Uri.parse(uriStr), null);

            int trackIndex = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    trackIndex = i;
                    fmt = f;
                    break;
                }
            }
            if (trackIndex < 0 || fmt == null) return -1f;
            ex.selectTrack(trackIndex);

            String mime = fmt.getString(MediaFormat.KEY_MIME);
            if (mime == null) return -1f;
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            double sum = 0;
            long count = 0;
            boolean inputDone = false;
            boolean outputDone = false;
            long deadline = System.currentTimeMillis() + Math.max(1500L, budgetMs);

            while (!outputDone && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(2000);
                    if (inIdx >= 0) {
                        ByteBuffer in = codec.getInputBuffer(inIdx);
                        int size = in == null ? -1 : ex.readSampleData(in, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }

                int outIdx = codec.dequeueOutputBuffer(info, 2000);
                if (outIdx >= 0) {
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                    if (info.size > 0) {
                        ByteBuffer out = codec.getOutputBuffer(outIdx);
                        if (out != null) {
                            out.position(info.offset);
                            out.limit(info.offset + info.size);
                            out.order(ByteOrder.nativeOrder());
                            ShortBuffer sb = out.asShortBuffer();
                            while (sb.hasRemaining()) {
                                double v = sb.get() / 32768.0;
                                sum += v * v;
                                count++;
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                }
            }

            if (count < 1000) return -1f;
            return (float) Math.sqrt(sum / count);
        } catch (Throwable t) {
            return -1f;
        } finally {
            try {
                if (codec != null) {
                    codec.stop();
                    codec.release();
                }
            } catch (Throwable ignored) {
            }
            try {
                if (ex != null) ex.release();
            } catch (Throwable ignored) {
            }
        }
    }
}
