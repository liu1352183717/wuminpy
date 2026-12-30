package com.wumin.wuminpy.keepalive;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.json.JSONObject;

import com.wumin.core.NotificationChannels;
import com.wumin.core.NotificationFacade;
import com.wumin.logger.AppLog;
import com.wumin.service.ForegroundService;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Process;

/**
 * 进程隔离的 MCP 守护（manifest 中 android:process=":mcp_guard"）。
 *
 * <p>每 2 秒对主进程 MCP 做一次轻量健康检查：带 token 的 HTTP JSON-RPC {@code ping}，
 * 而不是只看 TCP 端口能否连接，因此 HTTP 处理线程卡死也会被判为不健康。
 * 状态机由 {@link McpWatchdogState} 负责：恢复宽限期固定，恢复期间不会刷新截止时间；
 * 宽限期结束且主进程 pid 未变化时才强制结束主进程，pid 已变化或进程不存在时只等待冷却。</p>
 *
 * <p>状态写到 {@code files/mcp_watchdog.json}，供 {@code app_state.mcp.watchdog} /
 * {@code mcp_server.watchdog} 查看。关闭 MCP 开关时由主进程调用 {@link #stop(Context)}
 * 停止；每轮直接读取 shared_prefs 的 mcp_enabled，关闭后不会自行恢复。</p>
 */
public class McpWatchdogService extends Service {

    private static final String TAG = "McpWatchdog";
    private static final String PREFS = "wumin";
    private static final String KEY_ENABLED = "mcp_enabled";
    private static final String STATUS_FILE = "mcp_watchdog.json";
    public static final int NOTIFICATION_ID = 0x5758;
    private static final int PORT = 8099;
    private static final long PROBE_INTERVAL_MS = 2000L;
    private static final int FAIL_THRESHOLD = 3;
    private static final long RECOVERY_COOLDOWN_MS = 8000L;
    private static final long RECOVERY_GRACE_MS = 12000L;
    private static final int HEALTH_CONNECT_TIMEOUT_MS = 700;
    private static final int HEALTH_READ_TIMEOUT_MS = 1200;
    private static final int TOKEN_MAX_CHARS = 256;

    private final McpWatchdogState state =
            new McpWatchdogState(FAIL_THRESHOLD, RECOVERY_COOLDOWN_MS, RECOVERY_GRACE_MS);

