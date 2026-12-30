package com.wumin.wuminpy.capture;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import org.json.JSONObject;

import com.wumin.logger.AppLog;
import com.wumin.automation.tool.McpTaskManager;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

/**
 * MediaProjection 截图/录屏会话（主进程单例）。
 *
 * <p>授权由 MainActivity 的系统录屏弹窗拿到 resultCode/resultData 后启动
 * {@link MediaProjectionService}。</p>
 *
 * <p>兼容性要点（Android 14+ / targetSdk 36）：同一个 MediaProjection 只能调用一次
 * {@code createVirtualDisplay()}。因此本会话创建且仅创建一个 VirtualDisplay，默认输出到
 * ImageReader（用于截图）；开始录屏时通过 {@link VirtualDisplay#setSurface} 把输出切到
 * MediaRecorder 的编码 Surface，停止录屏后再切回 ImageReader。录屏期间不提供截图
 * （status 中 {@code capture_available=false}）。</p>
 *
 * <p>资源与代次：初始化按阶段赋值成员（MediaProjection → HandlerThread/ImageReader →
 * Callback → VirtualDisplay），任何一步抛异常都会由 {@code releaseLocked()} 完整回滚；
 * 每次启动/释放都会递增 generation，迟到的 ImageReader 回调或 MediaProjection onStop
 * 回调必须匹配当前代次才会生效，避免旧会话关闭新会话。</p>
 */
final class MediaProjectionSession {

    private static final String TAG = "MediaProjectionSession";
    private static final String RECORD_DIR = "/sdcard/Download/DSH-Go/recordings";
    private static final String OUTPUT_CAPTURE = "capture";
    private static final String OUTPUT_RECORDING = "recording";
    private static final String OUTPUT_UNAVAILABLE = "capture_unavailable";
    private static final int VIDEO_FRAME_RATE = 30;
    private static final int DEFAULT_BITRATE = 6_000_000;
    private static final int MIN_BITRATE = 500_000;
    private static final int MAX_BITRATE = 20_000_000;

    private static final MediaProjectionSession INSTANCE = new MediaProjectionSession();

    private final Object lock = new Object();

    private Context appContext;
    private MediaProjection projection;
    private MediaProjection.Callback projectionCallback;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private HandlerThread imageThread;
    private Handler imageHandler;
    private Bitmap latestFrame;
    private long lastFrameAt;
    private long sessionStartedAt;
    private int width;
    private int height;
    private int density;
    private volatile boolean active;
    private volatile long generation;
    private volatile String outputMode = OUTPUT_CAPTURE;
    private String lastError = "";

    private MediaRecorder mediaRecorder;
    private File recordFile;
    private File recordTempFile;
    private int recordWidth;
    private int recordHeight;
    private long recordStartedAt;
    private volatile boolean recording;
    private long recordGeneration;
    private McpTaskManager.Task recordTask;

    private MediaProjectionSession() {
    }

    static MediaProjectionSession get() {
        return INSTANCE;
    }

    boolean isActive() {
        return active;
    }

    static void noteDenied() {
        synchronized (INSTANCE.lock) {
            INSTANCE.lastError = "用户取消了屏幕录制授权";
        }
    }

    // ================= 会话启动 / 释放 =================

