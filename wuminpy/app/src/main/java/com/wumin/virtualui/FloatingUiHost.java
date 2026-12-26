package com.wumin.virtualui;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.wumin.ui.PythonUIActivity;

import org.json.JSONObject;

import java.io.File;

/**
 * 悬浮 Activity 宿主（:ui_script 进程）：真正跑一个 {@link PythonUIActivity} 子类
 * FloatingPythonUiActivity（对话框主题），所以有真 Activity token —— 原生弹窗、输入法、权限、
 * startActivityForResult 都能用。本类只负责窗口特有行为：chrome（拖动/—/✕ + 不可见右下角缩放区）、窗口参数、
 * 状态/截图；启动、排队、draining、空闲收尾在 {@link UiDebugSessionManager}。
 */
final class FloatingUiHost implements UiDebugHost {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private final PythonUIActivity activity;
    private final String scriptId;
    private final String scriptPath;
    private final String scriptName;
    private final String requestId;
    private final boolean debug;
    private final long startedAt;

    private View contentRoot;
    private View header;
    private TextView titleView;

    private int screenW;
    private int screenH;
    private int headerHeight;
    private int defaultW;
    private int defaultH;
    private int offsetX;
    private int offsetY;
    private int winX;
    private int winY;
    private int winW;
    private int winH;
    private boolean finished;
    private boolean trimmed;
    private String lastError;
    private View resizeHandle;
    private boolean minimized;
    private int restoredWinH;

    FloatingUiHost(PythonUIActivity activity, UiDebugStartRequest req, String scriptId) {
        this.activity = activity;
        this.scriptId = scriptId;
        this.scriptPath = req.scriptPath;
        this.requestId = req.requestId;
        this.debug = req.debug;
        this.startedAt = System.currentTimeMillis();
        this.scriptName = new File(req.scriptPath).getName();
    }

    String getLastError() {
        return lastError;
    }

    private int dp(int v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }

