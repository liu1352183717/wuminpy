package com.wumin.automation.tool;

import org.json.JSONObject;

import android.content.Context;

/**
 * 一个 MCP 工具的元数据与执行入口。
 * schema() 与 execute() 放在一起，新增工具只需实现本接口并在
 * AgentToolRegistry 的 static 块注册。
 */
public interface AgentTool {
    String name();

    JSONObject schema() throws Exception;

    JSONObject execute(Context context, JSONObject args) throws Exception;
}
