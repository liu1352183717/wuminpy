package com.wumin.python;

import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

/** Child endpoint for the dedicated UI and AI processes. One run per process. */
public final class DedicatedScript {
    public static final String HOST = "com.wumin.python.DEDICATED_HOST";
    public static final int READY = 1, START = 2, STOP = 3, DONE = 4, EXIT = 5, CLOSING = 6;
    public static final int REJECT = 8; // 7 is TaskResources.REQUEST
    private final String id;
    private final Messenger host;
    private final android.os.IBinder.DeathRecipient hostDeath = DedicatedScript::exit;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler control;
    private final Runnable close, wake;
    private final boolean ui;
    private boolean started, returned, destroyed, stopping, finished;
    private String error;
    private volatile boolean cancelled;
    private volatile boolean rejected;

    /** start must only enqueue work. Android lifecycle operations stay on main. */
    public DedicatedScript(Intent intent, boolean ui, Runnable start, Runnable close, Runnable wake) {
        this.wake = wake;
        id = intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID);
        host = intent.getParcelableExtra(HOST);
        this.ui = ui;
        this.close = close;
        HandlerThread thread = new HandlerThread("ScriptControl");
        thread.start();
        control = new Handler(thread.getLooper(), msg -> {
            switch (msg.what) {
                case START:
                    if (!started && !stopping && !finished) {
                        started = true;
                        start.run();
                    }
                    break;
                case TaskResources.REQUEST:
                    if (started && !finished) TaskResources.sample(id, msg);
                    break;
                case STOP: stop(); break;
                case REJECT: rejectRestoredWindow(); break;
                case EXIT: if (finished) exit(); break;
                default: return false;
            }
            return true;
        });
    }

    /** Publish the owner's runtime field before the host can reply with START.
     * Sending READY on the control queue also orders it before STOP/EXIT handling. */
    public void connect(boolean prewarmed) {
        connect(prewarmed, false);
    }

    /** A restored Activity carries a persisted UI snapshot and may reopen its task. */
    public void connect(boolean prewarmed, boolean restoredState) {
        control.post(() -> sendReady(prewarmed, restoredState));
    }

    private void sendReady(boolean prewarmed, boolean restoredState) {
        try {
            host.getBinder().linkToDeath(hostDeath, 0);
            Message ready = Message.obtain(null, READY);
            ready.arg1 = prewarmed ? 1 : 0;
            ready.arg2 = restoredState ? 1 : 0;
            ready.replyTo = new Messenger(control);
            host.send(ready);
        } catch (RemoteException dead) {
            exit();
        }
    }

    public boolean cancelled() { return cancelled; }
    public boolean rejected() { return rejected; }

    private void rejectRestoredWindow() {
        if (!ui || started || finished) return;
        // No user code ran and this endpoint never owned the task. A normal
        // DONE/EXIT sequence could kill a successor sharing this process.
        finished = rejected = true;
        Log.i("DedicatedScript", "Closing restored UI without an active task: " + id);
        host.getBinder().unlinkToDeath(hostDeath, 0);
        main.post(close);
        control.getLooper().quitSafely();
    }

    public void returned(String failure) {
        control.post(() -> {
            returned = true;
            if (!stopping) error = failure;
            if (ui && error != null) main.post(close);
            finishIfReady();
        });
    }

    public void destroyed() {
        control.post(() -> {
            destroyed = true;
            if (!finished && !stopping) {
                try {
                    host.send(Message.obtain(null, CLOSING));
                } catch (RemoteException dead) {
                    exit();
                }
            }
            if (!returned) stop();
            finishIfReady();
        });
    }

    private void stop() {
        if (stopping || finished) return;
        stopping = true;
        cancelled = true;
        if (wake != null) wake.run();
        if (ui && !destroyed) main.post(close);
        if (started && !returned) {
            // GIL acquisition may block. Keep the control thread and Android main looper free.
            new Thread(() -> PythonRunner.stopNativeScript(id), "ScriptInterrupt").start();
        }
        finishIfReady();
    }

    private void finishIfReady() {
        if (finished || (started && !returned) || (ui && !destroyed)) return;
        finished = true;
        if (ui && started) {
            try {
                PythonRunner.clearScriptObjects(id);
            } catch (Throwable failure) {
                Log.e("DedicatedScript", "UI cleanup failed", failure);
                error = "UI 清理失败";
            }
        }
        if (!ui) main.post(close);
        Message done = Message.obtain(null, DONE);
        done.getData().putString(PythonRunner.EXTRA_ERROR, error);
        if (started) done.getData().putIntArray(TaskResources.COUNTS, TaskResources.finished(id));
        try {
            host.send(done);
        } catch (RemoteException dead) {
            exit();
        }
        control.postDelayed(DedicatedScript::exit, 2000);
    }

    private static void exit() {
        Process.killProcess(Process.myPid());
    }
}
