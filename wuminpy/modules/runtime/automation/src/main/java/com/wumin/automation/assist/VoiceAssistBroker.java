package com.wumin.automation.assist;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;

import com.wumin.logger.AppLog;

import android.app.role.RoleManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.voice.VoiceInteractionService;

/**
 * WuminPy 作为系统默认语音助手时，通过 VoiceInteractionSession 读取前台应用 AssistStructure。
 *
 * <p>Android 源码行为（API 29 / API 36 一致）：VoiceInteractionService.showSession(args, SHOW_WITH_ASSIST)
 * 会向系统请求辅助数据；只有当前默认助手（或正在被系统绑定的助手服务）才能成功拿到。
 * 每次请求用 requestId 关联，串行执行并设超时；不会显示空白的 Session 窗口。</p>
 */
public final class VoiceAssistBroker {
    private static final String TAG = "VoiceAssist";
    static final String ARG_REQUEST_ID = "wumin_assist_request_id";
    static final String ARG_MAX_NODES = "wumin_assist_max_nodes";
    static final String ARG_REDACT = "wumin_assist_redact";

    public static final int DEFAULT_TIMEOUT_MS = 8000;
    public static final int MAX_TIMEOUT_MS = 30000;
    public static final String ERROR_NOT_READY = "assistant_not_ready";
    public static final String ERROR_BUSY = "busy";
    public static final String ERROR_TIMEOUT = "timeout";
    public static final String ERROR_SESSION = "session_closed";
    public static final String ERROR_STRUCTURE = "assist_structure_unavailable";

    private static final ReentrantLock REQUEST_LOCK = new ReentrantLock(true);
    private static final AtomicLong NEXT_ID = new AtomicLong();

    private static volatile VoiceInteractionService sService;
    private static volatile Pending sPending;

    private VoiceAssistBroker() {
    }

    /** 由 WuminVoiceInteractionService.onReady() 调用。 */
    public static void attach(VoiceInteractionService service) {
        sService = service;
        AppLog.i(TAG, "VoiceInteractionService attached");
    }

    /** 由 onShutdown()/onDestroy() 调用；同时让正在等待的请求立即失败而不是等超时。 */
    public static void detach(VoiceInteractionService service) {
        if (sService == service) {
            sService = null;
            completePendingError(ERROR_SESSION, "默认语音助手服务已断开");
            AppLog.i(TAG, "VoiceInteractionService detached");
        }
    }

    public static boolean isServiceReady() {
        return sService != null;
    }

