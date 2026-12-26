"""LLM 提供商工厂模块

统一入口，上层代码通过 get_llm() / call_llm() 调用，无需关心底层 Provider。

路由优先级:
  1. provider_index 查 _PROVIDER_MAP（精确匹配）
  2. api_type 查 _API_TYPE_MAP（协议匹配，支持未预设的 provider）
  3. 回退到 OpenAICompatClient

新增 AI 提供商：
  - 同协议（openai_compat）：只需在 Java 端 AIConfigActivity.PROVIDERS 添加条目
  - 新协议：在 llm/ 下新增 Client 类，调用 register_handler(api_type, client_cls) 注册
"""

from .base import BaseLLMClient, StreamChunk, StreamAdapter, create_stream_adapter
from .openai_compat import OpenAICompatClient
from .anthropic_client import AnthropicClient
from .gemini_client import GeminiClient

# Provider 索引 → 客户端类 映射（与 AIConfigActivity.PROVIDERS 索引保持一致）
# 必须与 Java AIConfigActivity.PROVIDERS 数组索引严格对齐
_PROVIDER_MAP = {
    0: OpenAICompatClient,   # OpenAI
    1: AnthropicClient,      # Anthropic (Claude)
    2: OpenAICompatClient,   # DeepSeek
    3: GeminiClient,         # Google Gemini
    4: OpenAICompatClient,   # Grok (xAI)
    5: OpenAICompatClient,   # Groq
    6: OpenAICompatClient,   # SiliconFlow
    7: OpenAICompatClient,   # Ollama (本地)
    8: OpenAICompatClient,   # 自定义 (OpenAI 兼容)
}

# api_type → 客户端类 映射（协议级路由，用于 provider_index 未匹配时的回退）
_API_TYPE_MAP = {
    "openai_compat": OpenAICompatClient,
    "anthropic":     AnthropicClient,
    "google":        GeminiClient,
}


def register_handler(api_type: str, client_cls):
    """注册新的 API 协议处理器。

    用法:
        from .my_provider import MyProviderClient
        register_handler("my_api_type", MyProviderClient)
    """
    _API_TYPE_MAP[api_type] = client_cls


def get_llm(config: dict) -> BaseLLMClient:
    """根据配置返回对应的 LLM 客户端实例

    路由顺序: provider_index → api_type → 回退 OpenAICompatClient

    Args:
        config: 包含 provider_index, api_type, api_key, base_url, model_name, stream 的字典

    Returns:
        BaseLLMClient 子类实例
    """
    provider_idx = int(config.get("provider_index", 0))
    api_type = config.get("api_type", "openai_compat")
    api_key = config.get("api_key", "")
    base_url = config.get("base_url", "")
    model = config.get("model_name", "")
    stream = config.get("stream", True)

    # 1. 精确索引匹配
    client_cls = _PROVIDER_MAP.get(provider_idx)
    if client_cls is None:
        # 2. api_type 协议匹配（支持未预设索引的新 provider）
        client_cls = _API_TYPE_MAP.get(api_type)
    if client_cls is None:
        # 3. 最终回退
        client_cls = OpenAICompatClient

    return client_cls(api_key, base_url, model, stream)


def call_llm(provider_idx: int, api_key: str, messages: list,
             tools: list = None, stream: bool = True,
             stream_callback=None, base_url: str = "",
             model_name: str = "") -> dict:
    """快捷调用 LLM

    自动处理流式/非流式，返回统一格式的响应 dict:
        {"content": "…", "tool_calls": […]}

    Args:
        provider_idx: Provider 索引
        api_key: API 密钥
        messages: 消息列表 (OpenAI 格式)
        tools: 工具定义列表
        stream: 是否使用流式
        stream_callback: 流式回调, 每次有内容块时调用 callback(chunk_text)
        base_url: 接口地址（为空时使用各 Provider 默认）
        model_name: 模型名称（为空时使用各 Provider 默认）

    Returns:
        统一格式响应 dict
    """
    config = {
        "provider_index": provider_idx,
        "api_key": api_key,
        "base_url": base_url,
        "model_name": model_name,
        "stream": stream,
    }
    client = get_llm(config)

    if stream and client.supports_streaming and stream_callback:
        content_parts = []
        final_tool_calls = []

        for chunk in client.chat_stream(messages, tools=tools):
            if chunk.error:
                return {"content": f"❌ {chunk.error}", "tool_calls": []}
            if chunk.content:
                content_parts.append(chunk.content)
                stream_callback(chunk.content)
            if chunk.tool_calls:
                final_tool_calls = chunk.tool_calls
            if chunk.is_done():
                break

        full_content = "".join(content_parts) if content_parts else None
        return {
            "content": full_content,
            "tool_calls": final_tool_calls,
        }
    else:
        return client.chat(messages, tools=tools)
