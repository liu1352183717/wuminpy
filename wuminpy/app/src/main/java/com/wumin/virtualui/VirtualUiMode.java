package com.wumin.virtualui;

import android.content.Context;

/**
 * 虚拟屏模式适配：launch = 立刻构造 VirtualUiSession 并启动 VirtualDisplay/Presentation；
 * 会话排队/draining/idle 全在 UiDebugSessionManager。
 */
final class VirtualUiMode implements UiDebugSessionManager.Mode {

    private final Context appContext;

    VirtualUiMode(Context context) {
        this.appContext = context.getApplicationContext();
    }

    @Override
    public String id() {
        return "virtual";
    }

    @Override
    public Context appContext() {
        return appContext;
    }

    @Override
    public void launch(UiDebugStartRequest req) {
        VirtualUiLog.record("启动虚拟屏会话 path=" + req.scriptPath + " debug=" + req.debug
                + " size=" + req.width + "x" + req.height + "@" + req.dpi);
        UiDebugSessionManager manager = UiDebugSessionManager.get();
        VirtualUiSession session = new VirtualUiSession(req);
        if (session.start()) {
            manager.hostReady(session);
        } else {
            String error = session.getLastError();
            manager.hostFailed(error == null || error.isEmpty() ? "启动虚拟屏会话失败" : error);
        }
    }

    @Override
    public void killOwnProcess(String reason) {
        VirtualUiLog.record("结束 :ui_virtual 进程（" + reason + "）");
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    @Override
    public boolean shouldKillWhenIdle() {
        return true;
    }
}
