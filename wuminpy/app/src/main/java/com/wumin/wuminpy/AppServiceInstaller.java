package com.wumin.wuminpy;

import com.wumin.ai.AIAgentTaskPusher;
import com.wumin.ai.AINavigationImpl;
import com.wumin.ai.api.AINavigation;
import com.wumin.ai.api.AITaskPusher;
import com.wumin.codeeditor.CoderNavigationImpl;
import com.wumin.core.AIAgentRuntime;
import com.wumin.core.AppServices;
import com.wumin.core.CoderNavigation;
import com.wumin.core.plugin.IHostServiceProvider;
import com.wumin.core.plugin.IPluginManager;
import com.wumin.core.PythonNavigation;
import com.wumin.core.ProcessInfo;
import com.wumin.core.ScriptRuntime;
import com.wumin.core.ShizukuBridge;
import com.wumin.core.ApkBuildNavigation;
import com.wumin.core.MediaProjectionBridge;
import com.wumin.core.TerminalNavigation;
import com.wumin.core.VirtualUiDebug;
import com.wumin.core.debug.AppDebug;
import com.wumin.core.debug.DebugProviderRegistry;
import com.wumin.merminal.TerminalNavigationImpl;
import com.wumin.wuminpy.apkbuilder.ApkBuildNavigationImpl;
import com.wumin.wuminpy.capture.MediaProjectionBridgeImpl;
import com.wumin.virtualui.UiDebugManager;
import com.wumin.python.api.PythonExec;
import com.wumin.python.PythonNavigationImpl;
import com.wumin.python.ScriptManager;
import com.wumin.shizuku.ShizukuBridgeImpl;
import com.wumin.wuminpy.debug.AppDebugHub;
import com.wumin.wuminpy.plugin.PluginManager;

import android.content.Context;
import android.os.Bundle;

/**
 * 宿主服务的显式组合根：按组注册，固定初始化顺序。
 * 外部仍只通过 FeatureBootstrap.init() 进入，避免各处分散 init()。
 */
final class AppServiceInstaller {
    private AppServiceInstaller() {
    }

    static void install(Context context) {
        installNavigationServices();
        installRuntimeServices(context);
        installPluginServices(context);
    }

    private static void installNavigationServices() {
        AppServices.register(AINavigation.class, new AINavigationImpl());
        AppServices.register(AITaskPusher.class, new AIAgentTaskPusher());
        AppServices.register(TerminalNavigation.class, new TerminalNavigationImpl());
        AppServices.register(ApkBuildNavigation.class, new ApkBuildNavigationImpl());
        AppServices.register(PythonNavigation.class, new PythonNavigationImpl());
        AppServices.register(VirtualUiDebug.class, new UiDebugManager());
    }

    private static void installRuntimeServices(Context context) {
        ScriptManager scriptManager = ScriptManager.getInstance();
        AppServices.register(ScriptRuntime.class, scriptManager);
        AppServices.register(AIAgentRuntime.class, scriptManager);
        AppServices.register(PythonExec.class, scriptManager);

        CoderNavigationImpl coderNavigation = new CoderNavigationImpl();
        coderNavigation.init(context);
        AppServices.register(CoderNavigation.class, coderNavigation);

        scriptManager.init(context);

        AppServices.register(ShizukuBridge.class, new ShizukuBridgeImpl(context));
        AppServices.register(MediaProjectionBridge.class, new MediaProjectionBridgeImpl());
        if (!ProcessInfo.isScriptProcess()) {
            AppDebugHub debugHub = new AppDebugHub(context);
            AppServices.register(AppDebug.class, debugHub);
            AppServices.register(DebugProviderRegistry.class, debugHub);
        }
    }

    private static void installPluginServices(Context context) {
        // PluginManager only runs in the main process.
        PluginManager.sIsMainProcess = true;
        PluginManager pluginManager = PluginManager.getInstance();
        pluginManager.init(context);
        AppServices.register(IPluginManager.class, pluginManager);

        pluginManager.registerHostServiceProvider("get_app_version", new IHostServiceProvider() {
            @Override
            public Bundle handleService(String serviceName, Bundle params) {
                Bundle result = new Bundle();
                try {
                    String version = context.getPackageManager()
                            .getPackageInfo(context.getPackageName(), 0).versionName;
                    result.putString("version", version);
                } catch (Exception e) {
                    result.putString("error", e.getMessage());
                }
                return result;
            }
        });
    }
}
