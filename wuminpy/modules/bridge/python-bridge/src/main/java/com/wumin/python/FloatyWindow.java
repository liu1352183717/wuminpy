package com.wumin.python;

import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.WindowManager;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;

/** System overlays for both embedded and standalone Python windows. Mutations run on main. */
public final class FloatyWindow {
    private static final Map<View, FloatyWindow> WINDOWS =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private final WindowManager wm;
    private final View root;
    private final WindowManager.LayoutParams lp;
    private final int slop;
    private View dragHandle;
    private boolean snap;

    private FloatyWindow(Context context, View root, int width, int height, int x, int y,
                         boolean focusable, boolean snap) {
        this.root = root;
        this.snap = snap;
        wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) throw new IllegalStateException("WindowManager unavailable");
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        int flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (!focusable) flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        lp = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = x;
        lp.y = y;
    }

    public static boolean canDraw(Context context) {
        return Settings.canDrawOverlays(context);
    }

    public static void requestPermission(Context context) {
        context.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + context.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private static FloatyWindow require(View root) {
        FloatyWindow window = WINDOWS.get(root);
        if (window == null) throw new IllegalStateException("overlay is closed");
        return window;
    }

    public static void show(Context context, View view, View handle, int width, int height,
                            int x, int y, boolean focusable, boolean snap) {
        if (WINDOWS.containsKey(view)) throw new IllegalStateException("overlay is already mounted");
        FloatyWindow window = new FloatyWindow(context, view, width, height, x, y, focusable, snap);
        window.wm.addView(view, window.lp);
        WINDOWS.put(view, window);
        try {
            window.bindDrag(handle);
        } catch (RuntimeException | Error error) {
            remove(view);
            throw error;
        }
    }

    private boolean contains(View view) {
        for (View current = view; current != null;) {
            if (current == root) return true;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    public static void setDragHandle(View view, View handle) {
        require(view).bindDrag(handle);
    }

    private void bindDrag(View handle) {
        if (handle != null && !contains(handle)) {
            throw new IllegalArgumentException("drag handle must belong to the overlay");
        }
        if (dragHandle == handle) return;
        if (dragHandle != null) dragHandle.setOnTouchListener(null);
        dragHandle = handle;
        if (handle != null) handle.setOnTouchListener(new Drag());
    }

    private final class Drag implements View.OnTouchListener {
        private float downX, downY;
        private int startX, startY;
        private boolean dragging;

        @Override public boolean onTouch(View v, MotionEvent e) {
            if (dragHandle != v || !contains(v) || WINDOWS.get(root) != FloatyWindow.this) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = Math.round(e.getRawX() - downX);
                    int dy = Math.round(e.getRawY() - downY);
                    if (!dragging && Math.hypot(dx, dy) <= slop) return true;
                    dragging = true;
                    DisplayMetrics metrics = root.getResources().getDisplayMetrics();
                    lp.x = clamp(startX + dx, metrics.widthPixels - root.getWidth());
                    lp.y = clamp(startY + dy, metrics.heightPixels - root.getHeight());
                    wm.updateViewLayout(root, lp);
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!dragging) {
                        if (v.isClickable()) v.performClick();
                    } else if (snap) {
                        DisplayMetrics display = root.getResources().getDisplayMetrics();
                        int max = Math.max(0, display.widthPixels - root.getWidth());
                        int inset = Math.min(max / 2, Math.round(24 * display.density));
                        lp.x = lp.x < max / 2 ? inset : max - inset;
                        wm.updateViewLayout(root, lp);
                    }
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    return true;
                default:
                    return false;
            }
        }
    }

    private static int clamp(int value, int max) {
        return Math.max(0, Math.min(max, value));
    }

    public static void move(View view, int x, int y) {
        FloatyWindow w = require(view);
        w.lp.x = x;
        w.lp.y = y;
        w.wm.updateViewLayout(view, w.lp);
    }

    public static void resize(View view, int width, int height) {
        FloatyWindow w = require(view);
        w.lp.width = width;
        w.lp.height = height;
        w.wm.updateViewLayout(view, w.lp);
    }

    public static int[] bounds(View view) {
        WindowManager.LayoutParams p = require(view).lp;
        return new int[]{p.x, p.y, p.width, p.height};
    }

    public static void configure(View view, boolean focusable, boolean touchable,
                                 boolean snap, float alpha) {
        FloatyWindow w = require(view);
        w.snap = snap;
        w.lp.flags &= ~(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        if (!focusable) w.lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        if (!touchable) w.lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        w.lp.alpha = alpha;
        w.wm.updateViewLayout(view, w.lp);
    }

    public static void remove(View view) {
        FloatyWindow window = WINDOWS.remove(view);
        if (window == null) return;
        window.bindDrag(null);
        try {
            window.wm.removeViewImmediate(view);
        } catch (IllegalArgumentException alreadyRemoved) {
            if (view.isAttachedToWindow()) throw alreadyRemoved;
        }
    }

    public static int count() {
        return WINDOWS.size();
    }
}
