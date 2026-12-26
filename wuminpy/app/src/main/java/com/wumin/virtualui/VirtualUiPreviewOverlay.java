package com.wumin.virtualui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 场景 a 的悬浮预览：系统级 overlay（TYPE_APPLICATION_OVERLAY）里的 TextureView
 * 直接作为虚拟屏的输出 surface，所以编辑脚本时能一直看着界面、点击虚拟屏里的控件。
 *
 * <p>移植自 vdisplay-test 的 PreviewOverlay（拖动、右下角缩放、最小化、触摸按比例转发、
 * buffer 尺寸钉在虚拟屏分辨率上）；区别是它挂在 WindowManager 的 overlay 窗口上，
 * 不依附任何 Activity，所以可以覆盖在编辑器或其它页面之上。</p>
 */
final class VirtualUiPreviewOverlay {

    private static final int FLAG_NOT_FOCUSABLE = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
    private static final int TYPE_OVERLAY = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;

    private final Context context;
    private final VirtualUiSession session;
    private final WindowManager windowManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int screenW;
    private final int screenH;
    private final int density;
    private final int headerHeight;

    private LinearLayout panel;
    private FrameLayout stage;
    private VirtualFrameView frameView;
    private TextView hint;
    private TextView titleView;
    private LinearLayout header;
    private TextView minButton;
    private UiDebugChrome.BorderDrawable border;
    private WindowManager.LayoutParams params;

    private int panelW;
    private int panelH;
    private int defaultW;
    private boolean minimized;
    private boolean forwarding;
    private long forwardDownTime;

    VirtualUiPreviewOverlay(Context context, VirtualUiSession session) {
        this.context = context;
        this.session = session;
        this.windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        try {
            if (this.windowManager != null) {
                this.windowManager.getDefaultDisplay().getRealMetrics(dm);
            }
        } catch (Throwable ignored) {
        }
        this.screenW = dm.widthPixels;
        this.screenH = dm.heightPixels;
        this.density = Math.round(dm.density);
        this.headerHeight = UiDebugChrome.headerHeight(context);
    }

    boolean isShowing() {
        return panel != null;
    }

    boolean isMinimized() {
        return minimized;
    }

    private int dp(int v) {
        return Math.round(v * density);
    }

