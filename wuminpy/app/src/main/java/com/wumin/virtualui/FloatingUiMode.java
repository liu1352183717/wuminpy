package com.wumin.virtualui;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import com.wumin.ui.PythonUIActivity;

import java.util.UUID;

/**
 * 悬浮 Activity 模式适配：launch = 经对话框主题的 FloatingPythonUiActivity 起脚本并等它出现，
 * 然后构造 FloatingUiHost 并 hostReady。会话排队/draining/idle 全在 UiDebugSessionManager。
 */
final class FloatingUiMode implements UiDebugSessionManager.Mode {

    private static final String ACTIVITY_CLASS = "com.wumin.virtualui.FloatingPythonUiActivity";
    private final Context appContext;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int pollToken;

    FloatingUiMode(Context context) {
        this.appContext = context.getApplicationContext();
    }

    @Override
    public String id() {
        return "float";
    }

    @Override
    public Context appContext() {
        return appContext;
    }

    @Override
    public void launch(final UiDebugStartRequest req) {
        final String scriptId = "flt_" + UUID.randomUUID().toString().replace("-", "");
        Intent intent = new Intent();
        intent.setClassName(appContext.getPackageName(), ACTIVITY_CLASS);
        // 只要 NEW_TASK（Service 起 Activity 必需），不要 MULTIPLE_TASK：并入 App 已有任务栈、
        // 盖在编辑器上，而不是另开任务把编辑器藏起来。
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra("script_path", req.scriptPath);
        intent.putExtra("script_id", scriptId);
        intent.putExtra("is_debug", req.debug);
        // 调试宿主接管 destroy 清理时限（见 PythonUIActivity.EXTRA_DEBUG_MANAGED_DESTROY）：
        // 底层不再在 500ms/3000ms 自己强杀脚本，由 UiDebugSessionManager 的统一时限决定。
        intent.putExtra(PythonUIActivity.EXTRA_DEBUG_MANAGED_DESTROY, true);
        try {
            appContext.startActivity(intent);
            VirtualUiLog.record("悬浮 Activity 启动请求 scriptId=" + scriptId + " path=" + req.scriptPath);
        } catch (Throwable t) {
            fail("启动悬浮 Activity 失败: " + t, t);
            return;
        }
        final int token = ++pollToken;
        poll(req, scriptId, token, 0);
    }

    private void fail(String error, Throwable t) {
        if (t != null) {
            VirtualUiLog.error(error, t);
        } else {
            VirtualUiLog.warn(error);
        }
        UiDebugSessionManager.get().hostFailed(error);
    }

    private void poll(final UiDebugStartRequest req, final String scriptId, final int token,
                      final int attempt) {
        if (token != pollToken) {
            return;
        }
        PythonUIActivity activity = PythonUIActivity.getActivityForScript(scriptId);
        if (activity != null) {
            if (activity.isFinishing() || activity.isDestroyed()) {
                String err = activity.getLastScriptError();
                if (err == null) {
                    err = "悬浮 Activity 启动后立即结束（脚本没有保持界面）";
                }
                fail(err, null);
                return;
            }
            FloatingUiHost host = new FloatingUiHost(activity, req, scriptId);
            if (!host.attach()) {
                String err = host.getLastError();
                fail(err == null ? "挂载悬浮 Activity 宿主失败" : err, null);
                return;
            }
            UiDebugSessionManager.get().hostReady(host);
            return;
        }
        if (attempt >= 100) {
            fail("等待悬浮 Activity 启动超时", null);
            return;
        }
        main.postDelayed(() -> poll(req, scriptId, token, attempt + 1), 80);
    }

    @Override
    public void killOwnProcess(String reason) {
        VirtualUiLog.record("结束 :ui_script 进程（" + reason + "）");
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    @Override
    public boolean shouldKillWhenIdle() {
        return PythonUIActivity.getActiveActivityCount() == 0;
    }
}
