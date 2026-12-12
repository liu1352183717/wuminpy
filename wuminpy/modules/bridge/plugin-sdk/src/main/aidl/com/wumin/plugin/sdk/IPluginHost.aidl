package com.wumin.plugin.sdk;
import com.wumin.plugin.sdk.PluginInfo;
import com.wumin.plugin.sdk.IPluginCallback;
import android.os.Bundle;

interface IPluginHost {
    void onActivate(in Bundle config);
    void onDeactivate();
    Bundle call(in String method, in Bundle params);
    void onEvent(in String eventType, in Bundle data);
    PluginInfo getPluginInfo();
}
