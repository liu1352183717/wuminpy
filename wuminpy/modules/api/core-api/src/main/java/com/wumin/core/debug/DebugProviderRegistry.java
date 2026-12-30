package com.wumin.core.debug;

/**
 * 调试 provider 注册入口。app 模块实现并由 AppServices 暴露；
 * 任意功能模块在初始化时注册自己的状态/动作即可被 MCP 自动发现。
 */
public interface DebugProviderRegistry {
    void registerStateProvider(DebugStateProvider provider);

    void registerActionProvider(DebugActionProvider provider);

    void registerViewAdapter(DebugViewAdapter adapter);
}
