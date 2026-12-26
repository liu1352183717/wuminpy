package com.wumin.python;

import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;

import java.util.HashMap;
import java.util.Map;

/** Child side of the runtime's per-launch Messenger. No polling or script evaluation. */
public final class TaskResources {
    public static final int REQUEST = 7;
    public static final String COUNTS = "com.wumin.python.RESOURCE_COUNTS";
    private static final Object LOCK = new Object();
    private static final Map<String, Snapshot> SAMPLING = new HashMap<>();

    /** One snapshot worker per task. Retries replace the old reply target instead of adding threads. */
    private static final class Snapshot {
        final String taskId;
        Messenger target;

        Snapshot(String taskId, Messenger target) {
            this.taskId = taskId;
            this.target = target;
        }
    }

    private TaskResources() {}

    public static void sample(String taskId, Message request) {
        Messenger result = request.replyTo;
        if (result == null) return;
        if (taskId == null) {
            reply(result, null);
            return;
        }
        final Snapshot snapshot;
        synchronized (LOCK) {
            Snapshot active = SAMPLING.get(taskId);
            if (active != null) {
                // A retry only needs the newest reply channel; older waiters already timed out.
                active.target = result;
                return;
            }
            snapshot = new Snapshot(taskId, result);
            SAMPLING.put(taskId, snapshot);
        }
        // A blocked interpreter must never hold up STOP or the Android main looper.
        Thread worker = new Thread(() -> {
            int[] counts = null;
            try {
                counts = read(taskId, false);
            } finally {
                replyLatest(snapshot, counts);
            }
        }, "PyResourceSnapshot");
        try {
            worker.start();
        } catch (RuntimeException | Error failure) {
            Log.w("TaskResources", "Resource sampling thread failed to start", failure);
            replyLatest(snapshot, null);
        }
    }

    private static void replyLatest(Snapshot snapshot, int[] counts) {
        Messenger target;
        synchronized (LOCK) {
            if (SAMPLING.get(snapshot.taskId) != snapshot) return;
            SAMPLING.remove(snapshot.taskId);
            target = snapshot.target;
            snapshot.target = null;
        }
        if (target != null) reply(target, counts);
    }

    private static void reply(Messenger target, int[] counts) {
        Message response = Message.obtain();
        response.getData().putIntArray(COUNTS, counts);
        try {
            target.send(response);
        } catch (RemoteException | RuntimeException ignored) {
            // Host has already gone away.
        }
    }

    public static int[] finished(String taskId) {
        return read(taskId, true);
    }

    private static int[] read(String taskId, boolean finished) {
        try {
            return PythonRunner.resourceCounts(taskId, finished);
        } catch (RuntimeException | LinkageError failure) {
            Log.w("TaskResources", "Resource counts unavailable", failure);
            return null;
        }
    }
}
