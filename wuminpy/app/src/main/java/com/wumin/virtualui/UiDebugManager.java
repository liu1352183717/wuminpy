package com.wumin.virtualui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

import com.wumin.core.VirtualUiDebug;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 主进程的 UI 调试管理器（UiDebugManager，实现 {@link VirtualUiDebug}）：统一选择 float/virtual 宿主服务、
 * 起停等待、requestId/终态判定、调试命令 socket。
 *
 * <p>每次运行使用全新的 :ui_virtual 进程（服务销毁时结束该进程），因此用户改过的
 * helper 模块会被重新导入、wumin.util.resources 的任务归属也会重新建立。重启 = 先确认
 * 旧服务/进程已经消失（socket 连不上），再发 START。</p>
 */
public final class UiDebugManager implements VirtualUiDebug {

    private static final long START_TIMEOUT_MS = 20_000L;
    private static final long STOP_TIMEOUT_MS = 8_000L;

    /** 主进程记录的启动中请求（宿主进程可能还没起来时 stop 也能立即取消它）。 */
    private static final class Inflight {
        final String requestId;
        final String mode;
        /** 单调递增请求序号：新的启动请求只能取消比它老的 inflight（最后请求生效）。 */
        final long seq;
        volatile boolean cancelled;
        /** START 是否已真正发出（stop 据此决定要不要向该 mode 的 service 发 STOP 并等待）。 */
        volatile boolean sent;

        Inflight(String requestId, String mode, long seq) {
            this.requestId = requestId;
            this.mode = mode;
            this.seq = seq;
        }
    }

    /** 每次 start 分配的递增序号（last-request-wins 的依据）。 */
    private static final java.util.concurrent.atomic.AtomicLong REQUEST_SEQ =
            new java.util.concurrent.atomic.AtomicLong();

    private static final java.util.Map<String, Inflight> INFLIGHT =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 串行化「标记 cancelled/读 sent」与「检查 cancelled 后发 START」，关闭取消竞态窗口。 */
    private static final Object START_LOCK = new Object();

    @Override
    public boolean isSupported(Context context) {
        return context != null;
    }

