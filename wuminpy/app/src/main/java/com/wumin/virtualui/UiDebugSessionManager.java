package com.wumin.virtualui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * 每个 :ui_* 进程内唯一的 UI 调试会话状态机（两种模式共用）：当前宿主、待启动/重启排队、
 * requestId 去重、launching/stopRequested、draining（等 Python 真正返回，最多 4s）、空闲通知。
 *
 * <p>各显示模式只提供一个 {@link Mode}：负责 launch（悬浮 Activity / 虚拟屏的创建）和
 * 结束进程策略；窗口、树、截图等由 {@link UiDebugHost} 实现。</p>
 */
final class UiDebugSessionManager {

    interface Mode {
        String id();

        Context appContext();

        /** 主线程：创建/显示宿主；成功后必须调 manager.hostReady(host) 或 hostFailed(error)。 */
        void launch(UiDebugStartRequest req);

        /** 主线程：排队重启且旧脚本已返回 → 结束本进程（主进程会重发 START，得到新解释器）。 */
        void killOwnProcess(String reason);

        /** 服务销毁时是否可安全结束本进程（例如 :ui_script 里还有别的 PythonUIActivity 时不能）。 */
        boolean shouldKillWhenIdle();
    }

    /** 两种宿主统一的清理时限：draining 等待、stop 强制终止都用这一个值。 */
    static final long CLEANUP_TIMEOUT_MS = 4000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final UiDebugSessionManager INSTANCE = new UiDebugSessionManager();

    static UiDebugSessionManager get() {
        return INSTANCE;
    }

    private Mode mode;
    private volatile UiDebugHost current;
    private volatile UiDebugStartRequest pending;
    private volatile UiDebugStartRequest launching;
    private volatile boolean stopRequested;
    private volatile String lastError;
    private volatile long drainingUntil;
    private int drainToken;
    private int stopWatchdogToken;
    /** 首次停止时确定的绝对截止时间（elapsedRealtime）；重复 stop 复用，不延长清理时间。 */
    private long stopDeadline;
    private volatile Runnable idleListener;

    private UiDebugSessionManager() {
    }

    void install(Mode m) {
        mode = m;
    }

    Mode mode() {
        return mode;
    }

    Context appContext() {
        Mode m = mode;
        return m == null ? null : m.appContext();
    }

    UiDebugHost current() {
        return current;
    }

    String lastError() {
        return lastError;
    }

    void setLastError(String error) {
        if (error != null) {
            lastError = error;
        }
    }

    void setIdleListener(Runnable listener) {
        idleListener = listener;
    }

    boolean isDraining() {
        return drainingUntil > SystemClock.elapsedRealtime();
    }

    boolean hasPending() {
        return pending != null || launching != null || isDraining() || UiDebugService.isStarting();
    }

    String pendingMode() {
        Mode m = mode;
        return hasPending() && m != null ? m.id() : "";
    }

    /** 任意线程。主线程上直接执行。 */
    void requestStart(Context context, String scriptPath, boolean debug, String requestId,
                      int width, int height, int dpi) {
        final UiDebugStartRequest req = new UiDebugStartRequest(context, scriptPath, debug, requestId,
                width, height, dpi);
        Runnable run = () -> handleStart(req);
        if (Looper.myLooper() == Looper.getMainLooper()) {
            run.run();
        } else {
            MAIN.post(run);
        }
    }

    private void handleStart(UiDebugStartRequest req) {
        Mode m = mode;
        if (m == null) {
            VirtualUiLog.error("调试会话管理器没有安装 Mode，忽略 START", null);
            return;
        }
        if (isDraining()) {
            VirtualUiLog.record("忽略 START：上一个宿主正在 draining（等它真正结束）");
            return;
        }
        if (launching != null) {
            VirtualUiLog.record("忽略重复/忙碌 START（上一次启动还在进行）");
            return;
        }
        if (pending != null) {
            VirtualUiLog.record("忽略重复/忙碌 START（已有待启动请求）");
            return;
        }
        UiDebugHost cur = current;
        if (cur != null) {
            if (req.requestId.equals(cur.requestId())) {
                VirtualUiLog.record("忽略重复 START（当前会话 requestId 相同）");
                return;
            }
            pending = req;
            stopRequested = false;
            VirtualUiLog.record("已有会话，排队并在旧会话结束后重启: " + req.scriptPath);
            cur.requestStop("restart");
            armCleanupWatchdog("restart");
            return;
        }
        lastError = null;
        launching = req;
        stopRequested = false;
        m.launch(req);
    }

