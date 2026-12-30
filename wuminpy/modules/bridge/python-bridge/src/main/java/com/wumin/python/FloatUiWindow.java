package com.wumin.python;

import android.content.Context;
import android.view.ContextThemeWrapper;

import com.wumin.ui.UiConfigurationObserver;
import com.wumin.ui.UiEventSink;

/** Themed context and lifecycle adapter for one script's UiHost. No native window ownership. */
public final class FloatUiWindow extends ContextThemeWrapper {
    private final String taskId;
    private volatile UiEventSink sink;
    private final UiConfigurationObserver observer =
            new UiConfigurationObserver(() -> emit("configuration"));
    private boolean finished;

    public FloatUiWindow(Context base, String taskId) {
        super(base, android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        this.taskId = taskId;
    }

    public String getScriptTaskId() { return taskId; }
    public String getTaskId() { return taskId; }

    public void setUiEventSink(Object value) {
        if (!(value instanceof UiEventSink)) throw new IllegalArgumentException("expected UiEventSink");
        sink = (UiEventSink) value;
        observer.attach(this);
    }

    public void clearUiEventSink() {
        sink = null;
        observer.detach();
    }

    private void emit(String name) {
        UiEventSink target = sink;
        if (target != null) target.onEvent(name, "");
    }

    public void start() {
        emit("create");
        emit("start");
        emit("resume");
    }

    public void finish() {
        if (finished) return;
        finished = true;
        emit("destroy");
    }

    // Overlays have neither an Activity back stack nor saved instance state.
    public void setTitle(CharSequence title) {}
    public void setBackHandler(boolean enabled, Object handler) {}
    public String takeUiSavedState() { return null; }
    public void setUiSavedState(String value) {}
    public void notifyUiDestroyHandled() {}
    public void close() { clearUiEventSink(); }
}
