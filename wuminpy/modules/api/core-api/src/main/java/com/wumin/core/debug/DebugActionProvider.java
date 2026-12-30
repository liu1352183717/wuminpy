package com.wumin.core.debug;

import java.util.Map;

import android.content.Context;

/**
 * 向 {@code app_action} 注册一组语义动作。标准界面操作直接用通用
 * {@code app_ui_action}；只有复合动作或非 View 能力才需要实现本接口。
 */
public interface DebugActionProvider {
    /** 动作命名空间，例如 accessibility；用于错误提示和状态列举。 */
    String namespace();

    /** 是否处理完整的动作名（例如 accessibility.set / accessibility.toggle）。 */
    boolean handles(String action);

    /** 执行动作并返回可 JSON 序列化的结果；建议包含 ok 字段。 */
    Map<String, Object> handle(Context context, String action,
                               Map<String, Object> args) throws Exception;
}
