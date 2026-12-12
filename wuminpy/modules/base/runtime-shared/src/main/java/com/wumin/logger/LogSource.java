package com.wumin.logger;

/**
 * 日志来源类型，用于区分不同进程/模块的日志。
 */
public enum LogSource {
    /** AI Agent 进程日志 */
    AI_AGENT("AI"),
    /** 脚本进程日志 */
    SCRIPT("脚本"),
    /** 插件进程日志 */
    PLUGIN("插件"),
    /** Native/C++ 层日志 */
    NATIVE("Native"),
    /** 系统/框架日志 */
    SYSTEM("系统"),
    /** 崩溃/异常日志 */
    CRASH("崩溃");

    private final String displayName;

    LogSource(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static LogSource fromString(String name) {
        for (LogSource s : values()) {
            if (s.name().equalsIgnoreCase(name)) return s;
        }
        return SYSTEM;
    }
}
