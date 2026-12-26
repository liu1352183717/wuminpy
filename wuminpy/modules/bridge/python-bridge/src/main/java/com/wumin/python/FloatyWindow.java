package com.wumin.python;

import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.HashMap;
import java.util.Map;

/**
 * 悬浮窗（overlay）支持：添加/移除/移动/拖拽/贴边。
 *
 * <p>视图树由 Python 侧构建（UiBatchBuilder 或逐节点），这里只负责
 * WindowManager 与触摸拖拽，避免触摸回调频繁过桥。</p>
 */
public final class FloatyWindow {

    private static final Map<View, WindowManager> WMS = new HashMap<>();

    private FloatyWindow() {}

    public static boolean canDraw(Context context) {
        return Settings.canDrawOverlays(context);
    }

    public static void requestPermission(Context context) {
        Intent intent = new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + context.getPackageName()));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    /**
     * 显示悬浮窗。
     *
     * @param dragHandle 非空时，拖动此 View 移动整个窗口（一般为标题栏）。
     */
    public static View show(Context context, View view, View dragHandle,
                            int width, int height, int x, int y,
                            boolean focusable, boolean snapEdge) {
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) throw new IllegalStateException("WindowManager unavailable");
        int flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (!focusable) flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = x;
        lp.y = y;
        wm.addView(view, lp);
        WMS.put(view, wm);
        if (dragHandle != null) attachDrag(context, view, dragHandle, wm, snapEdge);
        return view;
    }

    private static void attachDrag(final Context context, final View root,
                                   View handle, final WindowManager wm,
                                   final boolean snapEdge) {
        final float density = context.getResources().getDisplayMetrics().density;
        final int snapPx = (int) (24 * density);
        handle.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                WindowManager.LayoutParams lp =
                        (WindowManager.LayoutParams) root.getLayoutParams();
                if (lp == null) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = lp.x;
                        startY = lp.y;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int dx = (int) (e.getRawX() - downRawX);
                        int dy = (int) (e.getRawY() - downRawY);
                        int screenW = context.getResources().getDisplayMetrics().widthPixels;
                        int screenH = context.getResources().getDisplayMetrics().heightPixels;
                        int maxX = Math.max(0, screenW - root.getWidth());
                        int maxY = Math.max(0, screenH - root.getHeight());
                        lp.x = Math.max(0, Math.min(maxX, startX + dx));
                        lp.y = Math.max(0, Math.min(maxY, startY + dy));
                        try {
                            wm.updateViewLayout(root, lp);
                        } catch (Exception ignored) {
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        if (snapEdge) {
                            int screenW = context.getResources()
                                    .getDisplayMetrics().widthPixels;
                            int viewW = root.getWidth();
                            lp.x = lp.x + viewW / 2 < screenW / 2
                                    ? snapPx : screenW - viewW - snapPx;
                            try {
                                wm.updateViewLayout(root, lp);
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    }
                    default:
                        return false;
                }
            }
        });
    }

    public static void update(View view, int x, int y, int width, int height) {
        WindowManager wm = WMS.get(view);
        if (wm == null) return;
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) view.getLayoutParams();
        if (lp == null) return;
        lp.x = x;
        lp.y = y;
        if (width != 0) lp.width = width;
        if (height != 0) lp.height = height;
        wm.updateViewLayout(view, lp);
    }

    public static void remove(View view) {
        WindowManager wm = WMS.remove(view);
        if (wm == null) return;
        try {
            wm.removeView(view);
        } catch (Exception ignored) {
        }
    }

    public static int count() {
        return WMS.size();
    }

    public static void removeAll() {
        for (View v : new java.util.ArrayList<>(WMS.keySet())) {
            remove(v);
        }
    }

    public static int[] position(View view) {
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) view.getLayoutParams();
        if (lp == null) return new int[]{0, 0};
        return new int[]{lp.x, lp.y};
    }
}
