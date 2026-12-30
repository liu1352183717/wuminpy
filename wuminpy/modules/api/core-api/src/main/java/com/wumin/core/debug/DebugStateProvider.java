package com.wumin.core.debug;

import java.util.Map;

import android.content.Context;

/**
 * 向 {@code app_state} 贡献一个状态片段。新功能需要被全 App 感知时实现本接口
 * 并注册到 {@link DebugProviderRegistry}，不需要修改 MCP 工具或工具清单。
 */
public interface DebugStateProvider {
    /** app_state 结果里的字段名，例如 app/config/permissions/theme。 */
    String section();

    /** 返回可 JSON 序列化的 Map（允许 null、基本类型、String、Map、List）。 */
    Map<String, Object> snapshot(Context context) throws Exception;
}
