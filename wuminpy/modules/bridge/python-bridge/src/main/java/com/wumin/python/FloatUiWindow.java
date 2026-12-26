package com.wumin.python;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import com.wumin.ui.UiEventSink;

import java.util.ArrayList;
import java.util.List;

/**
 * 只有悬浮窗、没有 Activity 页面时给 wumin.ui 用的“窗口门面”。
 *
 * <p>与调试用的 VirtualUiWindow 同一类形状：继承 ContextThemeWrapper 当 View 构造用的
 * Context，实现 UiHost 需要的 setScriptContentView / setUiEventSink / setBackHandler /
 * finish / savedState 等方法；区别是本类直接把根 View 用 WindowManager 以
 * TYPE_APPLICATION_OVERLAY 添加到系统，而不是挂在 Presentation 上。</p>
 *
 * <p>由 Python 侧 wumin.float.run() 创建：它不启动新的 Activity，不显示任何页面窗口，
 * 只创建本对象 + UiHost 来运行 App 的事件循环。</p>
 */
public final class FloatUiWindow extends ContextThemeWrapper {
    private static final String TAG = "FloatUiWindow";

    private final String taskId;
    private final WindowManager wm;
    private final WindowManager.LayoutParams lp;
    private Handler eventHandler;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private final List<String[]> pendingEvents = new ArrayList<>();
    private volatile Object eventSink;
    private volatile Object backHandler;
    private volatile boolean backEnabled;
    private volatile String savedUiState;
    private volatile boolean closed;
    private View contentView;
    private boolean overlayAdded;

    public FloatUiWindow(Context base, String taskId, int x, int y, int width, int height) {
        this(base, taskId, x, y, width, height, true);
    }

    public FloatUiWindow(Context base, String taskId, int x, int y, int width, int height,
                         boolean focusable) {
        super(base, android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        this.taskId = taskId;
        this.wm = (WindowManager) base.getSystemService(Context.WINDOW_SERVICE);
        this.lp = new WindowManager.LayoutParams(
                width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                (focusable ? 0 : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        this.lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED;
        this.lp.gravity = Gravity.TOP | Gravity.START;
        this.lp.x = x;
        this.lp.y = y;
        HandlerThread thread = new HandlerThread("FloatUiEvent-" + taskId);
        thread.start();
        this.eventHandler = new Handler(thread.getLooper());
    }

    public String getScriptTaskId() {
        return taskId;
    }

    /** wumin.util.resources._owner 的可选检查用。 */
    public String getTaskId() {
        return taskId;
    }

    public void setUiEventSink(Object sink) {
        if (!(sink instanceof UiEventSink)) {
            return;
        }
        List<String[]> replay;
        synchronized (lock) {
            eventSink = sink;
            replay = new ArrayList<>(pendingEvents);
            pendingEvents.clear();
        }
        for (String[] event : replay) {
            deliver(event[0], event[1]);
        }
    }

    public void clearUiEventSink() {
        synchronized (lock) {
            eventSink = null;
        }
    }

    private void emit(String name, String payload) {
        if (closed) return;
        synchronized (lock) {
            if (eventSink == null) {
                pendingEvents.add(new String[]{name, payload == null ? "" : payload});
                return;
            }
        }
        deliver(name, payload == null ? "" : payload);
    }

    private void deliver(String name, String payload) {
        Handler handler = eventHandler;
        if (handler == null) return;
        handler.post(() -> {
            UiEventSink sink;
            synchronized (lock) {
                sink = eventSink instanceof UiEventSink ? (UiEventSink) eventSink : null;
            }
            if (sink == null) return;
            try {
                sink.onEvent(name, payload);
            } catch (Throwable ignored) {
            }
        });
    }

    /** wumin.ui App._mount 在主线程调用：把根 View 直接加到系统悬浮窗。 */
    public void setScriptContentView(View view, ViewGroup.LayoutParams viewLp) {
        if (view == null) return;
        // 尺寸由 FloatUiWindow 构造时的 width/height 决定（默认 wrap_content），
        // 不采用 App 的 root LayoutParams（App 会把页面根设成 match_parent）。
        contentView = view;
        try {
            wm.addView(view, lp);
            overlayAdded = true;
        } catch (Throwable t) {
            throw new IllegalStateException("FloatUiWindow overlay add failed: " + t);
        }
        // 和 Activity 一样的启动生命周期（wumin.ui 的 @app.on_create 等 hooks 靠它触发）。
        emit("create", "");
        emit("start", "");
        emit("resume", "");
    }

    /**
     * 把用户自己的某个 View 变成拖动柄：按住它拖就移动整个悬浮窗。
     * 由 Python 侧 FloatApp.drag(widget) / drag_handle=widget 调用（主线程）。
     */
    public void setDragHandle(final View handle) {
        if (handle == null) return;
        handle.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    return true;
                }
                if (action == MotionEvent.ACTION_MOVE) {
                    int dx = (int) (event.getRawX() - downRawX);
                    int dy = (int) (event.getRawY() - downRawY);
                    int sw = getResources().getDisplayMetrics().widthPixels;
                    int sh = getResources().getDisplayMetrics().heightPixels;
                    int w = contentView != null ? contentView.getWidth() : 0;
                    int h = contentView != null ? contentView.getHeight() : 0;
                    lp.x = Math.max(0, Math.min(Math.max(0, sw - w), startX + dx));
                    lp.y = Math.max(0, Math.min(Math.max(0, sh - h), startY + dy));
                    if (contentView != null) {
                        try {
                            wm.updateViewLayout(contentView, lp);
                        } catch (Throwable ignored) {
                        }
                    }
                    return true;
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    return true;
                }
                return false;
            }
        });
    }

    public void setTitle(CharSequence title) {
        // overlay 没有标题栏；标题由用户自己的 UI 决定。
    }

    public void setBackHandler(boolean enabled, Object handler) {
        synchronized (lock) {
            backHandler = handler;
            backEnabled = enabled;
        }
    }

    public void finish() {
        removeOverlay();
        emit("destroy", "");
    }

    /** wumin.ui _teardown 清理完成后调用。 */
    public void notifyUiDestroyHandled() {
        removeOverlay();
        Handler h = eventHandler;
        if (h != null) {
            mainHandler.postDelayed(() -> {
                try {
                    h.getLooper().quitSafely();
                } catch (Throwable ignored) {
                }
            }, 100);
        }
    }

    private void removeOverlay() {
        View view = contentView;
        if (view == null || !overlayAdded) return;
        overlayAdded = false;
        try {
            wm.removeView(view);
        } catch (Throwable ignored) {
        }
    }

    public String takeUiSavedState() {
        String state = savedUiState;
        savedUiState = null;
        return state;
    }

    public void setUiSavedState(String value) {
        savedUiState = value;
    }

    public void close() {
        if (closed) return;
        closed = true;
        removeOverlay();
        synchronized (lock) {
            eventSink = null;
            pendingEvents.clear();
        }
        Handler h = eventHandler;
        eventHandler = null;
        if (h != null) {
            try {
                h.getLooper().quitSafely();
            } catch (Throwable ignored) {
            }
        }
    }
}