    private void background() {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(12));
        bg.setColor(Color.argb(255, 28, 29, 33));
        panel.setBackground(bg);
        try {
            panel.setClipToOutline(true);
        } catch (Throwable ignored) {
        }
    }

    void show() {
        if (panel != null) {
            return;
        }
        if (windowManager == null) {
            VirtualUiLog.error("WindowManager 不可用", null);
            return;
        }
        int w = Math.min(Math.round(screenW * 0.46f), dp(260));
        w = Math.max(w, dp(140));
        int h = Math.round(w * aspect()) + headerHeight;
        panelW = w;
        panelH = h;
        defaultW = w;

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipToPadding(false);
        panel = root;

        UiDebugChrome.Header chromeHeader = UiDebugChrome.buildHeader(context,
                "虚拟屏 · " + session.getScriptName(), headerHeight,
                v -> toggleMinimized(), v -> session.requestStop("overlay-close"));
        header = chromeHeader.view;
        titleView = chromeHeader.title;
        minButton = chromeHeader.minimize;
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, headerHeight);
        root.addView(header, headerLp);

        stage = new FrameLayout(context);
        root.addView(stage, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        frameView = new VirtualFrameView(context, session);
        stage.addView(frameView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        hint = new TextView(context);
        hint.setText("等待虚拟屏首帧…");
        hint.setTextColor(Color.argb(200, 255, 255, 255));
        hint.setGravity(Gravity.CENTER);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        stage.addView(hint, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 不显示可见的缩放手柄图标；右下角保留一小块不可见拖拽区用于缩放。
        View resize = new View(context);
        resize.setContentDescription("拖拽缩放");
        FrameLayout.LayoutParams resizeLp = new FrameLayout.LayoutParams(
                dp(UiDebugChrome.RESIZE_CORNER_DP), dp(UiDebugChrome.RESIZE_CORNER_DP),
                Gravity.END | Gravity.BOTTOM);
        stage.addView(resize, resizeLp);

        background();
        border = UiDebugChrome.attachBorder(panel, density);

        params = new WindowManager.LayoutParams(
                w, h, TYPE_OVERLAY,
                FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = Math.max(0, screenW - w - dp(8));
        params.y = dp(72);

        try {
            windowManager.addView(root, params);
        } catch (Throwable t) {
            VirtualUiLog.error("添加悬浮预览失败（缺 SYSTEM_ALERT_WINDOW？）", t);
            panel = null;
            return;
        }

        bindDrag();
        bindResize(resize);
        bindStage();
        updateStatus();
        if (session.getLatestFrame() != null && hint != null) {
            hint.setVisibility(View.GONE);
        }
        session.requestFrameRefresh();
        VirtualUiLog.record("悬浮预览已打开 " + w + "x" + h + " @(" + params.x + "," + params.y + ")");
    }

    void hide() {
        if (panel == null) {
            return;
        }
        if (border != null) {
            try {
                panel.getOverlay().remove(border);
            } catch (Throwable ignored) {
            }
            border = null;
        }
        try {
            windowManager.removeView(panel);
        } catch (Throwable ignored) {
        }
        panel = null;
        stage = null;
        header = null;
        frameView = null;
        hint = null;
        titleView = null;
        minButton = null;
        forwarding = false;
        minimized = false;
    }

    private void toggleMinimized() {
        if (panel == null) {
            return;
        }
        if (!minimized) {
            minimized = true;
            stage.setVisibility(View.GONE);
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            if (titleView != null) {
                titleView.setText("虚拟屏（点 — 展开）");
            }
        } else {
            minimized = false;
            stage.setVisibility(View.VISIBLE);
            params.width = panelW;
            params.height = panelH;
            if (titleView != null) {
                titleView.setText("虚拟屏 · " + session.getScriptName());
            }
        }
        try {
            windowManager.updateViewLayout(panel, params);
        } catch (Throwable ignored) {
        }
        updateStatus();
        if (!minimized) {
            // 最小化期间没有主线程帧刷新；展开时把暂存区最新帧补上来。
            session.requestFrameRefresh();
        }
    }

    private void updateStatus() {
    }

    private float aspect() {
        return session.getHeight() / (float) Math.max(1, session.getWidth());
    }

    /** 主线程：session.latestFrame 已更新（复用的同一个 Bitmap），只需重绘/隐藏首帧提示。 */
    void onFrameUpdated() {
        if (hint != null) {
            hint.setVisibility(View.GONE);
        }
        if (frameView != null) {
            frameView.invalidate();
        }
    }

    // ---------------- 拖动 / 缩放 ----------------

    private void bindDrag() {
        final int slop = ViewConfiguration.get(context).getScaledTouchSlop();
        final float[] down = new float[2];
        final int[] start = new int[2];
        final boolean[] moved = new boolean[1];
        header.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = ev.getRawX();
                    down[1] = ev.getRawY();
                    start[0] = params.x;
                    start[1] = params.y;
                    moved[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = ev.getRawX() - down[0];
                    float dy = ev.getRawY() - down[1];
                    if (!moved[0] && (Math.abs(dx) > slop || Math.abs(dy) > slop)) {
                        moved[0] = true;
                    }
                    if (moved[0]) {
                        int w = params.width > 0 ? params.width : panelW;
                        int h = params.height > 0 ? params.height : panelH;
                        params.x = clamp(Math.round(start[0] + dx), 0, Math.max(0, screenW - w));
                        params.y = clamp(Math.round(start[1] + dy), 0, Math.max(0, screenH - h));
                        try {
                            windowManager.updateViewLayout(panel, params);
                        } catch (Throwable ignored) {
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    return true;
                default:
                    return false;
            }
        });
    }

    private void bindResize(View handle) {
        final int slop = ViewConfiguration.get(context).getScaledTouchSlop();
        final float[] down = new float[2];
        final int[] startW = new int[1];
        final boolean[] moved = new boolean[1];
        handle.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = ev.getRawX();
                    down[1] = ev.getRawY();
                    startW[0] = panelW;
                    moved[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = ev.getRawX() - down[0];
                    float dy = ev.getRawY() - down[1];
                    if (!moved[0] && (Math.abs(dx) > slop || Math.abs(dy) > slop)) {
                        moved[0] = true;
                    }
                    if (moved[0]) {
                        float byX = startW[0] + dx;
                        float byY = startW[0] + dy / aspect();
                        resizePanel(Math.round(Math.abs(dx) >= Math.abs(dy) ? byX : byY));
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    return true;
                default:
                    return false;
            }
        });
    }

    private void resizePanel(int targetW) {
        if (panel == null) {
            return;
        }
        int minW = dp(110);
        int maxByHeight = Math.round((screenH * 0.85f - headerHeight) / aspect());
        int maxW = Math.max(minW, Math.min(screenW - dp(12), maxByHeight));
        int w = clamp(targetW, minW, maxW);
        int h = Math.round(w * aspect()) + headerHeight;
        panelW = w;
        panelH = h;
        params.width = w;
        params.height = h;
        params.x = clamp(params.x, 0, Math.max(0, screenW - w));
        params.y = clamp(params.y, 0, Math.max(0, screenH - h));
        try {
            windowManager.updateViewLayout(panel, params);
        } catch (Throwable ignored) {
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    // ---------------- 触摸转发 ----------------

    private void bindStage() {
        frameView.setOnTouchListener((v, ev) -> {
            forwardTouch(ev);
            return true;
        });
    }

    private void forwardTouch(MotionEvent ev) {
        View root = session.getContentRootView();
        if (root == null) {
            return;
        }
        if (ev.getPointerCount() > 1) {
            cancelForward();
            return;
        }
        float x = ev.getX() * session.getWidth() / Math.max(1, frameView.getWidth());
        float y = ev.getY() * session.getHeight() / Math.max(1, frameView.getHeight());
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                forwarding = true;
                forwardDownTime = ev.getDownTime();
                sendTouch(root, MotionEvent.ACTION_DOWN, x, y, ev);
                break;
            case MotionEvent.ACTION_MOVE:
                if (forwarding) {
                    sendTouch(root, MotionEvent.ACTION_MOVE, x, y, ev);
                }
                break;
            case MotionEvent.ACTION_UP:
                if (forwarding) {
                    sendTouch(root, MotionEvent.ACTION_UP, x, y, ev);
                    forwarding = false;
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                cancelForward();
                break;
            default:
                break;
        }
    }

    private void sendTouch(View root, int action, float x, float y, MotionEvent src) {
        MotionEvent e = MotionEvent.obtain(forwardDownTime, src.getEventTime(), action, x, y, 0);
        try {
            root.dispatchTouchEvent(e);
        } catch (Throwable t) {
            VirtualUiLog.warn("转发触摸失败: " + t);
        } finally {
            e.recycle();
        }
    }

    private void cancelForward() {
        if (!forwarding) {
            return;
        }
        forwarding = false;
        View root = session.getContentRootView();
        if (root == null) {
            return;
        }
        MotionEvent e = MotionEvent.obtain(forwardDownTime, SystemClock.uptimeMillis(),
                MotionEvent.ACTION_CANCEL, 0f, 0f, 0);
        try {
            root.dispatchTouchEvent(e);
        } catch (Throwable ignored) {
        } finally {
            e.recycle();
        }
    }

    /** 自绘帧视图：直接画 session 复用的 latestFrame，不创建 ImageView drawable，也不持有旧帧。 */
    static final class VirtualFrameView extends View {
        private final VirtualUiSession session;
        private final android.graphics.Rect dst = new android.graphics.Rect();

        VirtualFrameView(Context context, VirtualUiSession session) {
            super(context);
            this.session = session;
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            Bitmap b = session.getLatestFrame();
            if (b == null || b.isRecycled()) {
                return;
            }
            dst.set(0, 0, getWidth(), getHeight());
            canvas.drawBitmap(b, null, dst, null);
        }
    }
}
