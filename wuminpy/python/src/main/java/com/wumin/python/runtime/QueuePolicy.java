package com.wumin.python.runtime;

import com.wumin.python.api.PythonExec;

import java.util.Map;

/** 排队策略：优先级、可排队类型、排队 TTL 与满队列淘汰选择。 */
final class QueuePolicy {
    static final int PRIORITY_SESSION = 100;
    static final int PRIORITY_USER = 60;
    static final int PRIORITY_BATCH = 20;
    static final int PRIORITY_OTHER = 50;

    private QueuePolicy() {
    }

    static int priorityFor(String type) {
        if (PythonExec.TYPE_SESSION.equals(type)) return PRIORITY_SESSION;
        if (PythonExec.TYPE_USER.equals(type)) return PRIORITY_USER;
        if (PythonExec.TYPE_BATCH.equals(type)) return PRIORITY_BATCH;
        return PRIORITY_OTHER;
    }

    static boolean isQueueable(String type) {
        return PythonExec.TYPE_USER.equals(type) || PythonExec.TYPE_BATCH.equals(type);
    }

    static long queueTtlFor(String type) {
        return PythonExec.TYPE_BATCH.equals(type)
                ? PythonRuntimeManager.BATCH_QUEUE_TTL_MS
                : PythonRuntimeManager.USER_QUEUE_TTL_MS;
    }

    /** 队列满时选出最老的、优先级更低的排队任务；没有则返回 null。 */
    static String pickEvictionVictim(Iterable<String> queue, Map<String, TaskRecord> tasks,
                                     int incomingPriority) {
        for (String id : queue) {
            TaskRecord rec = tasks.get(id);
            if (rec != null && rec.state == TaskRecord.State.QUEUED
                    && rec.priority < incomingPriority) {
                return id;
            }
        }
        return null;
    }
}
