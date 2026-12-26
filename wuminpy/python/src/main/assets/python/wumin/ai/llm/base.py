"""LLM 客户端统一基类与标准数据类型

所有 Provider 的 LLM 客户端都继承 BaseLLMClient，实现统一的 chat / chat_stream 接口。
上层 (ai_agent.py / task_processor.py) 通过 llm/__init__.py 的 get_llm() 工厂获取客户端，
无需关心底层 Provider 差异。
"""

import json
from typing import Optional, Callable


class StreamChunk:
    """流式输出的一个数据块"""

    def __init__(self, content: str = "", tool_calls: list = None,
                 finish_reason: str = "", error: str = ""):
        self.content = content
        self.tool_calls = tool_calls or []
        self.finish_reason = finish_reason  # "stop" | "tool_calls" | "error" | ""
        self.error = error

    def is_content(self) -> bool:
        return bool(self.content) and not self.error

    def is_tool_call(self) -> bool:
        return bool(self.tool_calls)

    def is_done(self) -> bool:
        return bool(self.finish_reason)

    def __repr__(self):
        if self.error:
            return f"<StreamChunk error={self.error}>"
        if self.tool_calls:
            names = [tc.get("function", {}).get("name", "?") for tc in self.tool_calls]
            return f"<StreamChunk tool_calls={names}>"
        if self.finish_reason:
            return f"<StreamChunk done reason={self.finish_reason}>"
        return f"<StreamChunk content={self.content[:30]!r}>"


class BaseLLMClient:
    """所有 LLM Provider 的基类"""

    def __init__(self, api_key: str, base_url: str, model: str, stream: bool = True):
        self.api_key = api_key
        self.base_url = base_url.rstrip("/")
        self.model = model
        self.stream = stream

    # ── 子类必须实现 ────────────────────────────────────────────

    def chat(self, messages: list, tools: list = None) -> dict:
        """非流式调用，返回标准响应 dict。

        返回格式:
            {"content": "…", "tool_calls": [{"id": "…", "type": "function",
              "function": {"name": "…", "arguments": "…"}}]}
        """
        raise NotImplementedError

    def chat_stream(self, messages: list, tools: list = None):
        """流式调用，yield StreamChunk，最后必定 yield 一个 done 块。

        用法:
            for chunk in client.chat_stream(messages, tools):
                if chunk.content: send_chunk(task_id, chunk.content)
                if chunk.is_done() and not chunk.tool_calls: ...
        """
        raise NotImplementedError

    # ── 可选覆写 ────────────────────────────────────────────────

    @property
    def supports_streaming(self) -> bool:
        return True

    @property
    def supports_tools(self) -> bool:
        return True

    @property
    def supports_vision(self) -> bool:
        """是否支持图片/多模态输入"""
        return False

    # ── 工具方法 ────────────────────────────────────────────────

    @staticmethod
    def _build_standard_response(content: str = None,
                                  tool_calls: list = None) -> dict:
        """构建标准响应格式"""
        resp = {}
        if content:
            resp["content"] = content
        if tool_calls:
            resp["tool_calls"] = tool_calls
        return resp

    def _check_api_key(self):
        if not self.api_key:
            raise ValueError("API Key 未配置，请在 AI 设置中填写")


def create_stream_adapter(provider_idx: int, config: dict):
    """兼容旧版 unified_client 的调用方式，返回 StreamAdapter。

    StreamAdapter 包装了新客户端的 chat_stream，对外暴露统一的
    chat_complete() 方法（保持向后兼容）。
    """
    from . import get_llm
    client = get_llm(config)
    return StreamAdapter(client, config)


class StreamAdapter:
    """旧版兼容层：把新架构包装成 UnifiedLLM.chat_complete() 的语义"""

    def __init__(self, client: BaseLLMClient, config: dict):
        self.client = client
        self.config = config

    def chat_complete(self, messages: list, tools: list = None):
        """保持与旧版 UnifiedLLM.chat_complete() 签名兼容。

        返回 LLMResponse 对象（带 .content / .tool_calls / .to_dict()）。
        """
        from .unified_client import LLMResponse

        try:
            raw = self.client.chat(messages, tools=tools)
            content = raw.get("content")
            tool_calls_raw = raw.get("tool_calls", [])

            class ToolCall:
                pass
            tcs = []
            for tc in tool_calls_raw:
                t = ToolCall()
                t.id = tc["id"]
                t.type = tc["type"]
                t.function = type("obj", (object,), {})()
                t.function.name = tc["function"]["name"]
                t.function.arguments = tc["function"]["arguments"]
                tcs.append(t)

            return LLMResponse(content=content, tool_calls=tcs)

        except Exception as e:
            return LLMResponse(content=f"❌ LLM 调用失败: {e}")
