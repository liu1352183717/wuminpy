package com.wumin.virtualui;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

import com.wumin.ui.UiConfigurationObserver;
import com.wumin.ui.UiEventSink;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 虚拟屏上的“Activity 门面”。
 *
 * <p>wumin.ui 的 UiHost 把 host.activity 同时当 Context 和窗口宿主用
 * （getResources/getTheme/View 构造、setScriptContentView/setUiEventSink/
 * setBackHandler/finish/takeUiSavedState/setTitle/notifyUiDestroyHandled…）。
 * 本类继承 ContextThemeWrapper，补齐窗口宿主方法后直接交给 UiHost，
 * 因此 wumin.ui 的 Python 侧不需要为虚拟屏改一套宿主 API。</p>
 *
 * <p>它注册在静态表里，{@code wumin.util.context.get_current_activity} 在
 * PythonUIActivity 查不到时按 scriptId 回退到这里。</p>
 */
final class VirtualUiWindow extends ContextThemeWrapper {

    private static final Map<String, VirtualUiWindow> REGISTRY = new ConcurrentHashMap<>();

    /** 按 scriptId 取当前虚拟屏窗口（wumin.util.context 回退用）。 */
    public static VirtualUiWindow getForScript(String scriptId) {
        if (scriptId == null) {
            return null;
        }
        return REGISTRY.get(scriptId);
    }

    /** 取最近的虚拟屏窗口（没有 scriptId 时兜底）。 */
    public static VirtualUiWindow getCurrent() {
        for (VirtualUiWindow w : REGISTRY.values()) {
            return w;
        }
        return null;
    }

    private final String scriptId;
    private final VirtualUiPresentation presentation;
    private final VirtualUiSession session;
    private final Handler eventHandler;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private final List<String[]> pendingEvents = new ArrayList<>();
    private volatile Object eventSink;
    private final UiConfigurationObserver configurationObserver =
            new UiConfigurationObserver(() -> deliver("configuration", ""));
    private volatile Object backHandler;
    private volatile boolean backEnabled;
    private volatile String savedUiState;
    private volatile boolean closed;

    VirtualUiWindow(String scriptId, Context base, int themeResId,
                    VirtualUiPresentation presentation, VirtualUiSession session) {
        super(base, themeResId);
        this.scriptId = scriptId;
        this.presentation = presentation;
        this.session = session;
        HandlerThread thread = new HandlerThread("VirtualUiEvent-" + scriptId);
        thread.start();
        this.eventHandler = new Handler(thread.getLooper());
        REGISTRY.put(scriptId, this);
    }

    public String getScriptId() {
        return scriptId;
    }

    /** wumin.android_context.finish()/getScriptTaskId() 的虚拟屏对应物（资源托管用）。 */
    public String getScriptTaskId() {
        return scriptId;
    }

    /** 供 wumin.ui dialogs.py 的 host.activity.getWindow() 使用。 */
    public Window getWindow() {
        return presentation.getWindow();
    }

    public void setUiEventSink(Object sink) {
        if (!(sink instanceof UiEventSink)) {
            VirtualUiLog.warn("setUiEventSink: sink 不是 UiEventSink: " + sink);
            return;
        }
        List<String[]> replay;
        synchronized (lock) {
            if (closed) return;
            eventSink = sink;
            configurationObserver.attach(this);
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
            configurationObserver.detach();
        }
    }

    /** 由会话在主线程调用（Activity 生命周期事件的虚拟屏对应物）。 */
    void emit(String name, String payload) {
        if (closed) {
            return;
        }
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
        if (handler == null) {
            return;
        }
        handler.post(() -> {
            UiEventSink sink;
            synchronized (lock) {
                sink = eventSink instanceof UiEventSink ? (UiEventSink) eventSink : null;
            }
            if (sink == null) {
                return;
            }
            try {
                sink.onEvent(name, payload);
            } catch (Throwable t) {
                VirtualUiLog.error("事件投递失败 " + name, t);
            }
        });
    }

    /** wumin.ui app.py 把根 View 挂到窗口（主线程调用）。 */
    public void setScriptContentView(View view, ViewGroup.LayoutParams lp) {
        presentation.addScriptView(view, lp);
    }

    public void setTitle(final CharSequence title) {
        try {
            mainHandler.post(() -> {
                try {
                    presentation.setTitle(title);
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    public void setBackHandler(boolean enabled, Object handler) {
        synchronized (lock) {
            backHandler = handler;
            backEnabled = enabled;
        }
    }

    public void setBackHandlerEnabled(boolean enabled) {
        backEnabled = enabled;
    }

    /** 调试协议 back 命令 / 系统返回的虚拟屏对应物。主线程调用。 */
    void dispatchBack() {
        Object handler;
        boolean enabled;
        synchronized (lock) {
            handler = backHandler;
            enabled = backEnabled;
        }
        if (enabled && handler instanceof Runnable) {
            try {
                ((Runnable) handler).run();
            } catch (Throwable t) {
                VirtualUiLog.error("back handler 失败", t);
            }
        } else {
            emit("back", "");
        }
    }

    /** wumin.ui App.stop() → host.finish_activity() → 本方法。 */
    public void finish() {
        session.requestStopFromUi();
    }

    /** wumin.ui _teardown 清理完成后调用。 */
    public void notifyUiDestroyHandled() {
        session.onUiDestroyHandled();
    }

    public String takeUiSavedState() {
        String state = savedUiState;
        savedUiState = null;
        return state;
    }

    public void setUiSavedState(String value) {
        savedUiState = value;
    }

    /** 会话收尾：注销注册表并停事件线程。 */
    void shutdown() {
        closed = true;
        REGISTRY.remove(scriptId, this);
        synchronized (lock) {
            eventSink = null;
            configurationObserver.detach();
            pendingEvents.clear();
        }
        try {
            eventHandler.getLooper().quitSafely();
        } catch (Throwable ignored) {
        }
    }
}
