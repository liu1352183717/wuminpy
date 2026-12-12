package com.wumin.logger;

/**
 * 日志转发接口。实现类可将日志推送到外部系统（如 VS Code 调试服务器）。
 * 由 :debug 模块注册具体实现。
 */
public interface LogForwarder {
    void sendLog(LogEntry entry);

    /** 发送崩溃日志 */
    void sendCrashLog(LogEntry entry);
}
