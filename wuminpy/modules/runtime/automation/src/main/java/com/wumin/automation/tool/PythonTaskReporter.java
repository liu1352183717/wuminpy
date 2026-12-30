package com.wumin.automation.tool;

import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;

import org.json.JSONObject;

import com.wumin.python.runtime.PythonRuntimeManager;

/**
 * PythonRuntimeManager ↔ McpTaskManager 的桥：
 * 由 PythonRuntimeManager 的终态事件主动上报任务结果（FINISHED→completed，
 * FAILED/CRASHED→failed 并保留错误原因，CANCELLED→cancelled）；
 * Probe 只作为事件注册前后/快速结束任务的权威状态兜底读取。
 */
final class PythonTaskReporter {

    private static final Map<String, McpTaskManager.Task> TASKS = new ConcurrentHashMap<>();
    private static volatile boolean listenerInstalled;

    private PythonTaskReporter() {
    }

    static McpTaskManager.Outcome outcomeOf(String runtimeState, String error) {
        String state = runtimeState == null ? "" : runtimeState;
        String err = error == null ? "" : error;
        switch (state) {
            case "FINISHED":
                return McpTaskManager.Outcome.completed("FINISHED");
            case "FAILED":
                return McpTaskManager.Outcome.failed(err.isEmpty() ? "Python 运行失败" : err);
            case "CRASHED":
                return McpTaskManager.Outcome.failed(err.isEmpty() ? "Python 进程异常退出" : err);
            case "CANCELLED":
                return McpTaskManager.Outcome.cancelled(err.isEmpty() ? "Python 任务已取消" : err);
            default:
                return null;
        }
    }

    static McpTaskManager.Outcome probe(String scriptId) {
        if (scriptId == null || scriptId.isEmpty()) return null;
        try {
            JSONObject outcome = PythonRuntimeManager.getInstance().taskOutcome(scriptId);
            if (outcome == null || !outcome.optBoolean("found", false)) return null;
            if (!outcome.optBoolean("terminal", false)) return null;
            return outcomeOf(outcome.optString("state", ""), outcome.optString("error", ""));
        } catch (Throwable ignored) {
            return null;
        }
    }

    static void register(String scriptId, McpTaskManager.Task task) {
        if (scriptId == null || scriptId.isEmpty() || task == null) return;
        ensureListener();
        TASKS.put(scriptId, task);
        // 任务可能在注册前已经结束/失败：立即用权威状态兜底一次。
        McpTaskManager.Outcome outcome = probe(scriptId);
        if (outcome != null) {
            task.applyOutcome(outcome);
            TASKS.remove(scriptId, task);
        }
    }

    private static synchronized void ensureListener() {
        if (listenerInstalled) return;
        try {
            PythonRuntimeManager.getInstance().addTaskOutcomeListener(
                    (scriptId, state, error, finishedAtMs) -> {
                        McpTaskManager.Task task = TASKS.get(scriptId);
                        if (task == null) return;
                        McpTaskManager.Outcome outcome = outcomeOf(state, error);
                        if (outcome != null) {
                            task.applyOutcome(outcome);
                            TASKS.remove(scriptId, task);
                        }
                    });
            listenerInstalled = true;
        } catch (Throwable ignored) {
        }
    }
}
