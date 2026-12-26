package com.wumin.core;

import android.content.Context;

/**
 * Python UI 调试宿主（宿主 App 独有）的跨模块契约。
 *
 * <p>有两种宿主模式：
 * <ul>
 *   <li>{@link #MODE_FLOAT}（默认，交互主入口）：对话框主题的悬浮 Activity（真 Activity token），
 *       原生弹窗、输入法、权限、Activity API 正常，可拖动/缩放；</li>
 *   <li>{@link #MODE_VIRTUAL}：应用内 VirtualDisplay（1080x1920@420）上的 Presentation +
 *       系统悬浮预览，固定分辨率、离屏；为以后 ADB/Shizuku 后端预留。</li>
 * </ul>
 * 编辑器（codeeditor）与 MCP 工具（automation）通过本接口进入，实现在 app 模块
 * （host-only，不进独立 APK 模板）。调用方线程任意。</p>
 *
 * <p>返回值统一是 JSON 字符串：{@code {"ok":true,...}} 或 {@code {"ok":false,"error":"..."}}。
 * 具体命令语义见 docs/virtual-ui-debug.md。</p>
 */
public interface VirtualUiDebug {

    String MODE_FLOAT = "float";
    String MODE_VIRTUAL = "virtual";

    /** 当前宿主是否提供 UI 调试。 */
    boolean isSupported(Context context);

    /** 是否已有调试会话在运行（任一模式）。 */
    boolean isRunning(Context context);

    /**
     * 运行（或重启运行）一个 .ui.py 脚本。
     *
     * @param scriptPath 脚本绝对路径
     * @param debug      Python 调试标志（与普通运行的 is_debug 相同语义）
     * @param mode       {@link #MODE_FLOAT} 或 {@link #MODE_VIRTUAL}
     */
    String start(Context context, String scriptPath, boolean debug, String mode) throws Exception;

    /**
     * 扩展启动：virtual 模式可自定义宽高/DPI（传 0 用默认 1080x1920@420）；float 模式忽略。
     * 默认实现忽略这些参数，兼容旧后端。
     */
    default String start(Context context, String scriptPath, boolean debug, String mode,
                         int width, int height, int dpi) throws Exception {
        return start(context, scriptPath, debug, mode);
    }

    /** 兼容旧调用：默认走悬浮 Activity（交互主入口）。 */
    default String start(Context context, String scriptPath, boolean debug) throws Exception {
        return start(context, scriptPath, debug, MODE_FLOAT);
    }

    /** 停止当前会话（任一模式）。 */
    String stop(Context context) throws Exception;

    /** 查询当前会话状态（session.mode 区分 float / virtual）。 */
    String status(Context context) throws Exception;

    /**
     * 执行一条调试协议命令（与 127.0.0.1 调试 socket 同一套语法）：
     * {@code tree [depth]}、{@code text <target>}、{@code click <target>}、{@code tap <x> <y>}、
     * {@code settext <target> <text>}、{@code resize <target> <w> <h>}、{@code capture}、
     * {@code back}、{@code logs [n]}、{@code help} 等。
     */
    String command(Context context, String command) throws Exception;
}
