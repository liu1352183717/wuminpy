package com.wumin.virtualui;

/** 悬浮 Activity 模式（:ui_script 进程）的调试服务；公共逻辑全在 {@link UiDebugService}。 */
public final class FloatingUiDebugService extends UiDebugService {

    @Override
    protected UiDebugSessionManager.Mode createMode() {
        return new FloatingUiMode(getApplicationContext());
    }

    @Override
    protected int notificationId() {
        return 0x5759;
    }
}
