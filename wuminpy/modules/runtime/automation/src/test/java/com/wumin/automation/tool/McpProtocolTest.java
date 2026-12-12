package com.wumin.automation.tool;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * MCP 协议层的纯函数测试：错误响应构造与工具结果包装。
 *
 * 这些是 MCP 客户端唯一能看到的形状（jsonrpc 版本、id 回填、error 结构、
 * content 数组、isError 标志）。形状错了客户端会直接报解析失败，
 * 但服务端不会崩 —— 所以必须有测试兜住。
 */
public class McpProtocolTest {

    // ---------- rpcError / rpcFailure ----------

    @Test
    public void rpcErrorCarriesCodeAndMessage() throws Exception {
        JSONObject e = McpProtocol.rpcError(-32601, "unknown method: x");
        assertEquals(-32601, e.getInt("code"));
        assertEquals("unknown method: x", e.getString("message"));
    }

    @Test
    public void rpcFailureFillsEnvelope() throws Exception {
        JSONObject r = McpProtocol.rpcFailure(7, -32602, "bad params");
        assertEquals("2.0", r.getString("jsonrpc"));
        assertEquals(7, r.get("id"));                 // id 原样回填（可能是字符串）
        JSONObject err = r.getJSONObject("error");
        assertEquals(-32602, err.getInt("code"));
        assertEquals("bad params", err.getString("message"));
    }

    @Test
    public void rpcFailureOmitsIdWhenNull() throws Exception {
        // 解析不了 id 的请求，响应里不能写 "id": null（JSON-RPC 要求省略）
        JSONObject r = McpProtocol.rpcFailure(null, -32700, "parse error");
        assertFalse("id 为 null 时不应写入", r.has("id"));
    }

    // ---------- toContent ----------

    @Test
    public void toContentWrapsPlainResult() throws Exception {
        JSONObject out = new JSONObject().put("ok", true).put("value", 42);
        JSONObject wrapped = McpProtocol.toContent(out);

        assertFalse("ok=true 时 isError 应为 false", wrapped.getBoolean("isError"));
        JSONArray content = wrapped.getJSONArray("content");
        assertEquals(1, content.length());
        assertEquals("text", content.getJSONObject(0).getString("type"));
        assertTrue("文本内容应包含原始字段",
                content.getJSONObject(0).getString("text").contains("\"value\":42"));
    }

    @Test
    public void toContentMarksErrorWhenOkFalse() throws Exception {
        JSONObject out = new JSONObject().put("ok", false).put("error", "boom");
        assertTrue(McpProtocol.toContent(out).getBoolean("isError"));
    }

    @Test
    public void toContentDefaultsToNotError() throws Exception {
        // 没有 ok 字段时按成功处理（很多工具只返回数据不返回 ok）
        JSONObject out = new JSONObject().put("count", 3);
        assertFalse(McpProtocol.toContent(out).getBoolean("isError"));
    }

    @Test
    public void toContentSplitsImageIntoOwnPart() throws Exception {
        JSONObject out = new JSONObject()
                .put("ok", true)
                .put("imageBase64", "iVBORw0KGgo=")
                .put("mimeType", "image/jpeg");
        JSONObject wrapped = McpProtocol.toContent(out);
        JSONArray content = wrapped.getJSONArray("content");

        assertEquals("图片应单独成 part，加文本共 2 个", 2, content.length());
        JSONObject img = content.getJSONObject(0);
        assertEquals("image", img.getString("type"));
        assertEquals("iVBORw0KGgo=", img.getString("data"));
        assertEquals("image/jpeg", img.getString("mimeType"));

        // 文本 part 不应再带 base64，否则体积翻倍
        String text = content.getJSONObject(1).getString("text");
        assertFalse("文本 part 应移除 imageBase64", text.contains("imageBase64"));
    }

    @Test
    public void toContentUsesDefaultMimeType() throws Exception {
        JSONObject out = new JSONObject().put("ok", true).put("imageBase64", "AAA=");
        assertEquals("image/png",
                McpProtocol.toContent(out).getJSONArray("content")
                        .getJSONObject(0).getString("mimeType"));
    }
}
