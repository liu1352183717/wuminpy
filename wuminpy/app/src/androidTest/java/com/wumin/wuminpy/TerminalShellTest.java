package com.wumin.wuminpy;

import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wumin.core.AppServices;
import com.wumin.core.ShizukuBridge;
import com.wumin.core.ShizukuApi;
import org.junit.Assume;
import com.wumin.merminal.TerminalActivity;
import com.wumin.merminal.TerminalService;
import com.wumin.merminal.TerminalSetupHelper;
import com.wumin.merminal.view.ShellTermSession;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertTrue;

/** Runs against an initialized app. The test double never changes device permission grants. */
@RunWith(AndroidJUnit4.class)
public class TerminalShellTest {
    @Before
    public void ensureBusyboxLinks() {
        // connectedDebugAndroidTest 不经过 MainActivity 的 EnvironmentBootstrapper，
        // 那里才会创建 grep 等 busybox applet 软链接；测试自己补齐这一步。
        TerminalSetupHelper.setupBusyboxLinks(
                InstrumentationRegistry.getInstrumentation().getTargetContext());
    }

    @Test
    public void deniedShizukuStartsLocalBash() throws Exception {
        AtomicInteger checks = new AtomicInteger();
        ShizukuBridge original = AppServices.find(ShizukuBridge.class);
        ShizukuBridge denied = (ShizukuBridge) Proxy.newProxyInstance(
                ShizukuBridge.class.getClassLoader(), new Class<?>[]{ShizukuBridge.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "isAvailable": return true;
                        case "isPreV11": return false;
                        case "hasPermission": checks.incrementAndGet(); return false;
                        case "startTerminalCommand":
                            assertTrue(!((boolean) args[2]));
                            original.startTerminalCommand((String[]) args[0],
                                    (android.os.ParcelFileDescriptor) args[1], false);
                            return null;
                        default: throw new AssertionError(method.getName());
                    }
                });
        AppServices.unregister(ShizukuBridge.class);
        try {
            AppServices.register(ShizukuBridge.class, denied);
            verifyBash(false);
            assertTrue(checks.get() > 0);
        } finally {
            AppServices.unregister(ShizukuBridge.class);
            if (original != null) AppServices.register(ShizukuBridge.class, original);
        }
    }

    @Test
    public void authorizedCommandsKeepBashAndPythonLocal() throws Exception {
        long deadline = SystemClock.elapsedRealtime() + 3000;
        while (!ShizukuApi.isReady() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100);
        Assume.assumeTrue("Requires an authorized adb Shizuku server",
                ShizukuApi.isReady() && ShizukuApi.getUid() == 2000);
        verifyBash(true);
    }

    private void verifyBash(boolean remote) throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context context = instrumentation.getTargetContext();
        CountDownLatch connected = new CountDownLatch(1);
        AtomicReference<ShellTermSession> session = new AtomicReference<>();
        ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                session.set(((TerminalService.LocalBinder) binder).getService().getSessionLiveData().getValue());
                connected.countDown();
            }

            @Override public void onServiceDisconnected(ComponentName name) {}
        };
        TerminalActivity activity = null;
        boolean bound = false;
        try {
            activity = (TerminalActivity) instrumentation.startActivitySync(
                    new Intent(context, TerminalActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            bound = context.bindService(new Intent(context, TerminalService.class), connection, 0);
            assertTrue(bound && connected.await(5, TimeUnit.SECONDS));
            ShellTermSession bash = session.get();
            assertTrue(bash != null && bash.getPid() > 0);
            bash.write("echo BASH_OK=$BASH_VERSION\r");
            bash.write("tty && alias ll && python3 -c 'import os;print(\"UID_OK\",os.getuid())'\r");
            bash.write("pip --version && echo PIP_''OK\r");
            bash.write("test \"$PREFIX\" = " + context.getFilesDir() + " && echo HOME_''OK\r");
            if (remote) {
                bash.write("pm path com.wumin.wuminpy | grep -q '^package:' && echo PM_''OK\r");
                bash.write("dumpsys battery | grep -q 'level:' && echo DUMP_''OK\r");
                bash.write("am get-current-user | grep -q '^[0-9]' && echo AM_''OK\r");
                bash.write("input help | grep -qi usage && echo INPUT_''OK\r");
                bash.write("pm path invalid.wumin.missing >/dev/null; echo RC_OK=$?\r");
                bash.write("test -z \"$(pm path 'x; echo INJECTED' 2>/dev/null)\" && echo ARG_''OK\r");
                bash.write("case \"$(printf abc | pm install -S 3 2>&1)\" in *INSTALL_PARSE_FAILED_NOT_APK*) echo STDIN_''OK;; esac\r");
                bash.write("n=$(dumpsys package com.wumin.wuminpy | wc -c); test \"${n:-0}\" -gt 100000 && echo BIG_''OK\r");
                bash.write("for i in 1 2 3 4; do (pm path com.wumin.wuminpy >/dev/null && echo CONC_$i) & done; wait; echo CONC_DONE\r");
                bash.write("test -n \"$WUMIN_COMMAND_SOCKET\" && echo SOCKET_''SET\r");
                bash.write("bash -c 'echo CHILD_${WUMIN_COMMAND_SOCKET:-UNSET}'\r");
                bash.write("for i in 1 2 3 4 5 6 7 8 9 10; do pm path com.wumin.wuminpy >/dev/null || echo LOOP_''FAIL; done; echo LOOP_''DONE\r");
            } else {
                bash.write("pm path com.wumin.wuminpy | grep -q '^package:' && echo FALLBACK_''OK\r");
            }
            long deadline = SystemClock.elapsedRealtime() + 30000;
            AtomicReference<String> screen = new AtomicReference<>("");
            do {
                SystemClock.sleep(100);
                instrumentation.runOnMainSync(() -> {
                    if (bash.getEmulator() != null)
                        screen.set(bash.getEmulator().getScreen().getTranscriptText());
                });
                String output = screen.get();
                boolean local = output.matches("(?s).*BASH_OK=[0-9]+\\..*")
                        && output.contains("/dev/pts/") && output.contains("UID_OK " + android.os.Process.myUid())
                        && output.contains("PIP_OK") && output.contains("HOME_OK");
                if (local && (remote ? output.contains("PM_OK") && output.contains("DUMP_OK")
                        && output.contains("AM_OK") && output.contains("INPUT_OK")
                        && output.contains("RC_OK=1") && output.contains("ARG_OK")
                        && output.contains("STDIN_OK") && output.contains("BIG_OK")
                        && output.contains("CONC_1") && output.contains("CONC_2")
                        && output.contains("CONC_3") && output.contains("CONC_4")
                        && output.contains("CONC_DONE")
                        && output.contains("SOCKET_SET") && output.contains("CHILD_UNSET")
                        && !output.contains("LOOP_FAIL") && output.contains("LOOP_DONE")
                        : output.contains("FALLBACK_OK"))) return;
            } while (SystemClock.elapsedRealtime() < deadline);
            org.junit.Assert.fail("Terminal did not become ready: " + screen.get());
        } finally {
            if (session.get() != null) session.get().write("exit\r");
            if (bound) context.unbindService(connection);
            if (activity != null) activity.finish();
        }
    }

    @Test
    public void ctrlCCancelsRunningDelegatedCommand() throws Exception {
        long deadline = SystemClock.elapsedRealtime() + 3000;
        while (!ShizukuApi.isReady() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100);
        Assume.assumeTrue("Requires an authorized adb Shizuku server",
                ShizukuApi.isReady() && ShizukuApi.getUid() == 2000);
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context context = instrumentation.getTargetContext();
        CountDownLatch connected = new CountDownLatch(1);
        AtomicReference<ShellTermSession> session = new AtomicReference<>();
        ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                session.set(((TerminalService.LocalBinder) binder).getService().getSessionLiveData().getValue());
                connected.countDown();
            }

            @Override public void onServiceDisconnected(ComponentName name) {}
        };
        TerminalActivity activity = null;
        boolean bound = false;
        try {
            activity = (TerminalActivity) instrumentation.startActivitySync(
                    new Intent(context, TerminalActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            bound = context.bindService(new Intent(context, TerminalService.class), connection, 0);
            assertTrue(bound && connected.await(5, TimeUnit.SECONDS));
            ShellTermSession bash = session.get();
            assertTrue(bash != null && bash.getPid() > 0);
            bash.write("echo CTRL_READY=OK\r");
            waitForTranscript(instrumentation, bash, "CTRL_READY=OK", 15000);
            bash.write("input swipe 10 10 20 20 6000\r");
            SystemClock.sleep(800);
            long interruptedAt = SystemClock.elapsedRealtime();
            bash.write("\u0003");
            bash.write("echo CTRL_AFTER=OK\r");
            waitForTranscript(instrumentation, bash, "CTRL_AFTER=OK", 4000);
            long elapsed = SystemClock.elapsedRealtime() - interruptedAt;
            assertTrue("Ctrl+C did not stop the command promptly: " + elapsed + "ms", elapsed < 3500);
        } finally {
            if (session.get() != null) session.get().write("exit\r");
            if (bound) context.unbindService(connection);
            if (activity != null) activity.finish();
        }
    }

    private String waitForTranscript(Instrumentation instrumentation, ShellTermSession bash,
                                     String needle, long timeoutMs) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        AtomicReference<String> screen = new AtomicReference<>("");
        do {
            SystemClock.sleep(100);
            instrumentation.runOnMainSync(() -> {
                if (bash.getEmulator() != null)
                    screen.set(bash.getEmulator().getScreen().getTranscriptText());
            });
            if (screen.get().contains(needle)) return screen.get();
        } while (SystemClock.elapsedRealtime() < deadline);
        org.junit.Assert.fail("Did not see " + needle + " in terminal: " + screen.get());
        return screen.get();
    }
}
