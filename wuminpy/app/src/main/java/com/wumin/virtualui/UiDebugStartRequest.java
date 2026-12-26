package com.wumin.virtualui;

import android.content.Context;

/** 一次 UI 调试启动请求（两种宿主共用）：脚本 + 可选虚拟屏分辨率/DPI。 */
final class UiDebugStartRequest {

    final Context appContext;
    final String scriptPath;
    final boolean debug;
    final String requestId;
    final int width;
    final int height;
    final int dpi;

    UiDebugStartRequest(Context appContext, String scriptPath, boolean debug, String requestId,
                        int width, int height, int dpi) {
        this.appContext = appContext.getApplicationContext();
        this.scriptPath = scriptPath;
        this.debug = debug;
        this.requestId = requestId == null ? "" : requestId;
        this.width = width;
        this.height = height;
        this.dpi = dpi;
    }
}
