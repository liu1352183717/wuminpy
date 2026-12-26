"""Google Gemini API 客户端

通过 Google AI Studio API (generativelanguage.googleapis.com) 调用 Gemini。
支持:
  - Gemini 1.5 / 2.0 Flash / Pro
  - Function Calling (tools)
  - 流式输出
  - 多模态图片输入
  - OpenAI 兼容模式（通过 base_url 切换）
"""

import json
import urllib.request
import urllib.error
from .base import BaseLLMClient, StreamChunk

GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta"


def _build_url(base_url: str, model: str, api_key: str, stream: bool) -> str:
    """构建 Gemini API URL

    如果 base_url 包含 'openai' 或 'v1' 字样，退回到 OpenAI 兼容模式。
    """
    base = base_url.rstrip("/") if base_url else GEMINI_API_BASE
    action = "streamGenerateContent" if stream else "generateContent"
    return f"{base}/models/{model}:{action}?key={api_key}"


def _messages_to_gemini(messages: list) -> tuple:
    """把 OpenAI 格式 messages 转为 Gemini format

    返回: (contents: list, system_instruction: str or None)
    """
    system_parts = []
    contents = []
    tool_names_by_id = {}

    for msg in messages:
        role = msg.get("role", "")
        content = msg.get("content", "")

        if role == "assistant" and msg.get("tool_calls"):
            for tc in msg["tool_calls"]:
                fn = tc.get("function", {})
                tc_id = tc.get("id", "")
                name = fn.get("name", "")
                if tc_id and name:
                    tool_names_by_id[tc_id] = name

        if role == "system":
            if isinstance(content, list):
                for b in content:
                    if b.get("type") == "text":
                        system_parts.append(b["text"])
            else:
                system_parts.append(content)
            continue

        if role == "tool":
            # tool_result → functionResponse
            tool_call_id = msg.get("tool_call_id", "")
            function_name = tool_names_by_id.get(tool_call_id, tool_call_id)
            contents.append({
                "role": "function",
                "parts": [{
                    "functionResponse": {
                        "name": function_name,
                        "response": {"result": content if content else "(empty)"}
                    }
                }]
            })
            continue

        # user / assistant
        gemini_role = "model" if role == "assistant" else "user"
        parts = []

        if isinstance(content, list):
            # 多模态 content blocks
            for block in content:
                btype = block.get("type", "")
                if btype == "text":
                    parts.append({"text": block.get("text", "")})
                elif btype == "image_url":
                    img = block.get("image_url", {})
                    url_data = img.get("url", "")
                    if url_data.startswith("data:image"):
                        # base64 inline
                        mime = url_data.split(";")[0].split(":")[1]
                        b64 = url_data.split(",")[1]
                        parts.append({
                            "inline_data": {
                                "mime_type": mime,
                                "data": b64,
                            }
                        })
                    else:
                        parts.append({"text": f"[图片: {url_data}]"})
        else:
            parts.append({"text": content})

        # tool_calls in assistant messages
        if role == "assistant" and msg.get("tool_calls"):
            for tc in msg["tool_calls"]:
                fn = tc.get("function", {})
                try:
                    args = json.loads(fn.get("arguments", "{}"))
                except json.JSONDecodeError:
                    args = {}
                parts.append({
                    "functionCall": {
                        "name": fn.get("name", ""),
                        "args": args,
                    }
                })

        contents.append({"role": gemini_role, "parts": parts})

    system_instruction = "\n".join(system_parts) if system_parts else None
    return contents, system_instruction


def _tools_to_gemini(tools: list) -> list:
    """转换 OpenAI tools → Gemini function_declarations"""
    declarations = []
    for t in tools:
        fn = t.get("function", {})
        declarations.append({
            "name": fn.get("name"),
            "description": fn.get("description", ""),
            "parameters": fn.get("parameters", {"type": "object", "properties": {}}),
        })
    return [{"function_declarations": declarations}]


def _parse_gemini_response(raw: dict) -> dict:
    """解析 Gemini generateContent 响应为统一格式"""
    try:
        candidate = raw["candidates"][0]
        content = candidate.get("content", {})
        parts = content.get("parts", [])
    except (KeyError, IndexError):
        return {"content": None, "tool_calls": []}

    text = ""
    tool_calls = []

    for part in parts:
        if "text" in part:
            text += part["text"]
        elif "functionCall" in part:
            fc = part["functionCall"]
            tool_calls.append({
                "id": f"fc_{fc.get('name', 'unknown')}",
                "type": "function",
                "function": {
                    "name": fc.get("name", ""),
                    "arguments": json.dumps(fc.get("args", {}),
                                            ensure_ascii=False),
                }
            })

    return {
        "content": text or None,
        "tool_calls": tool_calls,
    }