    boolean attach() {
        try {
            Window window = activity.getWindow();
            ViewGroup decor = (ViewGroup) window.getDecorView();
            applyRoundedWindow(decor);
            refreshMetrics();
            android.util.DisplayMetrics dm = activity.getResources().getDisplayMetrics();
            headerHeight = dp(40);
            defaultW = Math.round(Math.min(screenW * 0.72f, 320 * dm.density));
            defaultH = Math.round(Math.min(screenH * 0.62f, 520 * dm.density));
            buildChrome(decor);

            contentRoot = activity.findViewById(android.R.id.content);
            if (contentRoot != null) {
                // 给标题栏让出位置：用 margin（PythonUIActivity 的 inset 监听会重写 padding）。
                ViewGroup.LayoutParams lp = contentRoot.getLayoutParams();
                if (lp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
                    mlp.topMargin += headerHeight;
                    contentRoot.setLayoutParams(mlp);
                } else {
                    contentRoot.setPadding(contentRoot.getPaddingLeft(),
                            contentRoot.getPaddingTop() + headerHeight,
                            contentRoot.getPaddingRight(), contentRoot.getPaddingBottom());
                }
            }
            decor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    onActivityDetached();
                }
            });

            winW = defaultW;
            winH = defaultH;
            winX = Math.max(0, (screenW - defaultW) / 2);
            winY = Math.max(0, Math.round(screenH * 0.10f));
            applyRect(winX, winY, winW, winH);
            // 系统在 Activity 刚创建时可能把 width/height 改回 wrap_content（PoC 实测），补两次。
            decor.postDelayed(() -> {
                if (!finished) {
                    applyRect(winX, winY, winW, winH);
                }
            }, 250);
            decor.postDelayed(() -> {
                if (!finished) {
                    applyRect(winX, winY, winW, winH);
                    refreshOffsets();
                }
            }, 700);
            VirtualUiLog.record("悬浮 Activity 宿主已挂载 scriptId=" + scriptId
                    + " pid=" + android.os.Process.myPid() + " window=" + defaultW + "x" + defaultH);
            return true;
        } catch (Throwable t) {
            lastError = "挂载悬浮 Activity 宿主失败: " + t;
            VirtualUiLog.error(lastError, t);
            try {
                activity.finish();
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    private void refreshOffsets() {
        try {
            WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
            int[] loc = new int[2];
            activity.getWindow().getDecorView().getLocationOnScreen(loc);
            offsetX = loc[0] - lp.x;
            offsetY = loc[1] - lp.y;
            if (!trimmed) {
                trimmed = true;
                VirtualUiLog.record("悬浮窗口屏幕偏移 x=" + offsetX + " y=" + offsetY);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 旋转/分屏后窗口指标会变（manifest 声明了 configChanges、Activity 不重建）。 */
    private void refreshMetrics() {
        try {
            // 对话框主题 Activity 的 resources.displayMetrics 是“可用窗口尺寸”（已扣系统栏），
            // 而 WindowManager 的 lp.y 是整屏坐标；用 realMetrics 才能把窗口拖到真正的屏幕底部。
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            activity.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            screenW = dm.widthPixels;
            screenH = dm.heightPixels;
        } catch (Throwable t) {
            try {
                android.util.DisplayMetrics dm = activity.getResources().getDisplayMetrics();
                screenW = dm.widthPixels;
                screenH = dm.heightPixels;
            } catch (Throwable ignored) {
            }
        }
    }

    private void applyRect(int x, int y, int w, int h) {
        try {
            Window win = activity.getWindow();
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = x;
            lp.y = y;
            lp.width = w;
            lp.height = h;
            win.setAttributes(lp);
            winX = x;
            winY = y;
            winW = w;
            winH = h;
        } catch (Throwable t) {
            VirtualUiLog.warn("设置悬浮窗口位置失败: " + t);
        }
    }

    private TextView makeButton(String label, View.OnClickListener click) {
        TextView b = new TextView(activity);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setClickable(true);
        b.setFocusable(true);
        b.setContentDescription(label);
        b.setOnClickListener(click);
        return b;
    }

    private void buildChrome(ViewGroup decor) {
        UiDebugChrome.Header h = UiDebugChrome.buildHeader(activity,
                "悬浮界面 · " + scriptName, headerHeight,
                v -> toggleMinimized(), v -> requestStop("chrome-close"));
        header = h.view;
        titleView = h.title;
        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, headerHeight, Gravity.TOP);
        decor.addView(header, barLp);
        bindDrag(header);

        // 不显示可见的缩放手柄图标；右下角保留一小块不可见拖拽区用于缩放。
        View handle = new View(activity);
        handle.setContentDescription("拖拽缩放");
        // 贴住窗口右下角、56dp 见方：之前 30dp 且离边 6dp，很难点到。
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                dp(UiDebugChrome.RESIZE_CORNER_DP), dp(UiDebugChrome.RESIZE_CORNER_DP),
                Gravity.END | Gravity.BOTTOM);
        decor.addView(handle, hlp);
        resizeHandle = handle;
        bindResize(handle);
        // 与虚拟屏预览同一套圆角描边（overlay 画在最上层，不被圆角裁剪）。
        UiDebugChrome.attachBorder(decor, dmDensity());
    }

    private float dmDensity() {
        return activity.getResources().getDisplayMetrics().density;
    }

    /** 窗口圆角：decor 背景设圆角后用 outline 裁剪子视图（标题栏/内容），避免白色方角。 */
    private void applyRoundedWindow(ViewGroup decor) {
        try {
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(12));
            android.util.TypedValue tv = new android.util.TypedValue();
            boolean resolved = activity.getTheme().resolveAttribute(
                    android.R.attr.colorBackground, tv, true);
            bg.setColor(resolved ? tv.data : Color.WHITE);
            // 用窗口自己的背景（同时替换 dialogue 主题可能带内边距的 windowBackground），
            // 否则边框会落在内容区的内边界、外面还有一圈白色留白。
            activity.getWindow().setBackgroundDrawable(bg);
            decor.setClipToOutline(true);
            // 悬浮窗外的触摸交还给下面窗口（最小化/拖动后点下面可以继续操作编辑器/列表）。
            WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
            activity.getWindow().setAttributes(lp);
        } catch (Throwable t) {
            VirtualUiLog.warn("设置悬浮窗口圆角失败: " + t);
        }
    }

    /** 真最小化：隐藏内容并缩到只剩标题栏；再点 — 恢复原来的大小和位置。 */
    private void toggleMinimized() {
        if (finished) {
            return;
        }
        refreshMetrics();
        refreshOffsets();
        if (!minimized) {
            minimized = true;
            restoredWinH = winH;
            if (contentRoot != null) {
                contentRoot.setVisibility(View.GONE);
            }
            if (resizeHandle != null) {
                resizeHandle.setVisibility(View.GONE);
            }
            if (titleView != null) {
                titleView.setText("悬浮界面（点 — 展开）· " + scriptName);
            }
            applyRect(winX, winY, winW, headerHeight);
        } else {
            minimized = false;
            if (contentRoot != null) {
                contentRoot.setVisibility(View.VISIBLE);
            }
            if (resizeHandle != null) {
                resizeHandle.setVisibility(View.VISIBLE);
            }
            if (titleView != null) {
                titleView.setText("悬浮界面 · " + scriptName);
            }
            int h = restoredWinH > headerHeight ? restoredWinH : Math.min(defaultH, Math.max(headerHeight + dp(260), headerHeight));
            int y = clamp(winY, 0, Math.max(0, screenH - h - Math.max(0, offsetY)));
            applyRect(winX, y, winW, h);
        }
    }

    private void resizeBy(boolean grow) {
        refreshMetrics();
        refreshOffsets();
        float factor = grow ? 1.15f : (1f / 1.15f);
        int minW = dp(220);
        int minH = dp(260);
        int maxW = Math.max(minW, screenW - dp(8));
        int maxH = Math.max(minH, screenH - dp(40));
        int w = clamp(Math.round(winW * factor), minW, maxW);
        int h = clamp(Math.round(winH * factor), minH, maxH);
        int x = clamp(winX, 0, Math.max(0, screenW - w - Math.max(0, offsetX)));
        int y = clamp(winY, 0, Math.max(0, screenH - h - Math.max(0, offsetY)));
        applyRect(x, y, w, h);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private void bindDrag(View bar) {
        bar.setOnTouchListener(new View.OnTouchListener() {
            float downRawX;
            float downRawY;
            int startX;
            int startY;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        refreshMetrics();
                        refreshOffsets();
                        downRawX = ev.getRawX();
                        downRawY = ev.getRawY();
                        startX = winX;
                        startY = winY;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int nx = startX + Math.round(ev.getRawX() - downRawX);
                        int ny = startY + Math.round(ev.getRawY() - downRawY);
                        nx = clamp(nx, 0, Math.max(0, screenW - winW - Math.max(0, offsetX)));
                        ny = clamp(ny, 0, Math.max(0, screenH - winH - Math.max(0, offsetY)));
                        applyRect(nx, ny, winW, winH);
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        VirtualUiLog.record("悬浮窗口拖动结束 -> " + winX + "," + winY);
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void bindResize(View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            float downRawX;
            float downRawY;
            int startW;
            int startH;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        refreshMetrics();
                        refreshOffsets();
                        downRawX = ev.getRawX();
                        downRawY = ev.getRawY();
                        startW = winW;
                        startH = winH;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int minW = dp(220);
                        int minH = dp(260);
                        int maxW = Math.max(minW, screenW - Math.max(0, offsetX) - winX);
                        int maxH = Math.max(minH, screenH - Math.max(0, offsetY) - winY);
                        int w = clamp(startW + Math.round(ev.getRawX() - downRawX), minW, maxW);
                        int h = clamp(startH + Math.round(ev.getRawY() - downRawY), minH, maxH);
                        applyRect(winX, winY, w, h);
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        VirtualUiLog.record("悬浮窗口缩放结束 -> " + winW + "x" + winH);
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void onActivityDetached() {
        if (finished) {
            return;
        }
        finished = true;
        VirtualUiLog.record("悬浮 Activity 已结束 scriptId=" + scriptId);
        String scriptError = null;
        try {
            scriptError = activity.getLastScriptError();
        } catch (Throwable ignored) {
        }
        UiDebugTerminalState.write(activity.getApplicationContext(), scriptId, scriptPath, requestId,
                startedAt, scriptError);
        // 统一状态机负责 draining（等 Python 真正返回，最多 4s）与空闲收尾。
        UiDebugSessionManager.get().hostExited(this);
    }

    // ---------------- UiDebugHost ----------------

    @Override
    public String mode() {
        return "float";
    }

    @Override
    public String requestId() {
        return requestId;
    }

    @Override
    public View getContentRootView() {
        return contentRoot;
    }

    @Override
    public void requestStop(String reason) {
        if (finished || activity.isFinishing()) {
            return;
        }
        VirtualUiLog.record("停止悬浮界面: " + reason);
        try {
            activity.finish();
        } catch (Throwable t) {
            VirtualUiLog.warn("finish 悬浮 Activity 失败: " + t);
        }
    }

    @Override
    public JSONObject statusJson() throws Exception {
        JSONObject o = new JSONObject();
        boolean finishing = activity.isFinishing();
        o.put("mode", "float");
        o.put("running", !finishing && !activity.isDestroyed());
        o.put("stopping", finishing);
        o.put("pid", android.os.Process.myPid());
        o.put("scriptId", scriptId);
        o.put("scriptPath", scriptPath);
        o.put("scriptName", scriptName);
        o.put("requestId", requestId);
        o.put("debug", debug);
        o.put("backend", "activity");
        o.put("displayId", 0);
        o.put("startedAt", startedAt);
        o.put("size", winW + "x" + winH);
        JSONObject win = new JSONObject();
        win.put("x", winX);
        win.put("y", winY);
        win.put("width", winW);
        win.put("height", winH);
        View decor = activity.getWindow().getDecorView();
        win.put("decorWidth", decor.getWidth());
        win.put("decorHeight", decor.getHeight());
        o.put("window", win);
        View root = contentRoot;
        if (root != null) {
            o.put("rootAttached", root.isAttachedToWindow());
            o.put("rootSize", root.getWidth() + "x" + root.getHeight());
        }
        o.put("previewShowing", false);
        String lastErr = null;
        try {
            lastErr = activity.getLastScriptError();
        } catch (Throwable ignored) {
        }
        if (lastErr == null) {
            lastErr = lastError;
        }
        o.put("lastError", lastErr == null ? JSONObject.NULL : lastErr);
        return o;
    }

    @Override
    public Bitmap captureBitmap() throws Exception {
        View decor = activity.getWindow().getDecorView();
        int w = decor.getWidth();
        int h = decor.getHeight();
        if (w <= 0 || h <= 0) {
            throw new IllegalStateException("悬浮窗口还没有完成布局，无法抓图");
        }
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        decor.draw(canvas);
        return bmp;
    }

    @Override
    public String captureSource() {
        return "view-draw";
    }

    @Override
    public boolean isQuiescent() {
        try {
            return activity.isScriptReturned();
        } catch (Throwable t) {
            return true;
        }
    }

    @Override
    public void dispatchBack() {
        try {
            activity.getOnBackPressedDispatcher().onBackPressed();
        } catch (Throwable t) {
            VirtualUiLog.warn("悬浮界面 back 失败: " + t);
        }
    }
}