    public static boolean isActiveAssistant(Context context) {
        if (context == null) return false;
        try {
            return VoiceInteractionService.isActiveService(context,
                    new ComponentName(context.getApplicationContext(), WuminVoiceInteractionService.class));
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 打开把本应用设为默认助手的系统入口。Android 10+ 优先用 RoleManager；
     * 厂商裁剪了该入口时回退到系统语音输入设置。
     */
    public static Intent createEnableAssistantIntent(Context context) {
        // MIUI 的 PermissionController 对 ROLE_ASSISTANT 返回 "Role is not requestable"，
        // 直接用系统语音输入设置页选择默认助手（wumin_VIS 原先使用的入口）。
        String manufacturer = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(java.util.Locale.ROOT);
        if (manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco")) {
            return new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                RoleManager rm = context.getSystemService(RoleManager.class);
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                    return rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT);
                }
            } catch (Throwable t) {
                AppLog.w(TAG, "createRequestRoleIntent unavailable", t);
            }
        }
        return new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS);
    }

    public static JSONObject requestDocument(Context context, int maxNodes, boolean redactSensitive, long timeoutMs) {
        long timeout = Math.max(1000L, Math.min(timeoutMs <= 0 ? DEFAULT_TIMEOUT_MS : timeoutMs, MAX_TIMEOUT_MS));
        long started = SystemClock.uptimeMillis();
        String requestId = "wa-" + NEXT_ID.incrementAndGet();
        try {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                return error(ERROR_BUSY, "不能在主线程同步等待 Assist 数据，请从 MCP/后台工作线程调用", started);
            }
            if (!REQUEST_LOCK.tryLock(timeout, TimeUnit.MILLISECONDS)) {
                return error(ERROR_BUSY, "另一个 Assist 请求仍在进行", started);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return error("interrupted", "请求被中断", started);
        }
        Pending pending = null;
        try {
            VoiceInteractionService service = sService;
            if (service == null) {
                return error(ERROR_NOT_READY,
                        isActiveAssistant(context) ? "默认语音助手已选中但服务尚未就绪，请稍后重试"
                                : "WuminPy 尚未被设为默认语音助手，请先在 更多设置 → 界面助手 中启用",
                        started);
            }
            pending = new Pending(requestId);
            sPending = pending;
            Bundle args = new Bundle();
            args.putString(ARG_REQUEST_ID, requestId);
            args.putInt(ARG_MAX_NODES, maxNodes <= 0 ? AssistTreeDumper.DEFAULT_MAX_NODES
                    : Math.min(maxNodes, AssistTreeDumper.MAX_NODES_CAP));
            args.putBoolean(ARG_REDACT, redactSensitive);
            try {
                // 只需要辅助数据，不请求截图；8/SHOW_SOURCE_APPLICATION 是 onShow 的来源标记，不由调用方伪造。
                service.showSession(args, android.service.voice.VoiceInteractionSession.SHOW_WITH_ASSIST);
            } catch (Throwable t) {
                AppLog.w(TAG, "showSession failed", t);
                return error("show_session_failed", String.valueOf(t.getMessage()), started);
            }
            long remaining = timeout - (SystemClock.uptimeMillis() - started);
            if (remaining <= 0 || !pending.done.await(remaining, TimeUnit.MILLISECONDS)) {
                return error(ERROR_TIMEOUT,
                        "等待 Assist 数据超时；目标应用可能关闭了 assist、使用了 FLAG_SECURE，或系统尚未完成会话绑定",
                        started);
            }
            return pending.result != null ? pending.result : error(ERROR_SESSION, "未收到 Assist 数据", started);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return error("interrupted", "等待 Assist 数据时被中断", started);
        } catch (Throwable t) {
            AppLog.w(TAG, "requestDocument failed", t);
            return error("internal_error", String.valueOf(t.getMessage()), started);
        } finally {
            if (pending != null && sPending == pending) sPending = null;
            REQUEST_LOCK.unlock();
        }
    }

    static int requestMaxNodes(Bundle args) {
        return args == null ? AssistTreeDumper.DEFAULT_MAX_NODES
                : Math.min(Math.max(1, args.getInt(ARG_MAX_NODES, AssistTreeDumper.DEFAULT_MAX_NODES)),
                AssistTreeDumper.MAX_NODES_CAP);
    }

    static boolean requestRedact(Bundle args) {
        return args == null || args.getBoolean(ARG_REDACT, true);
    }

    static String requestId(Bundle args) {
        return args == null ? null : args.getString(ARG_REQUEST_ID);
    }

    static void deliverSuccess(String requestId, JSONObject document) {
        Pending p = sPending;
        if (p == null || requestId == null || !p.id.equals(requestId)) return;
        try {
            document.put("ok", true);
            document.put("source", "assist");
            document.put("requestId", requestId);
        } catch (Throwable ignored) {
        }
        p.complete(document);
    }

    static void deliverError(String requestId, String code, String message) {
        Pending p = sPending;
        if (p == null || requestId == null || !p.id.equals(requestId)) return;
        p.complete(error(code, message, p.started));
    }

    private static void completePendingError(String code, String message) {
        Pending p = sPending;
        if (p != null) p.complete(error(code, message, p.started));
    }

    private static JSONObject error(String code, String message, long started) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("source", "assist");
            o.put("error", code);
            o.put("message", message == null ? "" : message);
            o.put("elapsed_ms", SystemClock.uptimeMillis() - started);
        } catch (Throwable ignored) {
        }
        return o;
    }

    private static final class Pending {
        final String id;
        final long started = SystemClock.uptimeMillis();
        final CountDownLatch done = new CountDownLatch(1);
        volatile JSONObject result;

        Pending(String id) {
            this.id = id;
        }

        void complete(JSONObject value) {
            synchronized (this) {
                if (result != null) return;
                result = value;
            }
            done.countDown();
        }
    }
}
