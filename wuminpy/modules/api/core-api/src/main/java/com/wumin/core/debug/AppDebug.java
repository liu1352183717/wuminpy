package com.wumin.core.debug;

import android.content.Context;

/**
 * 主 App 进程内调试桥的跨模块契约。
 *
 * <p>MCP 工具（automation 模块）只通过本接口访问主 App 的界面与状态；实现由
 * app 模块提供，经 {@code AppServices} 注册。所有方法的返回值都是 JSON 字符串
 * （{@code {"ok":true,...}} 或 {@code {"ok":false,"error":"..."}}），与
 * {@code VirtualUiDebug} 保持一致的调用方式。</p>
 *
 * <p>调用方线程任意：实现负责把 View 操作切到主线程并设置超时。</p>
 */
public interface AppDebug {
    /** 当前宿主是否提供进程内调试桥。 */
    boolean isSupported(Context context);

    /**
     * 代理调试总开关变化通知：
     * 关闭时停止正在进行的录制/回放并释放窗口监听；开启时重新挂载监听。
     */
    void onDebugEnabledChanged(Context context, boolean enabled);

    /** 聚合状态：Activity 栈、配置、权限以及注册的 DebugStateProvider 片段。 */
    String state(Context context, String optionsJson) throws Exception;

    /** 当前主 App Activity 的进程内 View 树。 */
    String tree(Context context, String optionsJson) throws Exception;

    /** 主 App Activity 生命周期事件环 + 长轮询（since_seq / wait_ms / types / limit）。 */
    String events(Context context, String optionsJson) throws Exception;

    /** 通用 View 动作：click/long_click/set_text/clear_text/scroll/back。 */
    String action(Context context, String actionJson) throws Exception;

    /** 调用注册的 DebugActionProvider 语义动作。 */
    String callAction(Context context, String actionJson) throws Exception;

    /** 当前主 App 窗口截图（PixelCopy / view.draw，不依赖无障碍）。 */
    String screenshot(Context context, String optionsJson) throws Exception;
}
