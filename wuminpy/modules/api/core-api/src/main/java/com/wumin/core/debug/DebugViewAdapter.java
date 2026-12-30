package com.wumin.core.debug;

import java.util.Map;

import android.view.View;

/**
 * 非标准 View（WebView / Compose / 自绘画布等）的节点适配器。
 *
 * <p>标准 Android View 由通用 View 树自动描述；需要额外元数据的控件类型实现一次本接口，
 * 返回的字段会挂在 app_ui_tree 对应节点的 meta 下。同一类型的所有页面自动复用。</p>
 */
public interface DebugViewAdapter {
    boolean supports(View view);

    /** 返回可 JSON 序列化的额外节点字段（合并到节点的 meta）。 */
    Map<String, Object> describe(View view) throws Exception;
}
