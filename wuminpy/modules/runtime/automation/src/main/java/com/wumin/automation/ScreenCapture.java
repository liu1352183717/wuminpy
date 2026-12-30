package com.wumin.automation;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.content.Context;
import com.wumin.logger.AppLog;
import android.view.Display;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.Locale;

import com.wumin.core.AppContext;
import com.wumin.core.MediaProjectionBridge;
import com.wumin.core.ServiceRegistry;
import com.wumin.core.ShizukuApi;

/**
 * 截屏。
 *
 * 普通应用没有 shell 权限，`Runtime.exec("screencap")` 一定失败；
 * 优先使用无障碍服务的 takeScreenshot（API 30+）；不可用时回退到
 * Shizuku 的 shell 身份执行 `screencap -p`。
 */
public final class ScreenCapture {

    private static final String TAG = "ScreenCapture";

    private ScreenCapture() {
    }

    /** 同步截屏，返回 JPEG 字节；失败返回 null。比 PNG 快很多（适合 OCR/检测）。 */
    public static byte[] captureJpeg(int timeoutMs, int quality) {
        return capture(timeoutMs, quality > 0 ? Bitmap.CompressFormat.JPEG : null, quality, "auto");
    }

    /** 同步截屏（可指定通道），返回 JPEG 字节；失败返回 null。 */
    public static byte[] captureJpeg(int timeoutMs, int quality, String source) {
        return capture(timeoutMs, quality > 0 ? Bitmap.CompressFormat.JPEG : null, quality, source);
    }

    /** 同步截屏，返回 PNG 字节；失败（或系统 < 11）返回 null。 */
    public static byte[] capturePng(int timeoutMs) {
        return capture(timeoutMs, Bitmap.CompressFormat.PNG, 100, "auto");
    }

    /** 同步截屏（可指定通道），返回 PNG 字节；失败返回 null。 */
    public static byte[] capturePng(int timeoutMs, String source) {
        return capture(timeoutMs, Bitmap.CompressFormat.PNG, 100, source);
    }

    private static byte[] capture(int timeoutMs, Bitmap.CompressFormat format, int quality,
                                  String source) {
        String src = source == null || source.trim().isEmpty()
                ? "auto" : source.trim().toLowerCase(Locale.ROOT);
        if ("accessibility".equals(src)) {
            return captureAccessibility(timeoutMs, format, quality);
        }
        if ("mediaprojection".equals(src)) {
            return captureViaMediaProjection(timeoutMs, format, quality);
        }
        if ("shizuku".equals(src)) {
            return captureViaShizuku(timeoutMs, format, quality);
        }
        if (!"auto".equals(src)) return null;
        byte[] viaAccessibility = captureAccessibility(timeoutMs, format, quality);
        if (viaAccessibility != null) return viaAccessibility;
        byte[] viaProjection = captureViaMediaProjection(timeoutMs, format, quality);
        if (viaProjection != null) return viaProjection;
        return captureViaShizuku(timeoutMs, format, quality);
    }

    /**
     * 可选的 MediaProjection 整屏通道：需要用户先在系统弹窗授权并保持会话活动。
     * 未授权/会话未启动时返回 null，不影响 auto 继续回退 Shizuku。
     */
    private static byte[] captureViaMediaProjection(int timeoutMs,
                                                    Bitmap.CompressFormat format, int quality) {
        try {
            MediaProjectionBridge bridge = ServiceRegistry.INSTANCE.getOrNull(MediaProjectionBridge.class);
            if (bridge == null) return null;
            Context context = AppContext.get();
            if (!bridge.isActive(context)) return null;
            boolean jpeg = format == Bitmap.CompressFormat.JPEG;
            return bridge.capture(context, Math.max(1000, timeoutMs), jpeg,
                    quality > 0 ? quality : 100);
        } catch (Throwable t) {
            AppLog.w(TAG, "MediaProjection 截屏失败: " + t.getMessage());
            return null;
        }
    }

    private static byte[] captureAccessibility(int timeoutMs,
                                               Bitmap.CompressFormat format, int quality) {
        if (Build.VERSION.SDK_INT < 30) {
            AppLog.w(TAG, "takeScreenshot 需要 Android 11+");
            return null;
        }
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null) {
            AppLog.w(TAG, "无障碍服务未连接");
            return null;
        }

        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<byte[]> png = new AtomicReference<>();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            service.takeScreenshot(Display.DEFAULT_DISPLAY, executor,
                    new AccessibilityService.TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(AccessibilityService.ScreenshotResult result) {
                            HardwareBuffer buffer = result.getHardwareBuffer();
                            try {
                                Bitmap hw = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                                if (hw != null) {
                                    Bitmap copy = hw.copy(Bitmap.Config.ARGB_8888, false);
                                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                                    copy.compress(format == null
                                            ? Bitmap.CompressFormat.PNG : format, quality, out);
                                    copy.recycle();
                                    png.set(out.toByteArray());
                                }
                            } catch (Exception e) {
                                AppLog.e(TAG, "解码截图失败", e);
                            } finally {
                                buffer.close();
                                latch.countDown();
                            }
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            AppLog.e(TAG, "takeScreenshot 失败: " + errorCode);
                            latch.countDown();
                        }
                    });
            if (!latch.await(Math.max(1000, timeoutMs), TimeUnit.MILLISECONDS)) {
                AppLog.e(TAG, "截图超时");
            }
        } catch (Exception e) {
            AppLog.e(TAG, "截图异常", e);
        } finally {
            executor.shutdown();
        }
        return png.get();
    }

    private static byte[] captureViaShizuku(int timeoutMs,
                                            Bitmap.CompressFormat format, int quality) {
        try {
            if (!ShizukuApi.isReady()) return null;
            File dir = new File("/sdcard/Download/DSH-Go/shots");
            if (!dir.isDirectory() && !dir.mkdirs()) return null;
            File temp = new File(dir, "_shizuku_cap_" + System.currentTimeMillis() + ".png");
            String path = temp.getAbsolutePath();
            ShizukuApi.runCommand("screencap -p " + path,
                    Math.max(2, Math.min(30, timeoutMs / 1000 + 2)));
            byte[] raw = null;
            try (FileInputStream in = new FileInputStream(temp)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) > 0) out.write(chunk, 0, n);
                raw = out.toByteArray();
            } finally {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
            if (raw == null || raw.length == 0) return null;
            if (format == null || (format == Bitmap.CompressFormat.PNG && quality >= 100)) {
                return raw;
            }
            Bitmap bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.length);
            if (bitmap == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(format, Math.max(1, Math.min(100, quality)), out);
            bitmap.recycle();
            return out.toByteArray();
        } catch (Throwable t) {
            AppLog.w(TAG, "Shizuku 截屏回退失败: " + t.getMessage());
            return null;
        }
    }
}
