"""AI Agent 向量工具

提供嵌入生成（通过 LLM API）和本地向量存储/检索能力。
依赖 Java 端 VectorStore (SQLite + 余弦相似度)。
"""

import json
import hashlib
import math
import re
from ..core.bridge import JavaClass

LOCAL_EMBEDDING_DIM = 384


def _bridge():
    return JavaClass("com.wumin.ai.AIAgentBridge")


def store_text(category: str, text: str, embedding: list, id: str = None,
               summary: str = None) -> str:
    """存储文本及其嵌入向量到本地数据库。

    Args:
        category: 分类标签 (如 'code', 'error', 'preference')
        text: 原始文本
        embedding: 嵌入向量 (float list, 通过 LLM API 获取)
        id: 可选唯一标识，不指定则自动生成
        summary: 可选的摘要文本

    Returns:
        存储的 ID
    """
    if id is None:
        import time
        id = f"{category}_{int(time.time() * 1000)}"

    if summary is None:
        summary = text[:200] if len(text) > 200 else text

    try:
        _bridge().storeEmbedding(id, category, text, summary, json.dumps(embedding))
        return id
    except Exception as e:
        return f"ERROR: {e}"


def search_similar(embedding: list, category: str = None, top_k: int = 5) -> list:
    """搜索与查询向量最相似的存储条目。

    Args:
        embedding: 查询嵌入向量
        category: 可选分类过滤
        top_k: 返回最大结果数

    Returns:
        list of {id, text, summary, score}
    """
    try:
        raw = _bridge().searchSimilar(json.dumps(embedding), category or "", top_k)
        return json.loads(raw) if raw else []
    except Exception as e:
        return [{"error": str(e)}]


def delete_embedding(id: str) -> bool:
    """删除指定 ID 的向量条目"""
    try:
        _bridge().deleteEmbedding(id)
        return True
    except Exception:
        return False


def count_embeddings(category: str = None) -> int:
    """获取指定分类下的向量条目数量"""
    try:
        return _bridge().countEmbeddings(category or "")
    except Exception:
        return 0


def get_embedding(text: str, config: dict = None) -> list:
    """获取可用嵌入向量。远程嵌入不可用时自动使用本地轻量向量。"""
    embedding, _source, _error = get_embedding_with_source(text, config)
    return embedding


def get_embedding_with_source(text: str, config: dict = None) -> tuple:
    """获取嵌入向量，并返回来源信息。

    优先使用 OpenAI-compatible /embeddings；失败时生成本地 hash 向量。

    Returns:
        (embedding, source, error)
        source: "remote" 或 "local"
    """
    try:
        return _get_remote_embedding(text, config), "remote", ""
    except Exception as e:
        return get_local_embedding(text), "local", str(e)


def _get_remote_embedding(text: str, config: dict = None) -> list:
    """通过 OpenAI-compatible embeddings API 获取文本嵌入。"""
    if config is None:
        from ..core.config import get_ai_config
        config = get_ai_config()

    api_key = config.get("embedding_api_key", "")
    base_url = config.get("embedding_base_url", "https://api.openai.com/v1")
    model = config.get("embedding_model", "text-embedding-3-small")

    if not api_key:
        raise RuntimeError("未配置 Embedding API Key，使用本地轻量向量")
    if not base_url:
        raise RuntimeError("未配置 Embedding Base URL，使用本地轻量向量")
    if not model:
        model = "text-embedding-3-small"

    try:
        import urllib.request
        import urllib.error

        # Use OpenAI-compatible embeddings endpoint
        emb_url = base_url.rstrip("/") + "/embeddings"
        data = json.dumps({
            "model": model,
            "input": text[:8000],  # 8000 token limit
        }).encode("utf-8")

        req = urllib.request.Request(emb_url, data=data, method="POST")
        req.add_header("Content-Type", "application/json")
        req.add_header("Authorization", f"Bearer {api_key}")

        with urllib.request.urlopen(req, timeout=30) as resp:
            result = json.loads(resp.read().decode("utf-8"))
            return result["data"][0]["embedding"]

    except urllib.error.HTTPError as e:
        body = e.read().decode("utf-8", errors="replace")[:500]
        raise RuntimeError(f"嵌入 API 请求失败 ({e.code}): {body}")
    except Exception as e:
        raise RuntimeError(f"获取嵌入向量失败: {e}")


def get_local_embedding(text: str, dim: int = LOCAL_EMBEDDING_DIM) -> list:
    """生成本地轻量向量。

    这是无模型的 hash embedding：用词、中文字符 n-gram 和字符片段映射到固定维度，
    再做 L2 归一化。它不等同于语义模型，但能在完全离线时提供稳定的相似度检索。
    """
    vec = [0.0] * dim
    tokens = _local_embedding_tokens(text)
    if not tokens:
        return vec

    for token in tokens:
        digest = hashlib.blake2b(token.encode("utf-8", errors="ignore"), digest_size=8).digest()
        bucket = int.from_bytes(digest[:4], "big") % dim
        sign = 1.0 if (digest[4] & 1) == 0 else -1.0
        weight = 1.0
        if len(token) >= 3:
            weight += 0.25
        if re.search("[\u4e00-\u9fff]", token):
            weight += 0.15
        vec[bucket] += sign * weight

    norm = math.sqrt(sum(v * v for v in vec))
    if norm <= 0:
        return vec
    return [round(v / norm, 6) for v in vec]


def _local_embedding_tokens(text: str) -> list:
    text = (text or "").lower().strip()
    if not text:
        return []

    tokens = []
    for part in re.findall("[a-z0-9_]+|[\u4e00-\u9fff]+", text):
        tokens.append(part)
        if re.fullmatch("[\u4e00-\u9fff]+", part):
            tokens.extend(part[i:i + 1] for i in range(len(part)))
            tokens.extend(part[i:i + 2] for i in range(max(0, len(part) - 1)))
            tokens.extend(part[i:i + 3] for i in range(max(0, len(part) - 2)))
        elif len(part) >= 5:
            tokens.extend(part[i:i + 3] for i in range(len(part) - 2))

    seen = set()
    result = []
    for token in tokens:
        if token and token not in seen:
            seen.add(token)
            result.append(token)
    return result
