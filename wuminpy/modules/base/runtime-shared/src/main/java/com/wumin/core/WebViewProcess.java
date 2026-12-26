package com.wumin.core;

import android.app.Application;
import android.content.Context;
import android.os.Build;
import android.webkit.WebView;

/** WebView 的数据目录锁在进程退出前不会释放，即使已销毁全部 WebView。 */
public final class WebViewProcess {
    private WebViewProcess() {}

    /** 在 Application.attachBaseContext 中调用一次，早于 ContentProvider 和脚本初始化。 */
    public static void configure(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;

        String process = Application.getProcessName();
        // 主进程保留原来的 Cookie、站点存储和编辑器设置。
        if (!process.equals(context.getApplicationInfo().processName)) {
            WebView.setDataDirectorySuffix(process);
        }
    }
}