    boolean startSession(Context context, int resultCode, Intent resultData,
                         int widthPx, int heightPx, int densityDpi) {
        synchronized (lock) {
            releaseLocked();
            appContext = context.getApplicationContext();
            // VirtualDisplay / ImageReader / MediaRecorder 统一使用偶数尺寸，避免录屏时尺寸不一致。
            int evenWidth = Math.max(2, widthPx - (widthPx % 2));
            int evenHeight = Math.max(2, heightPx - (heightPx % 2));
            width = evenWidth;
            height = evenHeight;
            density = Math.max(1, densityDpi);
            final long gen = ++generation;
            try {
                MediaProjectionManager manager = (MediaProjectionManager)
                        appContext.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
                if (manager == null) {
                    lastError = "设备不支持 MediaProjection";
                    return false;
                }
                MediaProjection mp = manager.getMediaProjection(resultCode, resultData);
                if (mp == null) {
                    lastError = "getMediaProjection 返回 null（授权可能已失效）";
                    return false;
                }
                // 分阶段赋值：之后任一步失败，releaseLocked 都能回收已创建的资源。
                projection = mp;
                HandlerThread thread = new HandlerThread("mp-capture");
                thread.start();
                imageThread = thread;
                imageHandler = new Handler(thread.getLooper());
                ImageReader reader = ImageReader.newInstance(width, height,
                        PixelFormat.RGBA_8888, 2);
                imageReader = reader;
                reader.setOnImageAvailableListener(r -> onImageAvailable(r, gen), imageHandler);
                MediaProjection.Callback callback = new MediaProjection.Callback() {
                    @Override public void onStop() {
                        handleStoppedBySystem(gen);
                    }
                };
                projectionCallback = callback;
                mp.registerCallback(callback, imageHandler);
                VirtualDisplay display = mp.createVirtualDisplay("WuminMcpSession",
                        width, height, density,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                        reader.getSurface(), null, imageHandler);
                if (display == null) {
                    lastError = "createVirtualDisplay 返回 null";
                    throw new IllegalStateException(lastError);
                }
                virtualDisplay = display;
                latestFrame = null;
                lastFrameAt = 0L;
                sessionStartedAt = System.currentTimeMillis();
                active = true;
                outputMode = OUTPUT_CAPTURE;
                recording = false;
                lastError = "";
                AppLog.i(TAG, "MediaProjection 会话已启动(单 VirtualDisplay) " + width + "x" + height
                        + " density=" + density + " gen=" + gen);
                return true;
            } catch (Throwable t) {
                lastError = "启动 MediaProjection 失败: " + t;
                AppLog.w(TAG, lastError, t);
                releaseLocked();
                return false;
            }
        }
    }

