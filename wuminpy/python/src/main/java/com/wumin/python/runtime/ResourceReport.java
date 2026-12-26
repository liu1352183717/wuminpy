package com.wumin.python.runtime;

import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

import com.wumin.python.TaskResources;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Owned by one TaskRecord. Live queries share one request until all of its waiters time out. */
final class ResourceReport {
    private static final long SAMPLE_TIMEOUT_MS = 400;

    // wumin.runtime._counts: fixed non-negative counters. Never pass arbitrary Python data.
    private static final String[] KEYS = {
            "proxies", "proxyHandles", "timers", "coroutines", "windows",
            "callbacks", "buffers", "receivers", "transports", "workers",
            "registered", "revoked", "executed", "cleanupErrors"
    };
    /** One Binder round trip. A timeout releases the slot once its last waiter has left. */
    private static final class Attempt {
        final CompletableFuture<int[]> result = new CompletableFuture<>();
        int waiters;
    }

    private Messenger endpoint;
    private Attempt pending;
    private final ArrayList<Attempt> inflight = new ArrayList<>();
    private int[] terminal;

    synchronized void attach(Messenger child) {
        endpoint = child;
    }

    synchronized void finish(int[] counts) {
        endpoint = null;
        if (valid(counts, 2)) terminal = counts;
        pending = null;
        ArrayList<Attempt> waiting = new ArrayList<>(inflight);
        inflight.clear();
        for (Attempt attempt : waiting) attempt.result.complete(null);
    }

    private static boolean valid(int[] counts, int rows) {
        if (counts == null || counts.length != rows * KEYS.length) return false;
        for (int value : counts) if (value < 0) return false;
        return true;
    }

    private static JSONObject row(int[] counts, int offset) throws JSONException {
        JSONObject out = new JSONObject();
        for (int i = 0; i < KEYS.length; ++i) out.put(KEYS[i], counts[offset + i]);
        return out;
    }

    private synchronized void complete(Attempt attempt, int[] data) {
        if (pending == attempt) pending = null;
        inflight.remove(attempt);
        // A late valid reply still releases concurrent callers that timed out first.
        attempt.result.complete(valid(data, 1) ? data : null);
    }

    /** Last waiter gave up: make the next query start a fresh Binder round trip. */
    private synchronized void leave(Attempt attempt) {
        if (attempt.waiters <= 0) return;
        if (--attempt.waiters > 0) return;
        if (pending == attempt) pending = null;
        inflight.remove(attempt);
    }

    private Attempt request(Looper replyLooper) {
        Messenger target;
        Attempt attempt;
        synchronized (this) {
            if (endpoint == null) return null;
            if (pending != null) {
                pending.waiters++;
                return pending;
            }
            target = endpoint;
            pending = attempt = new Attempt();
            attempt.waiters = 1;
            inflight.add(attempt);
        }
        Message message = Message.obtain(null, TaskResources.REQUEST);
        message.replyTo = new Messenger(new Handler(replyLooper, reply -> {
            complete(attempt, reply.getData().getIntArray(TaskResources.COUNTS));
            return true;
        }));
        try {
            target.send(message);
        } catch (RemoteException | RuntimeException unavailable) {
            complete(attempt, null);
        }
        return attempt;
    }

    // Called from the MCP worker, always outside the process manager lock.
    int[] sample(Looper replyLooper) throws InterruptedException, TimeoutException {
        Attempt attempt = request(replyLooper);
        if (attempt == null) return null;
        try {
            return attempt.result.get(SAMPLE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException busy) {
            leave(attempt);
            throw busy;
        } catch (ExecutionException failure) {
            throw new IllegalStateException(failure.getCause());
        } catch (InterruptedException interrupted) {
            leave(attempt);
            throw interrupted;
        }
    }

    synchronized JSONObject describe(TaskRecord task, int[] live, boolean timeout) throws JSONException {
        JSONObject out = new JSONObject().put("ok", true).put("task_id", task.id)
                .put("state", task.state.name()).put("type", task.type);
        boolean terminalTask = task.isTerminal();
        if (terminal != null && terminalTask) {
            return out.put("available", true).put("phase", "final")
                    .put("before", row(terminal, 0)).put("after", row(terminal, KEYS.length));
        }
        if (task.isActive() && live != null) {
            return out.put("available", true).put("phase", "live").put("current", row(live, 0));
        }
        String reason = terminalTask ? "no_final_report" : timeout ? "timeout" : "not_ready";
        return out.put("available", false).put("reason", reason);
    }
}