    private HandlerThread thread;
    private Handler handler;
    private volatile boolean stopping;
    private long lastProbeAt;
    private boolean lastProbeOk;
    private String healthMode = "";
    private String lastHealthError = "";
    private String lastError = "";
    private long startedAt;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (stopping) return;
            try {
                probeOnce();
            } catch (Throwable t) {
                lastError = "probe: " + t;
                AppLog.w(TAG, "守护探测异常", t);
            }
            if (stopping) return;
            try {
                writeStatus(true);
            } catch (Throwable ignored) {
            }
            if (!stopping && handler != null) handler.postDelayed(this, PROBE_INTERVAL_MS);
        }
    };

    /** 幂等启动（由主进程/开机广播/周期守护调用）。 */
    public static void start(Context context) {
        if (context == null) return;
        try {
            Intent intent = new Intent(context, McpWatchdogService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Throwable t) {
            AppLog.w(TAG, "启动 MCP 守护失败（系统可能限制后台启动）: " + t.getMessage());
        }
    }

    /** 停止守护（关闭 MCP 开关时调用）。 */
    public static void stop(Context context) {
        if (context == null) return;
        try {
            context.stopService(new Intent(context, McpWatchdogService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        startedAt = System.currentTimeMillis();
        try {
            NotificationChannels.ensureAll(this);
            startForegroundCompat(buildNotification());
        } catch (Throwable t) {
            AppLog.w(TAG, "守护前台通知失败: " + t.getMessage());
        }
        thread = new HandlerThread("mcp-watchdog");
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(tick);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            startForegroundCompat(buildNotification());
        } catch (Throwable ignored) {
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        stopping = true;
        try {
            writeStatus(false);
        } catch (Throwable ignored) {
        }
        if (handler != null) handler.removeCallbacks(tick);
        if (thread != null) {
            try {
                thread.quitSafely();
            } catch (Throwable ignored) {
            }
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private Notification buildNotification() {
        return NotificationFacade.ongoing(this, NotificationChannels.MCP_KEEPALIVE,
                "WuminPy MCP 守护中",
                "独立进程 · 主进程异常退出后自动恢复 MCP",
                NotificationFacade.openApp(this, null)).build();
    }

    // ================= 探测与恢复 =================

    private void probeOnce() {
        if (!isMcpEnabled()) {
            stopForDisabled();
            return;
        }
        long now = System.currentTimeMillis();
        lastProbeAt = now;
        HealthResult health = checkHealth();
        // 健康探测期间用户可能已关闭 MCP/停止守护：探测返回后再次确认，避免继续恢复动作。
        if (stopping) return;
        if (!isMcpEnabled()) {
            stopForDisabled();
            return;
        }
        lastProbeOk = health.ok;
        healthMode = health.mode;
        lastHealthError = health.ok ? "" : health.error;
        int pid = mainPid();
        McpWatchdogState.Decision decision = state.onProbe(now, lastProbeOk, pid);
        if (decision.action == McpWatchdogState.Action.START_RECOVERY) {
            lastError = "";
            if (!triggerRecovery(decision.reason)) {
                state.recoveryLaunchFailed(System.currentTimeMillis(), lastError);
            }
        } else if (decision.action == McpWatchdogState.Action.ESCALATE_KILL) {
            lastError = "";
            escalateKill(decision.targetPid, decision.reason);
        } else if (!decision.reason.isEmpty()) {
            AppLog.w(TAG, decision.reason);
        }
    }

    private void stopForDisabled() {
        AppLog.i(TAG, "MCP 已关闭，守护退出");
        stopping = true;
        try {
            writeStatus(false);
        } catch (Throwable ignored) {
        }
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.cancel(NOTIFICATION_ID);
        } catch (Throwable ignored) {
        }
        stopSelf();
    }

    private boolean triggerRecovery(String reason) {
        try {
            Intent recover = new Intent(this, ForegroundService.class);
            recover.setAction(ForegroundService.ACTION_RECOVER_MCP);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(recover);
            } else {
                startService(recover);
            }
            AppLog.i(TAG, reason);
            return true;
        } catch (Throwable t) {
            lastError = "拉起主进程失败: " + t;
            AppLog.w(TAG, reason + "；" + lastError, t);
            return false;
        }
    }

    private void escalateKill(int targetPid, String reason) {
        if (targetPid <= 0 || targetPid != mainPid()) {
            lastError = "升级前进程身份已变化，放弃结束主进程";
            AppLog.w(TAG, lastError + "（目标 pid=" + targetPid + "）");
            return;
        }
        try {
            Process.sendSignal(targetPid, Process.SIGNAL_KILL);
            AppLog.w(TAG, reason);
        } catch (Throwable t) {
            lastError = "结束主进程失败: " + t;
            AppLog.w(TAG, lastError, t);
        }
    }

    // ================= 健康检查 =================

    private static final class HealthResult {
        final boolean ok;
        final String mode;
        final String error;

        HealthResult(boolean ok, String mode, String error) {
            this.ok = ok;
            this.mode = mode == null ? "" : mode;
            this.error = error == null ? "" : error;
        }
    }

    /**
     * 轻量应用级健康检查：带 token POST /mcp 执行 JSON-RPC ping。
     * 相比只连接 TCP 端口，可识别端口仍在接受连接但 HTTP/MCP 处理线程卡死的情况。
     * token 读不到时降级为 TCP 探测并在状态中标记 health_mode=tcp-fallback。
     */
    private HealthResult checkHealth() {
        String token = readToken();
        if (token.isEmpty()) {
            boolean tcp = probePort();
            return new HealthResult(tcp, "tcp-fallback",
                    tcp ? "" : "token 不可读且 TCP 端口 " + PORT + " 不可达");
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://127.0.0.1:" + PORT + "/mcp?token="
                    + URLEncoder.encode(token, "UTF-8"));
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(HEALTH_CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(HEALTH_READ_TIMEOUT_MS);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] body = "{\"jsonrpc\":\"2.0\",\"id\":\"watchdog\",\"method\":\"ping\"}"
                    .getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body);
            }
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                return new HealthResult(false, "http", "HTTP " + code);
            }
            String text = readLimited(conn.getInputStream(), 2048);
            if (text.contains("\"result\"")) return new HealthResult(true, "http", "");
            String preview = text.length() > 120 ? text.substring(0, 120) : text;
            return new HealthResult(false, "http", "HTTP ping 响应异常: " + preview);
        } catch (SocketTimeoutException e) {
            return new HealthResult(false, "http", "HTTP ping 超时: " + e.getMessage());
        } catch (Throwable t) {
            return new HealthResult(false, "http", "HTTP ping 失败: " + t);
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private boolean probePort() {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress("127.0.0.1", PORT), HEALTH_CONNECT_TIMEOUT_MS);
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private String readToken() {
        File external = getExternalFilesDir(null);
        File[] candidates;
        if (external != null) {
            candidates = new File[]{
                    new File(external, "agent-token"),
                    new File(new File(getFilesDir(), "mcp"), "agent-token")
            };
        } else {
            candidates = new File[]{
                    new File(new File(getFilesDir(), "mcp"), "agent-token")
            };
        }
        for (File file : candidates) {
            if (!file.isFile()) continue;
            try (FileInputStream in = new FileInputStream(file)) {
                String text = readLimited(in, TOKEN_MAX_CHARS);
                int lineEnd = text.indexOf('\n');
                String first = (lineEnd >= 0 ? text.substring(0, lineEnd) : text).trim();
                if (!first.isEmpty()) return first;
            } catch (Throwable ignored) {
            }
        }
        return "";
    }

    private static String readLimited(InputStream in, int maxChars) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        byte[] buffer = new byte[256];
        int total = 0;
        int n;
        while ((n = in.read(buffer)) > 0) {
            sb.append(new String(buffer, 0, n, StandardCharsets.UTF_8));
            total += n;
            if (total >= maxChars) break;
        }
        return sb.toString();
    }

    /** 主进程 pid；不存在返回 0，查询失败返回 -1。 */
    private int mainPid() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return -1;
            List<ActivityManager.RunningAppProcessInfo> processes = am.getRunningAppProcesses();
            if (processes == null) return -1;
            String pkg = getPackageName();
            for (ActivityManager.RunningAppProcessInfo info : processes) {
                if (pkg.equals(info.processName)) return info.pid;
            }
            return 0;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 偏好设置是跨进程的：守护进程缓存 SharedPreferences 可能读不到主进程刚写入的
     * mcp_enabled=false。这里每轮直接读一次 shared_prefs/wumin.xml，读不到再回退缓存。
     */
    private boolean isMcpEnabled() {
        try {
            File file = new File(new File(getFilesDir().getParentFile(), "shared_prefs"), PREFS + ".xml");
            if (file.isFile()) {
                byte[] data = new byte[(int) Math.min(file.length(), 256 * 1024)];
                try (FileInputStream in = new FileInputStream(file)) {
                    int off = 0;
                    while (off < data.length) {
                        int n = in.read(data, off, data.length - off);
                        if (n <= 0) break;
                        off += n;
                    }
                }
                String xml = new String(data, StandardCharsets.UTF_8);
                int idx = xml.indexOf("name=\"" + KEY_ENABLED + "\"");
                if (idx >= 0) {
                    int start = xml.lastIndexOf('<', idx);
                    int end = xml.indexOf('>', idx);
                    if (start >= 0 && end > start) {
                        String tag = xml.substring(start, end + 1);
                        if (tag.contains("value=\"false\"")) return false;
                        if (tag.contains("value=\"true\"")) return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ENABLED, true);
    }

    private synchronized void writeStatus(boolean alive) {
        try {
            if (alive && stopping) alive = false;
            JSONObject o = new JSONObject();
            o.put("available", true);
            o.put("alive", alive);
            o.put("process", "mcp_guard");
            o.put("pid", Process.myPid());
            o.put("started_at", startedAt);
            o.put("last_probe_at", lastProbeAt);
            o.put("last_probe_ok", lastProbeOk);
            o.put("health_mode", healthMode);
            o.put("last_health_error", lastHealthError);
            o.put("last_ok_at", state.lastOkAt);
            o.put("fail_count", state.failCount);
            o.put("recoveries", state.recoveries);
            o.put("kills", state.kills);
            o.put("last_recovery_at", state.lastRecoveryAt);
            o.put("last_kill_at", state.lastKillAt);
            o.put("last_recovery_reason", state.lastRecoveryReason);
            o.put("state", state.recovering ? "recovering" : "normal");
            o.put("recovery_deadline", state.recoveryDeadline);
            o.put("recovery_target_pid", state.recoveryTargetPid);
            o.put("cooldown_until", state.cooldownUntil);
            o.put("last_error", lastError);
            o.put("probe_interval_ms", PROBE_INTERVAL_MS);
            o.put("fail_threshold", FAIL_THRESHOLD);
            o.put("recovery_cooldown_ms", RECOVERY_COOLDOWN_MS);
            o.put("recovery_grace_ms", RECOVERY_GRACE_MS);
            o.put("health_connect_timeout_ms", HEALTH_CONNECT_TIMEOUT_MS);
            o.put("health_read_timeout_ms", HEALTH_READ_TIMEOUT_MS);
            o.put("updated_at", System.currentTimeMillis());
            File dir = getFilesDir();
            if (!dir.isDirectory()) dir.mkdirs();
            File target = new File(dir, STATUS_FILE);
            File temp = new File(dir, STATUS_FILE + ".tmp");
            try (FileOutputStream out = new FileOutputStream(temp, false)) {
                out.write(o.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!temp.renameTo(target)) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
                //noinspection ResultOfMethodCallIgnored
                temp.renameTo(target);
            }
        } catch (Throwable ignored) {
        }
    }
}