    /** 关闭会话并返回结果；service 会由调用方停止。 */
    JSONObject stopSession(Context context) {
        JSONObject out = new JSONObject();
        try {
            String recordResult = null;
            synchronized (lock) {
                if (recording) {
                    JSONObject stopped = stopRecordingLocked(false);
                    if (stopped.has("path")) recordResult = stopped.optString("path", "");
                }
                releaseLocked();
                out.put("ok", true);
                out.put("stopped", true);
                out.put("was_active", true);
                if (recordResult != null && !recordResult.isEmpty()) {
                    out.put("record_path", recordResult);
                }
            }
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", "停止 MediaProjection 失败: " + t);
            } catch (Throwable ignored) {
            }
        }
        if (context != null) {
            try {
                context.stopService(new Intent(context, MediaProjectionService.class));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /** Service onDestroy 调用：只释放资源，不再次 stopService。 */
    void release() {
        synchronized (lock) {
            releaseLocked();
        }
    }

    private void releaseLocked() {
        // 代次递增：任何旧会话的迟到回调都会因 gen 不匹配而被忽略。
        generation++;
        if (recording || mediaRecorder != null) {
            try {
                stopRecordingLocked(false);
            } catch (Throwable ignored) {
            }
        }
        active = false;
        outputMode = OUTPUT_CAPTURE;
        if (virtualDisplay != null) {
            try {
                virtualDisplay.release();
            } catch (Throwable ignored) {
            }
            virtualDisplay = null;
        }
        if (mediaRecorder != null) {
            try {
                mediaRecorder.reset();
            } catch (Throwable ignored) {
            }
            try {
                mediaRecorder.release();
            } catch (Throwable ignored) {
            }
            mediaRecorder = null;
        }
        if (imageReader != null) {
            try {
                imageReader.close();
            } catch (Throwable ignored) {
            }
            imageReader = null;
        }
        recycleLatestFrameLocked();
        lastFrameAt = 0L;
        if (imageThread != null) {
            try {
                imageThread.quitSafely();
            } catch (Throwable ignored) {
            }
            imageThread = null;
            imageHandler = null;
        }
        if (projection != null) {
            if (projectionCallback != null) {
                try {
                    projection.unregisterCallback(projectionCallback);
                } catch (Throwable ignored) {
                }
            }
            try {
                projection.stop();
            } catch (Throwable ignored) {
            }
            projection = null;
            projectionCallback = null;
        }
        lock.notifyAll();
    }

    private void handleStoppedBySystem(long gen) {
        synchronized (lock) {
            if (gen != generation) return;
            if (!active && projection == null) return;
            lastError = "系统已停止屏幕捕获（投屏会话结束）";
            releaseLocked();
        }
        MediaProjectionService.onSessionEnded();
    }

    // ================= 截图（ImageReader 输出） =================

    private void onImageAvailable(ImageReader reader, long gen) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) return;
            if (gen != generation || !active || !OUTPUT_CAPTURE.equals(outputMode)) return;
            Bitmap frame = imageToBitmap(image);
            if (frame == null) return;
            synchronized (lock) {
                if (gen != generation || !active || !OUTPUT_CAPTURE.equals(outputMode)) {
                    frame.recycle();
                    return;
                }
                if (latestFrame != null) latestFrame.recycle();
                latestFrame = frame;
                lastFrameAt = System.currentTimeMillis();
                lock.notifyAll();
            }
        } catch (Throwable t) {
            synchronized (lock) {
                if (gen == generation) lastError = "读取投屏帧失败: " + t;
            }
        } finally {
            if (image != null) {
                try {
                    image.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static Bitmap imageToBitmap(Image image) {
        Image.Plane plane = image.getPlanes()[0];
        ByteBuffer buffer = plane.getBuffer();
        int pixelStride = plane.getPixelStride();
        int rowStride = plane.getRowStride();
        int w = image.getWidth();
        int h = image.getHeight();
        int rowPadding = rowStride - pixelStride * w;
        int paddedWidth = w + Math.max(0, rowPadding / Math.max(1, pixelStride));
        Bitmap raw = Bitmap.createBitmap(paddedWidth, h, Bitmap.Config.ARGB_8888);
        buffer.rewind();
        raw.copyPixelsFromBuffer(buffer);
        Bitmap result;
        if (paddedWidth != w) {
            result = Bitmap.createBitmap(raw, 0, 0, w, h);
            raw.recycle();
        } else {
            result = raw;
        }
        return result;
    }

    /** 取最新一帧（等待首帧/下一帧），返回编码后的 PNG/JPEG 字节；失败返回 null。 */
    byte[] capture(boolean jpeg, int quality, int timeoutMs) {
        synchronized (lock) {
            if (!active) return null;
            if (OUTPUT_UNAVAILABLE.equals(outputMode) && !recording) {
                // 恢复失败的自动重试路径：重新把 VirtualDisplay 输出切回 ImageReader。
                restoreCaptureSurfaceLocked();
            }
            if (OUTPUT_RECORDING.equals(outputMode)) {
                lastError = "录屏中输出已切到 MediaRecorder，暂停截图；请先 record_stop";
                return null;
            }
            if (!OUTPUT_CAPTURE.equals(outputMode)) {
                if (lastError.isEmpty()) lastError = "截图输出当前不可用，请调用 media_projection action=restore_capture";
                return null;
            }
            long deadline = SystemClock.uptimeMillis() + Math.max(300, timeoutMs);
            while (active && latestFrame == null && OUTPUT_CAPTURE.equals(outputMode)) {
                long remain = deadline - SystemClock.uptimeMillis();
                if (remain <= 0) break;
                try {
                    lock.wait(Math.min(remain, 80));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (!active || latestFrame == null || !OUTPUT_CAPTURE.equals(outputMode)) {
                if (lastError.isEmpty()) lastError = "尚未收到投屏画面帧";
                return null;
            }
            try {
                Bitmap frame = latestFrame;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int q = Math.max(1, Math.min(100, quality));
                frame.compress(jpeg ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG,
                        jpeg ? q : 100, out);
                return out.toByteArray();
            } catch (Throwable t) {
                lastError = "编码投屏截图失败: " + t;
                return null;
            }
        }
    }

    /** 显式恢复截图通道：把 VirtualDisplay 输出重新切回 ImageReader。 */
    JSONObject restoreCapture() {
        JSONObject out = new JSONObject();
        synchronized (lock) {
            try {
                if (!active || virtualDisplay == null || imageReader == null) {
                    out.put("ok", false);
                    out.put("error", "MediaProjection 会话未启动");
                    return out;
                }
                if (recording) {
                    out.put("ok", false);
                    out.put("error", "正在录屏，不能恢复截图；请先 record_stop");
                    return out;
                }
                boolean restored = restoreCaptureSurfaceLocked();
                out.put("ok", restored);
                out.put("output_mode", outputMode);
                out.put("capture_available", restored);
                if (!restored) out.put("error", lastError);
                return out;
            } catch (Throwable t) {
                try {
                    out.put("ok", false);
                    out.put("error", "恢复截图输出失败: " + t);
                } catch (Throwable ignored) {
                }
                return out;
            }
        }
    }

    // ================= 录屏（同一 VirtualDisplay 切换 Surface） =================

    JSONObject startRecording(String optionsJson) {
        JSONObject out = new JSONObject();
        try {
            JSONObject options = new JSONObject(optionsJson == null || optionsJson.trim().isEmpty()
                    ? "{}" : optionsJson);
            String rawName = options.optString("name", "").trim();
            int bitrate = options.optInt("bitrate", DEFAULT_BITRATE);
            bitrate = Math.max(MIN_BITRATE, Math.min(MAX_BITRATE, bitrate));
            synchronized (lock) {
                if (!active || projection == null || virtualDisplay == null || imageReader == null) {
                    out.put("ok", false);
                    out.put("error", "MediaProjection 未启动：请先调用 media_projection action=request 并允许授权");
                    return out;
                }
                if (recording) {
                    out.put("ok", false);
                    out.put("error", "已在录屏: " + (recordFile == null ? "" : recordFile.getAbsolutePath()));
                    out.put("path", recordFile == null ? "" : recordFile.getAbsolutePath());
                    return out;
                }
                File dir = new File(RECORD_DIR);
                if (!dir.isDirectory() && !dir.mkdirs()) {
                    out.put("ok", false);
                    out.put("error", "无法创建录屏目录: " + RECORD_DIR);
                    return out;
                }
                String name = sanitize(rawName);
                if (name.isEmpty()) {
                    name = "record_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                            .format(new Date());
                }
                if (!name.toLowerCase(Locale.ROOT).endsWith(".mp4")) name += ".mp4";
                File file = uniqueRecordingFile(dir, name);
                File tempFile = new File(dir,
                        "." + file.getName() + "." + System.nanoTime() + ".recording.tmp");
                MediaRecorder recorder = null;
                boolean recorderStarted = false;
                boolean surfaceSwitched = false;
                try {
                    recorder = new MediaRecorder();
                    recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
                    recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
                    recorder.setOutputFile(tempFile.getAbsolutePath());
                    recorder.setVideoEncodingBitRate(bitrate);
                    recorder.setVideoFrameRate(VIDEO_FRAME_RATE);
                    recorder.setVideoSize(width, height);
                    recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
                    recorder.prepare();
                    recorder.start();
                    recorderStarted = true;
                    // 单个 VirtualDisplay：把输出切到 MediaRecorder 编码 Surface。
                    // 不再调用第二次 createVirtualDisplay（Android 14+ 禁止复用授权）。
                    virtualDisplay.setSurface(recorder.getSurface());
                    surfaceSwitched = true;
                    final long recordGen = ++recordGeneration;
                    mediaRecorder = recorder;
                    recordFile = file;
                    recordTempFile = tempFile;
                    recordWidth = width;
                    recordHeight = height;
                    recordStartedAt = System.currentTimeMillis();
                    recording = true;
                    outputMode = OUTPUT_RECORDING;
                    recycleLatestFrameLocked();
                    lastFrameAt = 0L;
                    lastError = "";
                    final long taskGen = recordGen;
                    recordTask = McpTaskManager.start("screen_record",
                            file.getAbsolutePath(), 0L,
                            (cause, reason) -> cancelRecordingFor(taskGen, reason),
                            file.getAbsolutePath(), null);
                    out.put("ok", true);
                    out.put("recording", true);
                    out.put("path", file.getAbsolutePath());
                    out.put("width", recordWidth);
                    out.put("height", recordHeight);
                    out.put("started_at", recordStartedAt);
                    out.put("output_mode", OUTPUT_RECORDING);
                    out.put("task_id", recordTask.id());
                    MediaProjectionService.refreshNotification();
                    return out;
                } catch (Throwable t) {
                    String baseError = "启动录屏失败: " + t;
                    String restoreError = "";
                    if ((surfaceSwitched || recorderStarted) && active) {
                        if (!restoreCaptureSurfaceLocked()) {
                            restoreError = "；" + lastError;
                        }
                    }
                    lastError = baseError + restoreError;
                    if (recorder != null) {
                        if (recorderStarted) {
                            try {
                                recorder.stop();
                            } catch (Throwable ignored) {
                            }
                        }
                        try {
                            recorder.reset();
                        } catch (Throwable ignored) {
                        }
                        try {
                            recorder.release();
                        } catch (Throwable ignored) {
                        }
                    }
                    deleteQuietly(tempFile);
                    // 绝不删除目标文件：目标文件要么不存在，要么是已有录像；
                    // 只清理本次新建的临时文件。
                    out.put("ok", false);
                    out.put("error", lastError);
                    return out;
                }
            }
        } catch (Throwable t) {
            try {
                out = new JSONObject();
                out.put("ok", false);
                out.put("error", "record_start 失败: " + t);
            } catch (Throwable ignored) {
            }
            return out;
        }
    }

    JSONObject stopRecording() {
        JSONObject out;
        synchronized (lock) {
            if (!recording) {
                out = new JSONObject();
                try {
                    out.put("ok", false);
                    out.put("error", "没有在录屏");
                } catch (Throwable ignored) {
                }
                return out;
            }
            out = stopRecordingLocked(true);
        }
        MediaProjectionService.refreshNotification();
        return out;
    }

    /** 任务取消钩子：只停止与当前录制 generation 匹配的会话；旧任务不影响新录屏。 */
    private boolean cancelRecordingFor(long gen, String reason) throws Exception {
        JSONObject result;
        synchronized (lock) {
            if (!recording || recordGeneration != gen) return true;
            result = stopRecordingLocked(true);
        }
        MediaProjectionService.refreshNotification();
        if (!result.optBoolean("ok", false)) {
            throw new IllegalStateException(result.optString("error", "停止录屏失败"));
        }
        return true;
    }

    private JSONObject stopRecordingLocked(boolean restoreCaptureSurface) {
        JSONObject out = new JSONObject();
        McpTaskManager.Task task = recordTask;
        recordTask = null;
        recordGeneration++;
        MediaRecorder recorder = mediaRecorder;
        File file = recordFile;
        File tempFile = recordTempFile;
        long started = recordStartedAt;
        int rw = recordWidth;
        int rh = recordHeight;
        mediaRecorder = null;
        recordFile = null;
        recordTempFile = null;
        recording = false;
        Throwable stopError = null;
        if (recorder != null) {
            try {
                recorder.stop();
            } catch (Throwable t) {
                stopError = t;
            }
        }
        if (recorder != null) {
            try {
                recorder.reset();
            } catch (Throwable ignored) {
            }
            try {
                recorder.release();
            } catch (Throwable ignored) {
            }
        }
        // 先把同一个 VirtualDisplay 的输出切回截图 ImageReader，成功后才提交
        // OUTPUT_CAPTURE 状态；失败则标记 capture_unavailable，可通过 restore_capture 恢复。
        if (restoreCaptureSurface && active) {
            restoreCaptureSurfaceLocked();
        } else if (!restoreCaptureSurface) {
            outputMode = OUTPUT_CAPTURE;
        }
        try {
            long bytes = tempFile == null ? 0 : tempFile.length();
            long duration = Math.max(0, System.currentTimeMillis() - started);
            out.put("bytes", bytes);
            out.put("duration_ms", duration);
            out.put("width", rw);
            out.put("height", rh);
            out.put("output_mode", outputMode);
            if (stopError != null || bytes <= 0) {
                deleteQuietly(tempFile);
                lastError = stopError != null
                        ? "停止录屏失败: " + stopError
                        : "录屏未产生有效数据（可能未收到画面帧）";
                out.put("ok", false);
                out.put("error", lastError);
                if (task != null) {
                    task.fail(lastError);
                    out.put("task_id", task.id());
                }
            } else {
                // 写入成功后再确定最终文件名；同名已有录像永不覆盖/删除。
                File target = file;
                if (target == null || target.exists()) {
                    File parent = target == null ? new File(RECORD_DIR) : target.getParentFile();
                    target = uniqueRecordingFile(parent, target == null ? "record.mp4" : target.getName());
                }
                if (target != null && tempFile.renameTo(target)) {
                    recordFile = target;
                    out.put("ok", true);
                    out.put("recording", false);
                    out.put("path", target.getAbsolutePath());
                    if (task != null) {
                        if (task.isCancelRequested()) {
                            String reason = task.cancelReason();
                            task.stopped(reason.isEmpty() ? "录屏已取消" : reason);
                        } else {
                            task.complete(target.getAbsolutePath()
                                    + " bytes=" + bytes + " duration_ms=" + duration);
                        }
                        out.put("task_id", task.id());
                    }
                } else {
                    lastError = "保存录屏文件失败，临时文件保留: "
                            + (tempFile == null ? "" : tempFile.getAbsolutePath());
                    out.put("ok", false);
                    out.put("error", lastError);
                    if (tempFile != null) out.put("temp_path", tempFile.getAbsolutePath());
                    if (task != null) {
                        task.fail(lastError);
                        out.put("task_id", task.id());
                    }
                }
            }
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", "停止录屏失败: " + t);
                if (task != null) {
                    task.fail(out.optString("error"));
                    out.put("task_id", task.id());
                }
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /**
     * 把同一 VirtualDisplay 输出切回截图 ImageReader（调用方需持有 lock 且 recording=false）。
     * 仅当 setSurface 成功后才提交 OUTPUT_CAPTURE；失败则置为 OUTPUT_UNAVAILABLE。
     */
    private boolean restoreCaptureSurfaceLocked() {
        if (!active || virtualDisplay == null || imageReader == null) {
            outputMode = OUTPUT_UNAVAILABLE;
            lastError = "截图输出恢复失败：会话或显示资源不可用";
            return false;
        }
        try {
            virtualDisplay.setSurface(imageReader.getSurface());
            recycleLatestFrameLocked();
            discardQueuedImagesLocked();
            lastFrameAt = 0L;
            outputMode = OUTPUT_CAPTURE;
            lastError = "";
            lock.notifyAll();
            return true;
        } catch (Throwable t) {
            outputMode = OUTPUT_UNAVAILABLE;
            lastError = "恢复截图输出失败: " + t
                    + "；可调用 media_projection action=restore_capture 重试";
            return false;
        }
    }

    /** 在目标目录中选一个不存在的最终文件名（base.mp4 / base_2.mp4 ...）。 */
    private static File uniqueRecordingFile(File dir, String name) {
        String base = name == null ? "" : name;
        if (base.toLowerCase(Locale.ROOT).endsWith(".mp4")) {
            base = base.substring(0, base.length() - 4);
        }
        if (base.isEmpty()) {
            base = "record_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                    .format(new Date());
        }
        File candidate = new File(dir, base + ".mp4");
        int n = 2;
        while (candidate.exists()) {
            candidate = new File(dir, base + "_" + n + ".mp4");
            n++;
        }
        return candidate;
    }

    private static void deleteQuietly(File file) {
        if (file == null) return;
        try {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        } catch (Throwable ignored) {
        }
    }

    private void recycleLatestFrameLocked() {
        if (latestFrame != null) {
            try {
                latestFrame.recycle();
            } catch (Throwable ignored) {
            }
            latestFrame = null;
        }
    }

    private void discardQueuedImagesLocked() {
        if (imageReader == null) return;
        for (int i = 0; i < 2; i++) {
            Image stale = null;
            try {
                stale = imageReader.acquireLatestImage();
            } catch (Throwable ignored) {
            }
            if (stale == null) break;
            try {
                stale.close();
            } catch (Throwable ignored) {
            }
        }
    }

    // ================= 状态 =================

    JSONObject status() {
        JSONObject out = new JSONObject();
        synchronized (lock) {
            try {
                out.put("ok", true);
                out.put("source", "mediaprojection");
                out.put("supported", true);
                out.put("active", active);
                out.put("recording", recording);
                out.put("output_mode", outputMode);
                out.put("capture_available", active && OUTPUT_CAPTURE.equals(outputMode)
                        && virtualDisplay != null && imageReader != null);
                out.put("stream_mode", "single-virtual-display");
                out.put("generation", generation);
                out.put("width", width);
                out.put("height", height);
                out.put("density", density);
                out.put("has_frame", latestFrame != null);
                if (lastFrameAt > 0) out.put("last_frame_at", lastFrameAt);
                if (sessionStartedAt > 0) out.put("session_started_at", sessionStartedAt);
                if (recordFile != null) {
                    out.put("record_path", recordFile.getAbsolutePath());
                    out.put("record_started_at", recordStartedAt);
                    out.put("record_width", recordWidth);
                    out.put("record_height", recordHeight);
                }
                if (recordTask != null && recordTask.isActive()) {
                    out.put("task_id", recordTask.id());
                }
                if (OUTPUT_UNAVAILABLE.equals(outputMode)) {
                    out.put("recovery_action", "restore_capture");
                }
                if (!lastError.isEmpty()) out.put("last_error", lastError);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static String sanitize(String raw) {
        String s = raw == null ? "" : raw.trim();
        s = s.replaceAll("[^a-zA-Z0-9_\\-\\u4e00-\\u9fa5]", "_");
        if (s.length() > 80) s = s.substring(0, 80);
        return s;
    }
}
