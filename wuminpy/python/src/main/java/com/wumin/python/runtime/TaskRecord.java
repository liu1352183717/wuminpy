package com.wumin.python.runtime;

import com.wumin.plugin.sdk.IPluginCallback;

/**
 * 一次脚本任务（排队中 / 启动中 / 运行中 / 停止中 / 已结束）的账目。
 */
public final class TaskRecord {
    public enum State { QUEUED, STARTING, RUNNING, STOPPING, FINISHED, FAILED, CANCELLED, CRASHED }

    public final String id;
    /** 任务类型：user / mcp / ai / trigger / batch / session（见 PythonExec.TYPE_*）。 */
    public final String type;
    public final String filePath;
    public final boolean debug;
    public final long createdAtMs;

    public State state = State.QUEUED;
    public int priority;
    public String slotName;
    public int slotIndex = -1;
    public long generation = -1L;
    public long startedAtMs;
    public boolean uiPrewarmed;
    public int debugPort;
    final ResourceReport resources = new ResourceReport();
    public long finishedAtMs;
    public long queueDeadlineMs;
    public String error;

    // 排队后真正启动时还需要用的回调（只在内存里，不序列化）
    public IPluginCallback hostCallback;
    public PythonRuntimeManager.BindCallback bindCallback;

    public TaskRecord(String id, String type, String filePath, boolean debug, int priority) {
        this.id = id;
        this.type = type;
        this.filePath = filePath;
        this.debug = debug;
        this.priority = priority;
        this.createdAtMs = System.currentTimeMillis();
    }

    public boolean isTerminal() {
        return state == State.FINISHED || state == State.FAILED
                || state == State.CANCELLED || state == State.CRASHED;
    }

    public boolean isActive() {
        return !isTerminal();
    }
}