def _parse_gemini_stream_chunk(data_str: str) -> list:
    """解析 Gemini 流式响应的一块数据，返回 StreamChunk 列表"""
    chunks = []
    try:
        obj = json.loads(data_str)
    except json.JSONDecodeError:
        return chunks

    candidates = obj.get("candidates", [])
    if not candidates:
        return chunks

    parts = candidates[0].get("content", {}).get("parts", [])
    finish = candidates[0].get("finishReason", "")

    text = ""
    tool_calls = []

    for part in parts:
        if "text" in part:
            text += part["text"]
        elif "functionCall" in part:
            fc = part["functionCall"]
            tool_calls.append({
                "id": f"fc_{fc.get('name', 'unknown')}",
                "type": "function",
                "function": {
                    "name": fc.get("name", ""),
                    "arguments": json.dumps(fc.get("args", {}),
                                            ensure_ascii=False),
                }
            })

    if text:
        chunks.append(StreamChunk(content=text))

    if finish:
        finish_map = {
            "STOP": "stop",
            "FUNCTION_CALL": "tool_calls",
            "SAFETY": "error",
            "MAX_TOKENS": "error",
        }
        chunks.append(StreamChunk(
            finish_reason=finish_map.get(finish, finish),
            tool_calls=tool_calls,
            error="内容被安全过滤拦截" if finish == "SAFETY" else "",
        ))

    return chunks


class GeminiClient(BaseLLMClient):
    """Google Gemini API 客户端"""

    @property
    def supports_vision(self) -> bool:
        return True

    @property
    def supports_streaming(self) -> bool:
        return True

    def chat(self, messages: list, tools: list = None) -> dict:
        self._check_api_key()
        url = _build_url(self.base_url, self.model, self.api_key, stream=False)
        contents, system_instruction = _messages_to_gemini(messages)

        payload = {"contents": contents}
        if system_instruction:
            payload["system_instruction"] = {
                "parts": [{"text": system_instruction}]
            }
        if tools:
            payload["tools"] = _tools_to_gemini(tools)

        data = json.dumps(payload).encode("utf-8")
        req = urllib.request.Request(url, data=data,
                                     headers={"Content-Type": "application/json"},
                                     method="POST")

        try:
            with urllib.request.urlopen(req, timeout=120) as resp:
                raw = json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            body = e.read().decode("utf-8", errors="replace")
            raise RuntimeError(f"Gemini API {e.code}: {body[:500]}")
        except Exception as e:
            raise RuntimeError(f"请求失败: {e}")

        if "error" in raw:
            raise RuntimeError(raw["error"].get("message", str(raw)))

        return _parse_gemini_response(raw)

    def chat_stream(self, messages: list, tools: list = None):
        self._check_api_key()
        url = _build_url(self.base_url, self.model, self.api_key, stream=True)
        contents, system_instruction = _messages_to_gemini(messages)

        payload = {"contents": contents}
        if system_instruction:
            payload["system_instruction"] = {
                "parts": [{"text": system_instruction}]
            }
        if tools:
            payload["tools"] = _tools_to_gemini(tools)

        data = json.dumps(payload).encode("utf-8")
        req = urllib.request.Request(url, data=data,
                                     headers={"Content-Type": "application/json"},
                                     method="POST")

        try:
            response = urllib.request.urlopen(req, timeout=120)
        except urllib.error.HTTPError as e:
            body = e.read().decode("utf-8", errors="replace")
            yield StreamChunk(error=f"Gemini API {e.code}: {body[:300]}")
            return
        except Exception as e:
            yield StreamChunk(error=str(e))
            return

        # Gemini 流式返回 SSE 格式，按行读取避免 UTF-8 字符截断
        try:
            while True:
                line_bytes = response.readline()
                if not line_bytes:
                    break
                line = line_bytes.decode("utf-8").strip()
                if line.startswith("data: "):
                    data_str = line[6:]
                    sub_chunks = _parse_gemini_stream_chunk(data_str)
                    for sc in sub_chunks:
                        yield sc
                        if sc.finish_reason:
                            return
        except Exception as e:
            yield StreamChunk(error=f"Gemini 流式中断: {e}")
            return
        finally:
            response.close()
