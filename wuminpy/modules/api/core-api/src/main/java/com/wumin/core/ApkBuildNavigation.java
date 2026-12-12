package com.wumin.core;

import android.content.Context;

/**
 * 打开「打包 APK」页面的跨模块入口。
 *
 * <p>编辑器在 `codeeditor` 模块，打包页 `BuildApkActivity` 在 app 模块，
 * 两个方向不能直接依赖。跨模块调用统一走这里（与 {@link TerminalNavigation} 同一套做法）：
 * 接口放 core-api，实现在 app 模块，启动时由 `AppServiceInstaller` 注册。</p>
 */
public interface ApkBuildNavigation {

    /**
     * 打开打包页。
     *
     * @param scriptPath  要打包的单个脚本；为 null 时用 projectPath
     * @param projectPath 要打包的工程目录；为 null 时用 scriptPath
     */
    void open(Context context, String scriptPath, String projectPath);
}
