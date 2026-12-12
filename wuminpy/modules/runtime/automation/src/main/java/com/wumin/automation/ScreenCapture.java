package com.wumin.automation;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Build;
import com.wumin.logger.AppLog;
import android.view.Display;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 截屏。
 *
 * 普通应用没有 shell 权限，`Runtime.exec("screencap")` 一定失败；
 * 这里改用无障碍服务的 takeScreenshot（API 30+），编成 PNG 字节返回。
 */
public final class ScreenCapture {

    private static final String TAG = "ScreenCapture";

    private ScreenCapture() {
    }

    /** 同步截屏，返回 JPEG 字节；失败返回 null。比 PNG 快很多（适合 OCR/检测）。 */
    public static byte[] captureJpeg(int timeoutMs, int quality) {
        return capture(timeoutMs, quality > 0 ? Bitmap.CompressFormat.JPEG : null, quality);
    }

    /** 同步截屏，返回 PNG 字节；失败（或系统 < 11）返回 null。 */
    public static byte[] capturePng(int timeoutMs) {
        return capture(timeoutMs, Bitmap.CompressFormat.PNG, 100);
    }

    private static byte[] capture(int timeoutMs, Bitmap.CompressFormat format, int quality) {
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
                                    copy.compress(format, quality, out);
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
}
