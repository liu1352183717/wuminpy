"""Anthropic Claude API 客户端

完整支持:
  - Claude 官方 /v1/messages API
  - 真正的 Tool Use (function calling) 而非塞入 system prompt
  - SSE 流式输出
  - 多模态图片输入
  - 扩展思考 (extended thinking) 兼容
"""

import json
import uuid
import urllib.request
import urllib.error
from .base import BaseLLMClient, StreamChunk


ANTHROPIC_VERSION = "2023-06-01"


def _build_headers(api_key: str) -> dict:
    return {
        "x-api-key": api_key,
        "anthropic-version": ANTHROPIC_VERSION,
        "content-type": "application/json",
    }


class AnthropicClient(BaseLLMClient):
    """Anthropic Claude API 客户端"""

    @property
    def supports_vision(self) -> bool:
        # Claude 3+ 都支持图片
        return True

    # ── 工具 / 消息格式转换 ────────────────────────────────────

    @staticmethod
    def _tools_to_anthropic(tools: list) -> list:
        """把 OpenAI 格式的 tools 转为 Anthropic tool_use 格式"""
        result = []
        for t in tools:
            fn = t.get("function", {})
            result.append({
                "name": fn.get("name"),
                "description": fn.get("description", ""),
                "input_schema": fn.get("parameters", {"type": "object", "properties": {}}),
            })
        return result

    @staticmethod
    def _messages_to_anthropic(messages: list) -> list:
        """把 OpenAI 格式的 messages 转为 Anthropic 格式

        转换规则:
          - system → 提取出来单独处理
          - tool → tool_result
          - assistant + tool_calls → assistant + content blocks
          - user → user
        """
        anthropic_messages = []
        for msg in messages:
            role = msg.get("role", "")
            content = msg.get("content", "")

            if role == "system":
                continue  # system 由调用方单独处理

            if role == "tool":
                # tool_result
                tool_call_id = msg.get("tool_call_id", "")
                anthropic_messages.append({
                    "role": "user",
                    "content": [{
                        "type": "tool_result",
                        "tool_use_id": tool_call_id,
                        "content": content if content else "(empty)",
                    }]
                })
                continue

            if role == "assistant" and msg.get("tool_calls"):
                # assistant 含工具调用 → content blocks (text + tool_use)
                blocks = []
                if content:
                    blocks.append({"type": "text", "text": content})
                for tc in msg["tool_calls"]:
                    fn = tc.get("function", {})
                    try:
                        input_obj = json.loads(fn.get("arguments", "{}"))
                    except json.JSONDecodeError:
                        input_obj = {}
                    blocks.append({
                        "type": "tool_use",
                        "id": tc.get("id", f"toolu_{uuid.uuid4().hex[:16]}"),
                        "name": fn.get("name", ""),
                        "input": input_obj,
                    })
                anthropic_messages.append({"role": "assistant", "content": blocks})
                continue

            # user / assistant（纯文本）
            if isinstance(content, list):
                # 可能已经是 Anthropic 格式的 content blocks
                anthropic_messages.append({"role": role, "content": content})
            else:
                anthropic_messages.append({"role": role, "content": content})

        return anthropic_messages

    @staticmethod
    def _extract_system(messages: list) -> str:
        parts = []
        for msg in messages:
            if msg.get("role") == "system":
                text = msg.get("content", "")
                if isinstance(text, list):
                    text = " ".join(
                        b.get("text", "") for b in text if b.get("type") == "text"
                    )
                if text:
                    parts.append(text)
        return "\n".join(parts) if parts else None

    @staticmethod
    def _parse_response_blocks(content_blocks: list) -> dict:
        """解析 Anthropic 响应 content 块为统一格式"""
        text = ""
        tool_calls = []

        for block in content_blocks:
            btype = block.get("type", "")
            if btype == "text":
                text += block.get("text", "")
            elif btype == "tool_use":
                tool_calls.append({
                    "id": block.get("id", ""),
                    "type": "function",
                    "function": {
                        "name": block.get("name", ""),
                        "arguments": json.dumps(block.get("input", {}),
                                                 ensure_ascii=False),
                    }
                })

        return {"content": text or None, "tool_calls": tool_calls}

    @staticmethod
    def _parse_stream_delta(delta: dict, block_type: str = None) -> tuple:
        """解析流式 delta，返回 (text_chunk, tool_call_info_or_None, finish_reason)"""
        text = ""
        tc_info = None
        finish = ""

        if delta.get("type") == "text_delta":
            text = delta.get("text", "")
        elif delta.get("type") == "input_json_delta":
            # tool_use 参数流式片段
            tc_info = {
                "partial_json": delta.get("partial_json", ""),
            }
        elif delta.get("type") == "tool_use":
            finish = "tool_calls"

        if block_type == "tool_use":
            finish = "tool_calls"

        return text, tc_info, finish

    # ── 非流式 ─────────────────────────────────────────────────

    def chat(self, messages: list, tools: list = None) -> dict:
        self._check_api_key()
        url = f"{self.base_url}/v1/messages"

        system_text = self._extract_system(messages)
        anthropic_messages = self._messages_to_anthropic(messages)

        payload = {
            "model": self.model,
            "max_tokens": 4096,
            "messages": anthropic_messages,
        }
        if system_text:
            payload["system"] = system_text
        if tools:
            payload["tools"] = self._tools_to_anthropic(tools)

        data = json.dumps(payload).encode("utf-8")
        req = urllib.request.Request(url, data=data,
                                     headers=_build_headers(self.api_key),
                                     method="POST")
        try:
            with urllib.request.urlopen(req, timeout=120) as resp:
                raw = json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            body = e.read().decode("utf-8", errors="replace")
            raise RuntimeError(f"Anthropic API {e.code}: {body[:500]}")
        except Exception as e:
            raise RuntimeError(f"请求失败: {e}")

        if "error" in raw:
            raise RuntimeError(
                raw.get("error", {}).get("message", str(raw))
            )

        return self._parse_response_blocks(raw.get("content", []))

    # ── 流式 ───────────────────────────────────────────────────

    def chat_stream(self, messages: list, tools: list = None):
        """Anthropic SSE 流式实现

        注意：Anthropic 的流式与 OpenAI 不同，使用 event 类型区分。
        需要累积 content_block_start / content_block_delta / message_delta。
        """
        self._check_api_key()
        url = f"{self.base_url}/v1/messages"

        system_text = self._extract_system(messages)
        anthropic_messages = self._messages_to_anthropic(messages)

        payload = {
            "model": self.model,
            "max_tokens": 4096,
            "messages": anthropic_messages,
            "stream": True,
        }
        if system_text:
            payload["system"] = system_text
        if tools:
            payload["tools"] = self._tools_to_anthropic(tools)

        data = json.dumps(payload).encode("utf-8")
        req = urllib.request.Request(url, data=data,
                                     headers=_build_headers(self.api_key),
                                     method="POST")

        try:
            response = urllib.request.urlopen(req, timeout=120)
        except urllib.error.HTTPError as e:
            body = e.read().decode("utf-8", errors="replace")
            yield StreamChunk(error=f"Anthropic API {e.code}: {body[:300]}")
            return
        except Exception as e:
            yield StreamChunk(error=str(e))
            return

        # Anthropic 流式解析（按行读取，避免 UTF-8 多字节字符截断）
        # block_types 跟踪每个 block index 的类型，避免 content_block_start 和
        # content_block_delta 交错时 current_block_index 错位。
        block_types = {}  # index -> "text" | "tool_use"
        tool_call_acc = {}  # index -> {id, name, arguments}
        event_type = ""

        try:
            while True:
                line_bytes = response.readline()
                if not line_bytes:
                    break
                line = line_bytes.decode("utf-8").rstrip("\r\n")

                if line.startswith("event: "):
                    event_type = line[7:]
                    continue

                if line.startswith("data: "):
                    data_str = line[6:]

                    if event_type == "content_block_start":
                        try:
                            cb = json.loads(data_str)
                            idx = cb.get("index")
                            btype = cb.get("content_block", {}).get("type")
                            if idx is not None and btype is not None:
                                block_types[idx] = btype
                            if btype == "tool_use":
                                tb = cb.get("content_block", {})
                                slot = idx if idx is not None else 0
                                tool_call_acc[slot] = {
                                    "id": tb.get("id", ""),
                                    "name": tb.get("name", ""),
                                    "arguments": "",
                                }
                        except json.JSONDecodeError:
                            pass

                    elif event_type == "content_block_delta":
                        try:
                            delta_event = json.loads(data_str)
                            delta = delta_event.get("delta", {})
                            dt = delta.get("type", "")
                            # 从 delta 事件自身读取 index（不依赖缓存的 current_block_index）
                            delta_idx = delta_event.get("index")

                            if dt == "text_delta":
                                yield StreamChunk(content=delta.get("text", ""))

                            elif dt == "input_json_delta":
                                idx = delta_idx if delta_idx is not None else 0
                                if idx in tool_call_acc:
                                    tool_call_acc[idx]["arguments"] += \
                                        delta.get("partial_json", "")

                        except json.JSONDecodeError:
                            pass

                    elif event_type == "message_delta":
                        try:
                            msg_delta = json.loads(data_str).get("delta", {})
                            stop_reason = msg_delta.get("stop_reason", "")
                            tcs = []
                            for idx in sorted(tool_call_acc.keys()):
                                acc = tool_call_acc[idx]
                                tcs.append({
                                    "id": acc["id"],
                                    "type": "function",
                                    "function": {
                                        "name": acc["name"],
                                        "arguments": acc["arguments"],
                                    }
                                })
                            yield StreamChunk(
                                finish_reason="stop" if stop_reason == "end_turn" else "tool_calls",
                                tool_calls=tcs,
                            )
                            return
                        except json.JSONDecodeError:
                            pass

                    elif event_type == "error":
                        try:
                            err = json.loads(data_str)
                            msg = err.get("error", {}).get("message", str(err))
                        except json.JSONDecodeError:
                            msg = data_str
                        yield StreamChunk(error=msg)
                        return

                    # 消费后清空 event_type，避免泄漏到下一个 data: 行
                    event_type = ""

        except Exception as e:
            yield StreamChunk(error=f"Anthropic 流式中断: {e}")
            return
        finally:
            response.close()
