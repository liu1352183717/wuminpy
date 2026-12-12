package com.wumin.python.api;

/**
 * Python 执行能力契约（api 层，零实现）。
 *
 * <p>由 :python 提供实现（ScriptManager），:automation 等功能模块只依赖本接口，
 * 不再 import com.wumin.python.ScriptManager（见业务层边界门禁）。</p>
 */
public interface PythonExec {

    /** 执行脚本；返回本次运行的 id，失败返回 null。 */
    String runScript(String filePath, boolean isDebug);

    /** 停止指定运行；不可停止或无此运行时为空实现。 */
    void stopScript(String runId);
}
