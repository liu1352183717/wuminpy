package com.wumin.virtualui;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.Surface;

/**
 * 应用内虚拟屏后端：DisplayManager.createVirtualDisplay，只用 OWN_CONTENT_ONLY。
 *
 * <p>不需要 Shell / Shizuku / Root / 无障碍 / MediaProjection / 任何签名权限；
 * 不能加 PUBLIC / AUTO_MIRROR（会 SecurityException）。详见 vdisplay-test 的验证结论。</p>
 */
final class DisplayManagerBackend implements VirtualUiBackend {

    @Override
    public String id() {
        return "in-app";
    }

    @Override
    public boolean isAvailable(Context context) {
        return context != null && context.getSystemService(Context.DISPLAY_SERVICE) instanceof DisplayManager;
    }

    @Override
    public VirtualUiDisplay create(Context context, String name, int width, int height, int dpi,
                                   Surface surface) throws Exception {
        DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
        if (dm == null) {
            throw new IllegalStateException("DisplayManager 不可用");
        }
        // 只用 OWN_CONTENT_ONLY：无需任何额外权限。
        VirtualDisplay vd = dm.createVirtualDisplay(
                name, width, height, dpi, surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                null, new Handler(Looper.getMainLooper()));
        if (vd == null) {
            throw new IllegalStateException("createVirtualDisplay 返回 null");
        }
        final VirtualDisplay created = vd;
        return new VirtualUiDisplay() {
            @Override
            public Display getDisplay() {
                return created.getDisplay();
            }

            @Override
            public int getDisplayId() {
                Display display = created.getDisplay();
                return display == null ? -1 : display.getDisplayId();
            }

            @Override
            public void setSurface(Surface s) {
                created.setSurface(s);
            }

            @Override
            public void release() {
                try {
                    created.release();
                } catch (Throwable t) {
                    VirtualUiLog.record("release 虚拟屏失败: " + t);
                }
            }
        };
    }
}
