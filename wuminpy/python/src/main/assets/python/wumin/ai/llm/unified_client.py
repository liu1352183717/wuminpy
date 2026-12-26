"""旧版 UnifiedLLM 兼容层

保持与旧代码的向后兼容，内部委托给新架构 (base.py / llm/__init__.py)。
"""

from .base import LLMResponse, create_stream_adapter


class UnifiedLLM:
    """保持旧版接口签名 (used by legacy code paths)"""

    def __init__(self, config: dict):
        self._adapter = create_stream_adapter(
            config.get("provider_index", 0), config
        )

    def chat_complete(self, messages: list, tools: list = None) -> LLMResponse:
        return self._adapter.chat_complete(messages, tools)
