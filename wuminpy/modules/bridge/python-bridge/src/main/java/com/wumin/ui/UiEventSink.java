package com.wumin.ui;

/**
 * 统一 UI 宿主向 Python 侧投递事件的接口。
 *
 * <p>宿主在独立事件线程调用 {@link #onEvent(String, String)}，实现方（Python 代理）应快速返回，
 * 通常只把事件放入 Python 事件队列，由 UI 框架在脚本线程按顺序处理。</p>
 */
public interface UiEventSink {
    /** Only the framework's UI dispatchers opt into this fixed interface. */
    interface HostCallback extends UiEventSink, Runnable, android.view.Choreographer.FrameCallback {}

    /**
     * @param name    事件名，如 create/start/resume/pause/stop/destroy/back
     * @param payload 事件附带的字符串数据（可为空串）
     */
    void onEvent(String name, String payload);
}
