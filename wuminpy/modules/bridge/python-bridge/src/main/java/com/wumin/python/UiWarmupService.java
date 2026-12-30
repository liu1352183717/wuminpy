package com.wumin.python;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

import com.wumin.core.ProcessInfo;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A disposable interpreter in :ui_script. Never accepts script paths or executes user tasks. */
public final class UiWarmupService extends Service {
    public static final int PREPARE = 1, READY = 2;
    // The main looper owns the worker. After claim, ScriptControl may enqueue
    // the real script on it. CPython initialization and execution share a thread.
    private static ExecutorService worker;
    private static volatile boolean claimed;
    private static boolean bound, ready;
    private static Messenger pendingPrepare; // main looper, scoped to the current binding
    private static boolean modulesLoaded; // worker thread only
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable RETIRE = () -> {
        if (!bound && !claimed && ProcessInfo.processName().endsWith(":ui_script")) {
            Process.killProcess(Process.myPid());
        }
    };

    /** Called only by the UI process after application context setup. */
    public static void prepareProcess(Context context) {
        // A cancelled bind may start the process without creating the Service.
        MAIN.postDelayed(RETIRE, 3000);
        ensureWorker(context);
    }

    // Start the VM while the Activity is inflating, even when its launch beats
    // the host's PREPARE message. No task, script path or Activity is retained.
    private static void ensureWorker(Context context) {
        if (worker != null) return;
        Context app = context.getApplicationContext();
        worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "PythonUI-prepare"));
        worker.execute(() -> {
            long begin = android.os.SystemClock.elapsedRealtime();
            prepare(app, false);
            Log.d("WuminUIStartup", "vm_ms=" + (android.os.SystemClock.elapsedRealtime() - begin));
        });
    }

    private static void prepare(Context app, boolean preloadModules) {
        try {
            PythonRunner.prepareUiInterpreter(app, preloadModules);
        } catch (Throwable failure) {
            // Never attempt to reuse a partially initialized VM.
            Log.e("UiWarmup", "Interpreter initialization failed", failure);
            Process.killProcess(Process.myPid());
        }
    }

    @Override public IBinder onBind(Intent intent) {
        bound = true;
        MAIN.removeCallbacks(RETIRE);
        if (!claimed) ensureWorker(this);
        return new Messenger(new Handler(Looper.getMainLooper(), msg -> {
            if (msg.what != PREPARE || msg.replyTo == null || !bound) return true;
            pendingPrepare = msg.replyTo;
            if (!claimed) enqueuePrepare(getApplicationContext(), pendingPrepare);
            return true;
        })).getBinder();
    }

    private static void enqueuePrepare(Context app, Messenger host) {
        worker.execute(() -> {
            if (!claimed && !modulesLoaded) {
                prepare(app, true);
                modulesLoaded = true;
            }
            boolean loaded = modulesLoaded;
            MAIN.post(() -> {
                // Never acknowledge a previous binding, or a skipped import.
                if (claimed || pendingPrepare != host || !loaded) return;
                pendingPrepare = null;
                ready = true;
                try {
                    host.send(Message.obtain(null, READY));
                } catch (RemoteException ignored) {
                    // A dead host also releases its binding.
                }
            });
        });
    }

    @Override public void onDestroy() {
        bound = false;
        pendingPrepare = null;
        // Allow an Activity already en route to claim this process.
        if (!claimed) MAIN.postDelayed(RETIRE, 1000);
        super.onDestroy();
    }

    public static boolean claim(Context context, boolean dedicated) {
        claimed = true;
        MAIN.removeCallbacks(RETIRE);
        if (dedicated) ensureWorker(context);
        return ready;
    }

    /** Main looper only. A restored window was refused before running Python. */
    public static void releaseUnusedClaim(Context context) {
        claimed = false;
        if (!bound) {
            MAIN.postDelayed(RETIRE, 1000);
        } else if (pendingPrepare != null) {
            // The host can rebind while Android is restoring the old window.
            // Resume the request that was deferred until admission completed.
            enqueuePrepare(context.getApplicationContext(), pendingPrepare);
        }
    }

    public static void startScript(String name, Runnable script) {
        if (worker == null) {
            new Thread(script, name).start();
        } else {
            long queued = android.os.SystemClock.elapsedRealtime();
            worker.execute(() -> {
                Log.d("WuminUIStartup", "worker_wait_ms=" + (android.os.SystemClock.elapsedRealtime() - queued));
                Thread.currentThread().setName(name);
                script.run();
            });
        }
    }
}
