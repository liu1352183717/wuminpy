package com.wumin.wuminpy.ui.aitools;

import org.json.JSONObject;

/** A single AI tool displayed in the management panel. */
class AIToolItem {
    // ── 基本字段 ──────────────────────────────────────────
    final String key;           // SharedPreferences toggle key (内置) 或 "__user__"
    final String name;          // 显示名（中文或英文）
    final String functionName;  // API 函数名
    final String description;
    final String category;      // "代码", "执行", "自动化", "设备", "版本控制", "系统", "我的"
    final int iconRes;          // drawable resource (内置) 或 0 (用户)
    final String source;        // "builtin" 或 "user"

    // ── 用户自建工具专用 ──────────────────────────────────
    String filePath;            // JSON 文件路径（用户工具）
    String executorType;        // "python" | "java_bridge" | "java_static"
    String executorMethod;      // 执行器方法名
    JSONObject parametersSchema;// 完整 parameters JSON Schema

    // ── 内置工具构造器 ────────────────────────────────────
    AIToolItem(String key, String name, String functionName, String description,
               String category, int iconRes) {
        this.key = key;
        this.name = name;
        this.functionName = functionName;
        this.description = description;
        this.category = category;
        this.iconRes = iconRes;
        this.source = "builtin";
    }

    // ── 用户工具构造器 ────────────────────────────────────
    AIToolItem(String name, String functionName, String description,
               String executorType, String executorMethod,
               JSONObject parametersSchema, String filePath) {
        this.key = "__user__";
        this.name = name;
        this.functionName = functionName;
        this.description = description;
        this.category = "我的";
        this.iconRes = 0; // 动态分配
        this.source = "user";
        this.executorType = executorType;
        this.executorMethod = executorMethod;
        this.parametersSchema = parametersSchema;
        this.filePath = filePath;
    }
}
