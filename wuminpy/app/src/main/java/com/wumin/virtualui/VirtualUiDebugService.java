package com.wumin.virtualui;

/** 虚拟屏模式（:ui_virtual 进程）的调试服务；公共逻辑全在 {@link UiDebugService}。 */
public final class VirtualUiDebugService extends UiDebugService {

    @Override
    protected UiDebugSessionManager.Mode createMode() {
        return new VirtualUiMode(getApplicationContext());
    }

    @Override
    protected int notificationId() {
        return 0x5758;
    }
}
