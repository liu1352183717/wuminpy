package com.wumin.python.api;

/**
 * Python 执行能力契约（api 层，零实现）。
 *
 * <p>由 :python 提供实现（ScriptManager），:automation 等功能模块只依赖本接口，
 * 不再 import com.wumin.python.ScriptManager（见业务层边界门禁）。</p>
 */
public interface PythonExec {

    /** 任务类型：用户手动运行（可排队，120s 超时）。 */
    String TYPE_USER = "user";
    /** 任务类型：MCP 工具调用（不排队，池满立刻 BUSY）。 */
    String TYPE_MCP = "mcp";
    /** 任务类型：AI 工具调用（不排队）。 */
    String TYPE_AI = "ai";
    /** 任务类型：触发器定时运行（不排队，可被丢弃）。 */
    String TYPE_TRIGGER = "trigger";
    /** 任务类型：批量任务（可排队，60s 超时，优先级最低）。 */
    String TYPE_BATCH = "batch";
    /** 任务类型：MCP 常驻会话（走保留槽 :script_6，不参与排队）。 */
    String TYPE_SESSION = "session";

    /** 执行脚本；返回本次运行的 id，失败返回 null。 */
    String runScript(String filePath, boolean isDebug);

    /**
     * 执行脚本，并指定任务类型（决定排队策略与优先级）。
     * 返回本次运行的 id；任务被拒绝（池满/队列满/重复）时返回 null。
     */
    default String runScript(String filePath, boolean isDebug, String taskType) {
        return runScript(filePath, isDebug);
    }

    /** 启动 MCP 常驻会话脚本（走保留槽 :script_6）。 */
    default String runSessionScript(String filePath, boolean isDebug) {
        return runScript(filePath, isDebug, TYPE_SESSION);
    }

    /** 停止指定运行；不可停止或无此运行时为空实现。 */
    void stopScript(String runId);
}
