package com.wumin.python.runtime;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** 运行时诊断 JSON 构造（slots / tasks / UI 预热统计）。 */
final class RuntimeDiagnostics {
    private RuntimeDiagnostics() {
    }

    static JSONObject slotJson(ProcessSlot s, TaskRecord rec) {
        JSONObject o = new JSONObject();
        try {
            o.put("name", s.name);
            o.put("state", s.state.name());
            o.put("reserved", s.session);
            o.put("generation", s.generation);
            o.put("taskId", s.taskId != null ? s.taskId : JSONObject.NULL);
            o.put("filePath", s.filePath != null ? s.filePath : JSONObject.NULL);
            o.put("debug", s.debug);
            if (s.startedAtMs > 0) o.put("startedAtMs", s.startedAtMs);
            if (s.stoppedAtMs > 0) o.put("stoppedAtMs", s.stoppedAtMs);
            if (rec != null) {
                o.put("type", rec.type);
                o.put("taskState", rec.state.name());
            }
        } catch (Exception ignored) {
        }
        return o;
    }

    static JSONArray tasksJson(Collection<TaskRecord> tasks) {
        JSONArray arr = new JSONArray();
        List<TaskRecord> ordered = new ArrayList<>(tasks);
        ordered.sort((left, right) -> {
            if (left.isTerminal() != right.isTerminal()) return left.isTerminal() ? 1 : -1;
            return left.isTerminal() ? Long.compare(right.finishedAtMs, left.finishedAtMs)
                    : Long.compare(right.createdAtMs, left.createdAtMs);
        });
        for (TaskRecord r : ordered) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", r.id);
                o.put("type", r.type);
                o.put("state", r.state.name());
                o.put("filePath", r.filePath != null ? r.filePath : JSONObject.NULL);
                o.put("debug", r.debug);
                if (r.debugPort > 0 && r.isActive()) o.put("debugPort", r.debugPort);
                o.put("slot", r.slotName != null ? r.slotName : JSONObject.NULL);
                o.put("generation", r.generation);
                o.put("createdAtMs", r.createdAtMs);
                if ("ui_script".equals(r.type)) o.put("uiPrewarmed", r.uiPrewarmed);
                if (r.startedAtMs > 0) o.put("startedAtMs", r.startedAtMs);
                if (r.finishedAtMs > 0) o.put("finishedAtMs", r.finishedAtMs);
                if (r.error != null) o.put("error", r.error);
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        return arr;
    }

    static JSONObject uiWarmupStats(int requests, int hints, int ready, int hits, int misses,
                                    long lastWaitMs, long waitTotalMs, int waitCount) {
        JSONObject o = new JSONObject();
        try {
            o.put("requests", requests);
            o.put("hints", hints);
            o.put("ready", ready);
            o.put("hits", hits);
            o.put("misses", misses);
            o.put("lastWaitMs", lastWaitMs);
            o.put("avgWaitMs", waitCount > 0 ? waitTotalMs / waitCount : 0);
        } catch (Exception ignored) {
        }
        return o;
    }
}
