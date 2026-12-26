"""OpenAI 兼容接口客户端

支持:
  - OpenAI / Grok (xAI) / DeepSeek / Ollama / 任意 OpenAI 兼容 API
  - 真正的 SSE 流式输出（chat_stream）
  - Function / Tool Calling
  - 多模态视觉输入（GPT-4o / GPT-4-turbo 等）
  - 非流式调用 (chat)
"""

import json
import uuid
import urllib.request
import urllib.error
from .base import BaseLLMClient, StreamChunk


def _build_headers(api_key: str) -> dict:
    return {
        "Authorization": f"Bearer {api_key}",
        "Content-Type": "application/json",
    }


def _build_payload(model: str, messages: list, tools: list,
                   stream: bool, extra: dict = None) -> dict:
    payload = {
        "model": model,
        "messages": messages,
        "stream": stream,
    }
    if tools:
        payload["tools"] = tools
        payload["tool_choice"] = "auto"
    if extra:
        payload.update(extra)
    return payload


def _argument_string(arguments) -> str:
    if arguments is None or arguments == "":
        return "{}"
    if isinstance(arguments, str):
        return arguments
    return json.dumps(arguments, ensure_ascii=False)


def _normalize_tool_call(tc: dict, index: int = 0) -> dict:
    fn = tc.get("function") or {}
    return {
        "id": tc.get("id") or f"call_{uuid.uuid4().hex[:24]}",
        "type": tc.get("type", "function"),
        "function": {
            "name": fn.get("name") or tc.get("name") or "",
            "arguments": _argument_string(
                fn.get("arguments", tc.get("arguments", "{}"))),
        }
    }


def _parse_tool_calls(tc_list: list) -> list:
    """把 OpenAI 格式的 tool_calls 转成标准 dict 列表"""
    result = []
    for idx, tc in enumerate(tc_list or []):
        if not isinstance(tc, dict):
            continue
        normalized = _normalize_tool_call(tc, idx)
        if normalized["function"]["name"]:
            result.append(normalized)
    return result


class OpenAICompatClient(BaseLLMClient):
    """OpenAI 兼容接口 (GPT, Grok, DeepSeek, Ollama, 自定义)"""

    @property
    def supports_vision(self) -> bool:
        # GPT-4o / GPT-4-turbo / Grok-vision 等支持
        return "gpt-4" in self.model or "gpt-4o" in self.model or "vision" in self.model

    # ── 非流式 ─────────────────────────────────────────────────

    def chat(self, messages: list, tools: list = None) -> dict:
        self._check_api_key()
        url = f"{self.base_url}/chat/completions"
        print(f"[LLM] 请求 URL: {url}", flush=True)
        print(f"[LLM] 模型: {self.model}", flush=True)
        payload = _build_payload(self.model, messages, tools, stream=False)
        data = json.dumps(payload).encode("utf-8")

        req = urllib.request.Request(url, data=data,
                                     headers=_build_headers(self.api_key),
                                     method="POST")
        try:
            with urllib.request.urlopen(req, timeout=120) as resp:
                raw = json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            body = e.read().decode("utf-8", errors="replace")
            raise RuntimeError(f"API {e.code}: {body[:500]}")
        except Exception as e:
            raise RuntimeError(f"请求失败: {e}")

        if "error" in raw:
            raise RuntimeError(raw["error"].get("message", str(raw)))

        choice = raw["choices"][0]
        msg = choice.get("message", {})
        content = msg.get("content")
        tool_calls = _parse_tool_calls(msg.get("tool_calls", []))
        return self._build_standard_response(content, tool_calls)

    # ── 流式 ───────────────────────────────────────────────────

    def chat_stream(self, messages: list, tools: list = None):
        self._check_api_key()
        url = f"{self.base_url}/chat/completions"
        print(f"[LLM Stream] 请求 URL: {url}  模型: {self.model}", flush=True)
        payload = _build_payload(self.model, messages, tools, stream=True)
        data = json.dumps(payload).encode("utf-8")

        req = urllib.request.Request(url, data=data,
                                     headers=_build_headers(self.api_key),
                                     method="POST")

        try:
            response = urllib.request.urlopen(req, timeout=120)
        except urllib.error.HTTPError as e:
            body = e.read().decode("utf-8", errors="replace")
            yield StreamChunk(error=f"API {e.code}: {body[:300]}")
            return
        except Exception as e:
            yield StreamChunk(error=str(e))
            return

        # 读取 SSE 流（按行读取，避免逐字节读导致 UTF-8 多字节字符被截断）
        tool_call_acc = {}  # index -> {id, type, function: {name, arguments}}

        try:
            while True:
                line_bytes = response.readline()
                if not line_bytes:
                    break
                line = line_bytes.decode("utf-8").strip()
                if not line:
                    continue
                if not line.startswith("data: "):
                    continue
                data_str = line[6:]
                if data_str == "[DONE]":
                    break

                try:
                    obj = json.loads(data_str)
                except json.JSONDecodeError:
                    continue

                choices = obj.get("choices", [])
                if not choices:
                    continue
                delta = choices[0].get("delta", {})
                finish = choices[0].get("finish_reason")

                # 内容块
                content = delta.get("content", "")
                if content:
                    yield StreamChunk(content=content)

                # 工具调用块（流式地累加）
                tc_deltas = delta.get("tool_calls", [])
                for tc in tc_deltas:
                    idx = tc.get("index", 0)
                    if idx not in tool_call_acc:
                        tool_call_acc[idx] = {
                            "id": f"call_{uuid.uuid4().hex[:24]}",
                            "type": "function",
                            "function": {"name": "", "arguments": ""}
                        }
                    acc = tool_call_acc[idx]
                    if tc.get("id"):
                        acc["id"] = tc["id"]
                    if tc.get("type"):
                        acc["type"] = tc["type"]
                    fn = tc.get("function", {})
                    if fn.get("name"):
                        acc["function"]["name"] += fn["name"]
                    if fn.get("arguments"):
                        acc["function"]["arguments"] += _argument_string(fn["arguments"])

                # 结束块
                if finish:
                    tool_calls = []
                    for i in sorted(tool_call_acc.keys()):
                        normalized = _normalize_tool_call(tool_call_acc[i], i)
                        if normalized["function"]["name"]:
                            tool_calls.append(normalized)
                    yield StreamChunk(
                        finish_reason=finish,
                        tool_calls=tool_calls,
                    )
                    return

        except Exception as e:
            yield StreamChunk(error=f"流式读取中断: {e}")
            return
        finally:
            response.close()

    # ── 多模态消息构建 ─────────────────────────────────────────

    @staticmethod
    def build_vision_message(text: str, image_base64: str = None,
                             image_url: str = None) -> dict:
        """构建包含图片的多模态 user 消息

        用法:
            msg = OpenAICompatClient.build_vision_message(
                "描述这张图片", image_base64="base64…")
            messages.append(msg)
        """
        content = [{"type": "text", "text": text}]
        if image_base64:
            content.append({
                "type": "image_url",
                "image_url": {
                    "url": f"data:image/jpeg;base64,{image_base64}",
                    "detail": "high"
                }
            })
        elif image_url:
            content.append({
                "type": "image_url",
                "image_url": {"url": image_url, "detail": "high"}
            })
        return {"role": "user", "content": content}
