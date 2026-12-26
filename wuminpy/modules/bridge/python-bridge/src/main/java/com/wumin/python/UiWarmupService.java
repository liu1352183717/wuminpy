package com.wumin.python;

import android.app.Service;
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
    // All state transitions run on the main looper. CPython initialization and
    // the one real script must use the same OS thread, including during a miss.
    private static ExecutorService worker;
    private static boolean claimed, bound, ready;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable RETIRE = () -> {
        if (!bound && !claimed && ProcessInfo.processName().endsWith(":ui_script")) {
            Process.killProcess(Process.myPid());
        }
    };

    /** A cancelled bind may start the process without creating the Service. */
    public static void retireIfUnclaimed() {
        MAIN.postDelayed(RETIRE, 3000);
    }

    @Override public IBinder onBind(Intent intent) {
        bound = true;
        MAIN.removeCallbacks(RETIRE);
        return new Messenger(new Handler(Looper.getMainLooper(), msg -> {
            if (msg.what != PREPARE || msg.replyTo == null || claimed || !bound) return true;
            Messenger host = msg.replyTo;
            if (worker == null) {
                worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "PythonUI-prepare"));
                android.content.Context app = getApplicationContext();
                worker.execute(() -> {
                    try {
                        PythonRunner.prepareUiInterpreter(app);
                    } catch (Throwable failure) {
                        // Never attempt to reuse a partially initialized VM.
                        Log.e("UiWarmup", "Interpreter initialization failed", failure);
                        Process.killProcess(Process.myPid());
                    }
                });
            }
            worker.execute(() -> MAIN.post(() -> {
                if (claimed || !bound) return;
                ready = true;
                try {
                    host.send(Message.obtain(null, READY));
                } catch (RemoteException ignored) {
                    // A dead host also releases its binding.
                }
            }));
            return true;
        })).getBinder();
    }

    @Override public void onDestroy() {
        bound = false;
        // Allow an Activity already en route to claim this process.
        if (!claimed) MAIN.postDelayed(RETIRE, 1000);
        super.onDestroy();
    }

    public static boolean claim() {
        claimed = true;
        MAIN.removeCallbacks(RETIRE);
        return ready;
    }

    public static void startScript(String name, Runnable script) {
        if (worker == null) {
            new Thread(script, name).start();
        } else {
            worker.execute(() -> {
                Thread.currentThread().setName(name);
                script.run();
            });
        }
    }
}
