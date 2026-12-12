package com.wumin.plugin.sdk;
import com.wumin.plugin.sdk.PluginInfo;
import android.os.Bundle;

interface IPluginCallback {
    void sendEvent(in String eventType, in Bundle data);
    Bundle requestHostService(in String serviceName, in Bundle params);
    void onStatusChanged(int statusCode, String message);
    /** 插件日志上报：宿主写进统一日志面板，插件进程无需依赖宿主模块 */
    void log(in String tag, in String message, boolean isError);
}