    /** 主线程：宿主创建成功并已显示。 */
    void hostReady(UiDebugHost host) {
        launching = null;
        current = host;
        stopDeadline = 0L;
        if (stopRequested) {
            stopRequested = false;
            host.requestStop("stop-requested");
            armCleanupWatchdog("stop-requested");
        }
    }

    /** 主线程：launch 在宿主发布前失败（写本次 requestId 的终态，主进程能给出真实错误）。 */
    void hostFailed(String error) {
        UiDebugStartRequest req = launching;
        launching = null;
        stopDeadline = 0L;
        lastError = error;
        if (req != null) {
            UiDebugTerminalState.write(req.appContext, "", req.scriptPath, req.requestId,
                    System.currentTimeMillis(), error);
        }
        notifyIdle();
    }

    /** 主线程：宿主已经结束（Activity detach / 脚本线程返回）。先等 Python 真正收尾（draining）再通知空闲。 */
    void hostExited(UiDebugHost host) {
        if (current == host) {
            current = null;
        }
        stopWatchdogToken++;
        if (isDraining()) {
            return;
        }
        final int token = ++drainToken;
        long now = SystemClock.elapsedRealtime();
        // draining 复用首次停止确定的绝对截止时间（重复 stop 不延长）；非 stop 引起的退出
        // （脚本正常/异常结束）没有 stopDeadline，就从退出时刻起算 4s。
        long deadline = stopDeadline != 0L ? stopDeadline : now + CLEANUP_TIMEOUT_MS;
        if (deadline < now) {
            deadline = now;
        }
        drainingUntil = deadline;
        pollDrain(host, token);
    }

    private void pollDrain(final UiDebugHost host, final int token) {
        if (token != drainToken) {
            return;
        }
        boolean done = SystemClock.elapsedRealtime() >= drainingUntil;
        if (!done) {
            try {
                done = host.isQuiescent();
            } catch (Throwable ignored) {
            }
        }
        if (!done) {
            MAIN.postDelayed(() -> pollDrain(host, token), 100);
            return;
        }
        drainingUntil = 0L;
        stopDeadline = 0L;
        if (pending != null) {
            // 排队重启：新运行必须新解释器 → 结束本进程，主进程会重发 START（impl.start 的等待循环）。
            pending = null;
            Mode m = mode;
            if (m != null) {
                m.killOwnProcess("restart");
            } else {
                notifyIdle();
            }
        } else {
            notifyIdle();
        }
    }

    /** 任意线程。 */
    void requestStopCurrent(String reason) {
        Runnable run = () -> {
            pending = null;
            stopRequested = false;
            UiDebugHost cur = current;
            if (cur != null) {
                cur.requestStop(reason);
                armCleanupWatchdog(reason);
            } else if (launching != null) {
                stopRequested = true;
                armCleanupWatchdog(reason);
            } else if (!isDraining()) {
                notifyIdle();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            run.run();
        } else {
            MAIN.post(run);
        }
    }

    /** 宿主自己发起的停止（如预览 ✕、Python finish_activity、Presentation dismiss）也纳入统一时限。 */
    void onHostStopRequested(String reason) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            armCleanupWatchdog(reason);
        } else {
            MAIN.post(() -> armCleanupWatchdog(reason));
        }
    }

    /** 停止请求发出后 CLEANUP_TIMEOUT_MS 内 host 仍未结束 → 由本管理器决定强制结束宿主进程。 */
    private void armCleanupWatchdog(String reason) {
        if (current == null && launching == null) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (stopDeadline == 0L) {
            stopDeadline = now + CLEANUP_TIMEOUT_MS;
        }
        long remaining = stopDeadline - now;
        if (remaining <= 0L) {
            remaining = 1L;
        }
        final int token = ++stopWatchdogToken;
        MAIN.postDelayed(() -> {
            if (token != stopWatchdogToken) {
                return;
            }
            if (current == null && launching == null) {
                return;
            }
            VirtualUiLog.error("清理超时 " + CLEANUP_TIMEOUT_MS + "ms 仍有会话（" + reason + "），强制结束宿主进程", null);
            Mode m = mode;
            if (m != null) {
                m.killOwnProcess("cleanup-timeout");
            }
        }, remaining);
    }

    private void notifyIdle() {
        // 延迟一拍再复查：ACTION_STOP 后面可能紧跟 ACTION_START，不能在后者处理前就 stopSelf。
        MAIN.post(() -> {
            if (current != null || pending != null || launching != null || isDraining()) {
                return;
            }
            Runnable listener = idleListener;
            if (listener != null) {
                listener.run();
            }
        });
    }
}