    @Override
    public boolean isRunning(Context context) {
        try {
            JSONObject session = sessionFromStatus(status(context));
            return session != null && session.optBoolean("running", false);
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public String start(Context context, String scriptPath, boolean debug, String mode) throws Exception {
        return start(context, scriptPath, debug, mode, 0, 0, 0);
    }

    @Override
    public String start(Context context, String scriptPath, boolean debug, String mode,
                        int width, int height, int dpi) throws Exception {
        String hostMode;
        if (mode == null || mode.trim().isEmpty() || VirtualUiDebug.MODE_FLOAT.equals(mode)) {
            hostMode = VirtualUiDebug.MODE_FLOAT;
        } else if (VirtualUiDebug.MODE_VIRTUAL.equals(mode)) {
            hostMode = VirtualUiDebug.MODE_VIRTUAL;
        } else {
            throw new IllegalArgumentException("未知模式: " + mode + "（支持 float | virtual）");
        }
        if (scriptPath == null || scriptPath.trim().isEmpty()) {
            throw new IllegalArgumentException("scriptPath 为空");
        }
        boolean virtualMode = VirtualUiDebug.MODE_VIRTUAL.equals(hostMode);
        int w = width > 0 ? width : VirtualUiSession.DEFAULT_WIDTH;
        int h = height > 0 ? height : VirtualUiSession.DEFAULT_HEIGHT;
        int d = dpi > 0 ? dpi : VirtualUiSession.DEFAULT_DPI;
        if (w < 320 || w > 2048 || h < 320 || h > 4096 || d < 120 || d > 640) {
            throw new IllegalArgumentException("分辨率/DPI 超出范围: " + w + "x" + h + "@" + d
                    + "（width 320-2048, height 320-4096, dpi 120-640）");
        }
        if (!new File(scriptPath).isFile()) {
            throw new IllegalArgumentException("脚本不存在: " + scriptPath);
        }
        if (!VirtualUiDebug.MODE_VIRTUAL.equals(hostMode) && !canStartFloat(context)) {
            return failResult("悬浮界面需要 WuminPy 在前台（或授予悬浮窗权限后才能在后台由 MCP 启动）；"
                    + "请先打开 App 重试，或改用 mode=virtual（虚拟屏）。", null);
        }
        // 先登记本次请求，再做「切换模式/重启」的前置停止：停止期间用户调用 stop() 也能找到并取消它。
        String requestId = java.util.UUID.randomUUID().toString();
        long seq = REQUEST_SEQ.incrementAndGet();
        Inflight inflight = new Inflight(requestId, hostMode, seq);
        synchronized (START_LOCK) {
            // 最后请求生效：新请求立即让更早的 inflight 失效（旧请求不能取消更新的请求）。
            for (Inflight i : INFLIGHT.values()) {
                if (i.seq < seq) {
                    i.cancelled = true;
                }
            }
            INFLIGHT.put(requestId, inflight);
        }
        try {
        // 已有会话在跑：先真正停掉（等到 socket 断开），下一次运行才是新解释器进程。
        // 内部停止保留本次 requestId（不取消自己）；用户 stop() 仍会取消它并阻止后续 START。
        try {
            JSONObject st = new JSONObject(status(context));
            JSONObject data = st.optJSONObject("data");
            JSONObject cur = data == null ? null : data.optJSONObject("session");
            JSONObject info = data == null ? null : data.optJSONObject("info");
            boolean pending = info != null && info.optBoolean("pending", false);
            if ((cur != null && cur.optBoolean("running", false)) || pending) {
                String stoppedRaw = stopInternal(context, inflight);
                JSONObject stoppedJson = new JSONObject(stoppedRaw);
                if (!stoppedJson.optBoolean("ok", false)) {
                    return stoppedRaw;
                }
            }
        } catch (Throwable ignored) {
        }
        if (inflight.cancelled) {
            return failResult("已取消：启动过程中收到 stop 请求", null);
        }

        Intent intent = buildIntent(context, UiDebugService.serviceClassForMode(hostMode),
                UiDebugService.ACTION_START);
        intent.putExtra(UiDebugService.EXTRA_SCRIPT_PATH, scriptPath);
        intent.putExtra(UiDebugService.EXTRA_DEBUG, debug);
        intent.putExtra(UiDebugService.EXTRA_REQUEST_ID, requestId);
        intent.putExtra(UiDebugService.EXTRA_WIDTH, w);
        intent.putExtra(UiDebugService.EXTRA_HEIGHT, h);
        intent.putExtra(UiDebugService.EXTRA_DPI, d);

        long deadline = System.currentTimeMillis() + START_TIMEOUT_MS;
        long nextSendAt = 0L;
        int sends = 0;
        boolean alive = false;
        String lastError = null;
        JSONObject lastSession = null;

        while (System.currentTimeMillis() < deadline) {
            if (inflight.cancelled) {
                return failResult("已取消：启动过程中收到 stop 请求", null);
            }
            long now = System.currentTimeMillis();
            // 服务冷启动约 1.5~2s：发一次 START 后给 3 秒；只有 socket 从未起来/中途断开才重发。
            if (now >= nextSendAt && sends < 10) {
                boolean cancelledNow = false;
                synchronized (START_LOCK) {
                    if (inflight.cancelled) {
                        cancelledNow = true;
                    } else {
                        inflight.sent = true;
                        try {
                            sendService(context, intent);
                        } catch (Throwable t) {
                            lastError = t.toString();
                        }
                    }
                }
                if (cancelledNow) {
                    return failResult("已取消：启动过程中收到 stop 请求", null);
                }
                nextSendAt = now + 3000L;
                alive = false;
                sends++;
            }
            Thread.sleep(150);
            String raw;
            try {
                raw = command(context, "status");
            } catch (IllegalStateException unreachable) {
                // 连不上：可能进程还没起、正在被杀、或脚本已经快速结束。
                if (alive) {
                    // 刚刚还活着，现在 socket 没了：旧服务/进程结束，稍后重发 START。
                    alive = false;
                    nextSendAt = System.currentTimeMillis() + 300L;
                }
                JSONObject term = UiDebugTerminalState.read(context);
                if (term != null && requestId.equals(term.optString("requestId", ""))
                        && term.optLong("finishedAt", 0L) > 0L) {
                    return failResult(terminalMessage(term), null);
                }
                continue;
            } catch (java.io.IOException io) {
                lastError = io.toString();
                continue;
            }
            alive = true;
            JSONObject env = new JSONObject(raw);
            if (!env.optBoolean("ok", false)) {
                lastError = env.optString("error", "status 失败");
                continue;
            }
            JSONObject data = env.optJSONObject("data");
            JSONObject session = data == null ? null : data.optJSONObject("session");
            if (session == null) {
                JSONObject info = data == null ? null : data.optJSONObject("info");
                String err = info == null ? null : info.optString("lastError", "");
                if (err != null && !err.isEmpty() && !"null".equals(err)) {
                    lastError = err;
                }
                continue;
            }
            lastSession = session;
            boolean ready = requestId.equals(session.optString("requestId", ""))
                    && hostMode.equals(session.optString("mode", ""))
                    && session.optBoolean("running", false)
                    && !session.optBoolean("stopping", false);
            if (ready) {
                synchronized (START_LOCK) {
                    if (inflight.cancelled) {
                        // 返回成功前再确认请求仍有效：已被更新的启动请求或用户 stop 取消。
                        return failResult("已取消：被更新的启动请求或用户停止取消", null);
                    }
                }
                JSONObject out = new JSONObject();
                out.put("ok", true);
                out.put("session", session);
                return out.toString();
            }
            // 旧会话（requestId 不同）还在：等它退出/被杀，然后重新发 START。
        }
        return failResult("启动调试会话超时" + (lastError == null ? "" : "：" + lastError), lastSession);
        } finally {
            INFLIGHT.remove(requestId, inflight);
        }
    }

    @Override
    public String stop(Context context) throws Exception {
        return stopInternal(context, null);
    }

    /**
     * 停止当前调试会话。keep != null 时是 start() 的内部切换停止：只取消比 keep 更早的
     * inflight（最后请求生效），不碰更新的请求；用户 stop() 传 null → 取消全部 inflight。
     */
    private String stopInternal(Context context, Inflight keep) throws Exception {
        // 主进程先把启动中请求标记为取消：宿主进程还没起来（冷启动）时，stop 也不会误以为
        // “没有会话可停”；start() 的等待循环看到取消后立即返回且不再重发 START。
        java.util.List<Inflight> inflightList = new java.util.ArrayList<>();
        synchronized (START_LOCK) {
            for (Inflight i : INFLIGHT.values()) {
                if (keep != null && i.seq >= keep.seq) {
                    continue;
                }
                i.cancelled = true;
                inflightList.add(i);
            }
        }
        JSONObject current = null;
        boolean pending = false;
        String pendingMode = "";
        boolean reachable = false;
        try {
            String raw = command(context, "status");
            reachable = true;
            JSONObject env = new JSONObject(raw);
            if (!env.optBoolean("ok", false)) {
                JSONObject out = new JSONObject();
                out.put("ok", false);
                out.put("stopped", false);
                out.put("error", "调试服务返回失败状态，不能确认是否已停止: " + env.optString("error", ""));
                return out.toString();
            }
            JSONObject data = env.optJSONObject("data");
            if (data == null) {
                JSONObject out = new JSONObject();
                out.put("ok", false);
                out.put("stopped", false);
                out.put("error", "调试服务状态缺少 data，不能确认是否已停止");
                return out.toString();
            }
            current = data.optJSONObject("session");
            JSONObject info = data.optJSONObject("info");
            if (info != null) {
                pending = info.optBoolean("pending", false);
                pendingMode = info.optString("pendingMode", "");
            }
        } catch (IllegalStateException unreachable) {
            String msg = unreachable.getMessage();
            if (msg == null || !msg.startsWith("虚拟屏调试服务未运行")) {
                throw unreachable;
            }
            // 服务还没起来：不一定没有东西可停——主进程 inflight 里可能刚发过 START。
        } catch (java.io.IOException io) {
            JSONObject out = new JSONObject();
            out.put("ok", false);
            out.put("stopped", false);
            out.put("error", "读取调试服务状态失败，不能确认是否已停止: " + io);
            return out.toString();
        }

        java.util.Set<String> modes = new java.util.LinkedHashSet<>();
        if (current != null) {
            modes.add(current.optString("mode", ""));
        } else if (pending && pendingMode != null && !pendingMode.isEmpty()) {
            modes.add(pendingMode);
        }
        for (Inflight i : inflightList) {
            if (i.sent) {
                modes.add(i.mode);
            }
        }
        modes.remove("");
        if (modes.isEmpty()) {
            if (!reachable && inflightList.isEmpty()) {
                JSONObject out = new JSONObject();
                out.put("ok", true);
                out.put("stopped", true);
                return out.toString();
            }
            if (!pending) {
                JSONObject out = new JSONObject();
                out.put("ok", true);
                out.put("stopped", true);
                return out.toString();
            }
            JSONObject out = new JSONObject();
            out.put("ok", false);
            out.put("stopped", false);
            out.put("error", "无法从状态判断宿主模式（缺少 mode/pendingMode），未发送停止");
            return out.toString();
        }
        for (String m : modes) {
            sendService(context, buildIntent(context, UiDebugService.serviceClassForMode(m),
                    UiDebugService.ACTION_STOP));
        }

        // 有东西要停（会话/pending/冷启动 inflight）：等到 socket 曾可达并最终断开才算 stopped。
        // 冷启动场景 socket 一开始连不上属于正常（服务稍后才起来），不能立即谎报成功。
        long deadline = System.currentTimeMillis() + STOP_TIMEOUT_MS;
        boolean sawReachable = reachable;
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(150);
            try {
                command(context, "status");
                sawReachable = true;
            } catch (IllegalStateException unreachable) {
                String msg = unreachable.getMessage();
                if (msg != null && msg.startsWith("虚拟屏调试服务未运行")) {
                    if (sawReachable) {
                        JSONObject out = new JSONObject();
                        out.put("ok", true);
                        out.put("stopped", true);
                        return out.toString();
                    }
                    // 还没看到服务起来：继续等 START/STOP 被处理（冷启动最多约 2s）。
                }
            } catch (java.io.IOException e) {
                // 读超时等：继续等 deadline（不谎报已停止）
            }
        }
        JSONObject out = new JSONObject();
        out.put("ok", false);
        out.put("stopped", false);
        out.put("error", "停止超时：会话可能仍在运行（稍后用 vdisplay_status 确认）");
        return out.toString();
    }

    @Override
    public String status(Context context) throws Exception {
        try {
            return command(context, "status");
        } catch (IllegalStateException e) {
            String msg = e.getMessage();
            if (msg == null || !msg.startsWith("虚拟屏调试服务未运行")) {
                throw e;
            }
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("cmd", "status");
            JSONObject data = new JSONObject();
            data.put("session", JSONObject.NULL);
            JSONObject info = new JSONObject();
            info.put("running", false);
            info.put("reachable", false);
            info.put("note", "虚拟屏调试服务未运行");
            JSONObject term = UiDebugTerminalState.read(context);
            if (term != null) {
                String err = term.optString("error", "");
                if (!err.isEmpty()) {
                    info.put("lastError", err);
                }
                info.put("lastScriptPath", term.optString("scriptPath", ""));
                info.put("lastFinishedAt", term.optLong("finishedAt", 0L));
                info.put("lastNormal", term.optBoolean("normal", false));
            }
            data.put("info", info);
            out.put("data", data);
            out.put("ts", System.currentTimeMillis());
            return out.toString();
        }
    }

    @Override
    public String command(Context context, String command) throws Exception {
        if (command == null || command.trim().isEmpty()) {
            throw new IllegalArgumentException("command 为空");
        }
        String token = readToken(context);
        if (token == null || token.isEmpty()) {
            throw new IllegalStateException("虚拟屏调试服务未运行（尚未生成会话令牌）");
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", UiDebugServer.PORT), 1500);
            socket.setSoTimeout(12000);
            BufferedWriter out = new BufferedWriter(
                    new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out.write("auth " + token);
            out.write('\n');
            out.flush();
            String authResp = in.readLine();
            if (authResp == null) {
                throw new IllegalStateException("虚拟屏调试服务没有返回鉴权结果");
            }
            JSONObject auth = new JSONObject(authResp);
            if (!auth.optBoolean("ok", false)) {
                throw new IllegalStateException("虚拟屏调试鉴权失败（服务可能刚重启，请重试）: "
                        + auth.optString("error", ""));
            }
            out.write(command.replace('\n', ' ').replace('\r', ' '));
            out.write('\n');
            out.flush();
            String line = in.readLine();
            if (line == null) {
                throw new IllegalStateException("虚拟屏调试服务没有返回");
            }
            return line;
        } catch (java.net.ConnectException e) {
            throw new IllegalStateException("虚拟屏调试服务未运行（127.0.0.1:" + UiDebugServer.PORT + " 连不上）");
        }
    }

    // ---------------- helpers ----------------

    /**
     * Android 10+ 后台启动 Activity 受限；悬浮界面是 Activity，所以后台 MCP 调用需要系统豁免
     * （SYSTEM_ALERT_WINDOW 权限）或 App 至少可见。否则提前给明确错误，而不是让 startActivity
     * 被静默拦掉后等 20 秒超时。
     */
    private static boolean canStartFloat(Context context) {
        try {
            if (android.provider.Settings.canDrawOverlays(context)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            android.app.ActivityManager.RunningAppProcessInfo info =
                    new android.app.ActivityManager.RunningAppProcessInfo();
            android.app.ActivityManager.getMyMemoryState(info);
            // 注意：MCP 常驻前台服务会让 importance 变成 FOREGROUND_SERVICE(125)，那并不代表
            // 有可见 Activity。只有 IMPORTANCE_FOREGROUND(100) 才算 App 真的在前台。
            return info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
        } catch (Throwable t) {
            return true;
        }
    }

    private static String readToken(Context context) {
        try {
            File f = new File(context.getApplicationContext().getFilesDir(),
                    UiDebugServer.TOKEN_FILE);
            if (!f.isFile()) {
                return null;
            }
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String terminalMessage(JSONObject term) {
        String err = term.optString("error", "");
        if (!err.isEmpty()) {
            return err;
        }
        return "脚本已结束，没有保持界面（.ui.py 需要以 App(...).run() 保持运行）";
    }

    private static String failResult(String error, JSONObject session) throws Exception {
        JSONObject out = new JSONObject();
        out.put("ok", false);
        out.put("error", error == null ? "启动虚拟屏会话失败" : error);
        if (session != null) {
            out.put("session", session);
        }
        return out.toString();
    }

    private static JSONObject sessionFromStatus(String statusJson) throws Exception {
        JSONObject env = new JSONObject(statusJson);
        JSONObject data = env.optJSONObject("data");
        if (data == null) {
            return null;
        }
        JSONObject session = data.optJSONObject("session");
        if (session == null || session == JSONObject.NULL) {
            return null;
        }
        return session;
    }

    private static Intent buildIntent(Context context, String className, String action) {
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(context.getPackageName(), className));
        intent.setAction(action);
        return intent;
    }

    private static void sendService(Context context, Intent intent) {
        context.startForegroundService(intent);
    }
}
