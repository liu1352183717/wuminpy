"""Web 搜索和抓取 — 结构化优化版 (Bing + Markdown)

搜索: Bing 多 UA 重试 + 缓存 + 精准DOM结构化提取 (去除无关噪音)
抓取: urlopen → gzip 解压 + 编码检测 + JSON-LD + Markdown 转换
"""

import re
import time
import gzip
import json
from urllib.parse import quote
from collections import OrderedDict

try:
    import urllib.request
    import urllib.error
except ImportError:
    import urllib2 as urllib

TIMEOUT_SEC = 12
MAX_SEARCH_CHARS = 8000
MAX_FETCH_CHARS = 10_000   # 优化: 下调至10000字符，防止大模型Token爆炸或手机端OOM
MAX_CACHE_SIZE = 50
CACHE_TTL_SEC = 300  # 5 分钟

UA_DESKTOP = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
              "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
UA_MOBILE = ("Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 "
             "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")

# ── 缓存 ──────────────────────────────────────────────────────
_search_cache = OrderedDict()

def _cache_get(key: str):
    if key in _search_cache:
        ts, val = _search_cache[key]
        if time.time() - ts < CACHE_TTL_SEC:
            _search_cache.move_to_end(key)
            return val
        del _search_cache[key]
    return None

def _cache_set(key: str, val: str):
    _search_cache[key] = (time.time(), val)
    _search_cache.move_to_end(key)
    while len(_search_cache) > MAX_CACHE_SIZE:
        _search_cache.popitem(last=False)

def _log(msg: str):
    print(f"[Web] {msg}", flush=True)


# ── web_search ────────────────────────────────────────────────

def web_search(query: str, max_results: int = 8, **kwargs) -> str:
    """Bing 搜索 — 缓存 + 多 UA 回退 + 重试 + 精准解析"""
    if not query or not query.strip():
        return "ERROR: 搜索关键词不能为空"

    q = query.strip()[:200]
    limit = min(max(max_results, 1), 10)

    cache_key = f"{q}:{limit}"
    cached = _cache_get(cache_key)
    if cached:
        _log(f"缓存命中: '{q[:40]}'")
        return cached

    _log(f"搜索: '{q[:60]}' max={limit}")
    t0 = time.time()

    hosts = ["cn.bing.com", "www.bing.com"]
    uas = [UA_DESKTOP, UA_MOBILE]
    text = None

    for host in hosts:
        for ua in uas:
            html = _fetch_url(
                f"https://{host}/search?q={quote(q)}&count={limit}&setlang=zh-cn",
                ua)
            if html is not None:
                # 优化: 换用专门针对 Bing 结构的解析器
                text = _parse_bing_results(html)
                _log(f"OK via {host}")
                break
        if text is not None:
            break
        time.sleep(0.5)

    if text is None:
        return "ERROR: Bing 搜索失败，请稍后重试"

    if len(text) > MAX_SEARCH_CHARS:
        text = text[:MAX_SEARCH_CHARS] + "\n\n... (截断)"

    elapsed = int((time.time() - t0) * 1000)
    count = text.count("URL:")
    _log(f"完成: {count} 条精准结果, {elapsed}ms")

    _cache_set(cache_key, text)
    return text


# ── web_fetch ──────────────────────────────────────────────────

def web_fetch(url: str, focus_keyword: str = None, **kwargs) -> str:
    """抓取网页 — 支持 gzip, 编码检测, JSON-LD, Markdown 化"""
    if not url or not url.strip():
        return "ERROR: URL 不能为空"
    url = url.strip()
    if not url.startswith(("http://", "https://")):
        return "ERROR: 不支持的协议"

    _log(f"抓取: {url[:120]}")
    t0 = time.time()

    try:
        req = urllib.request.Request(url, headers={
            "User-Agent": UA_DESKTOP,
            "Accept": "text/html,application/xhtml+xml,text/plain;q=0.9",
            "Accept-Language": "zh-CN,zh;q=0.9",
            "Accept-Encoding": "gzip, deflate",
        })

        with urllib.request.urlopen(req, timeout=TIMEOUT_SEC) as resp:
            raw = resp.read()
            if resp.headers.get("Content-Encoding", "").lower() == "gzip":
                raw = gzip.decompress(raw)

            raw = raw.replace(b'\x00', b'')

            encoding = "utf-8"
            ct = resp.headers.get("Content-Type", "")
            for part in ct.split(";"):
                if "charset=" in part:
                    encoding = part.split("=", 1)[1].strip().lower()
                    break

            _log(f"下载 {len(raw)} bytes, 编码={encoding}")
            html = raw.decode(encoding, errors="replace").replace('\x00', '')

            # API / JSON 数据处理
            if "json" in ct.lower():
                try:
                    data = json.loads(html)
                    text = _json_to_text(data)
                    elapsed = int((time.time() - t0) * 1000)
                    _log(f"JSON 处理: {len(text)} 字符 ({elapsed}ms)")
                    return text if text.strip() else "(JSON 数据为空)"
                except Exception:
                    pass

            structured = _extract_jsonld(html)
            text = _extract_text(html) # 优化后的 _extract_text 会保留 Markdown 层级

            if structured:
                text = "--- 📋 页面元数据 (Meta) ---\n" + structured + "\n\n--- 📄 正文内容 ---\n" + text

            # 优化: 焦点词截断 (应对超长文档)
            if focus_keyword and focus_keyword in text:
                idx = text.find(focus_keyword)
                start = max(0, idx - 1500)
                end = min(len(text), idx + 2500)
                text = f"[前面的内容已省略]\n...\n{text[start:end]}\n...\n[后面的内容已省略]"
                _log(f"已根据关键词 '{focus_keyword}' 聚焦截断")

            if len(text) > MAX_FETCH_CHARS:
                text = text[:MAX_FETCH_CHARS] + "\n... (内容过长自动截断)"

            elapsed = int((time.time() - t0) * 1000)
            _log(f"完成: {len(text)} 字符 ({elapsed}ms)")
            return text if text.strip() else "(页面内容为空或仅包含图片/脚本)"

    except urllib.error.HTTPError as e:
        return f"ERROR: 访问被拒绝 (HTTP {e.code})。网站可能启用了反爬虫策略，请放弃此URL，尝试通过搜索换一个来源。"
    except Exception as e:
        return f"ERROR: 抓取失败 - {str(e)[:200]}"


# ── 内部解析工具 (优化核心) ──────────────────────────────────────

def _fetch_url(url: str, ua: str) -> str:
    for attempt in range(2):
        try:
            req = urllib.request.Request(url, headers={
                "User-Agent": ua,
                "Accept": "text/html,application/xhtml+xml",
                "Accept-Language": "zh-CN,zh;q=0.9",
                "Accept-Encoding": "gzip, deflate",
            })
            with urllib.request.urlopen(req, timeout=TIMEOUT_SEC) as resp:
                raw = resp.read()
                if resp.headers.get("Content-Encoding", "").lower() == "gzip":
                    raw = gzip.decompress(raw)
                raw = raw.replace(b'\x00', b'')
                return raw.decode("utf-8", errors="replace")
        except Exception:
            if attempt == 0:
                time.sleep(0.6)
    return None

def _clean_entities(text: str) -> str:
    for e, c in [('&nbsp;', ' '), ('&amp;', '&'), ('&lt;', '<'), ('&gt;', '>'),
                 ('&quot;', '"'), ('&#39;', "'"), ('&#183;', '·'), ('&mdash;', '—')]:
        text = text.replace(e, c)
    return re.sub(r'\s+', ' ', text).strip()

def _strip_html(html: str) -> str:
    return re.sub(r'<[^>]+>', ' ', html).strip()

def _parse_bing_results(html: str) -> str:
    """优化：精准提取 Bing 自然搜索结果，屏蔽广告和导航区，转化为易读格式"""
    results = []

    # 匹配 Bing 的搜索结果块：<li class="b_algo">
    blocks = re.findall(r'<li[^>]*class="[^"]*b_algo[^"]*"[^>]*>([\s\S]*?)</li>', html, re.IGNORECASE)

    for block in blocks:
        # 提取标题和URL
        title_match = re.search(r'<h2[^>]*><a[^>]*href="(https?://[^"]+)"[^>]*>([\s\S]*?)</a></h2>', block, re.IGNORECASE)
        if not title_match:
            continue

        url = title_match.group(1)
        title = _clean_entities(_strip_html(title_match.group(2)))

        # 过滤微软内部跳转和无效链接
        if any(skip in url.lower() for skip in ["go.microsoft.com", "microsofttranslator.com", "bing.com/translator"]):
            continue

        # 提取摘要 (通常在 <p> 或 class="b_caption" 中)
        snippet = ""
        p_match = re.search(r'<p[^>]*>([\s\S]*?)</p>', block, re.IGNORECASE)
        if p_match:
            snippet = _clean_entities(_strip_html(p_match.group(1)))
        else:
            div_match = re.search(r'<div[^>]*class="[^"]*b_caption[^"]*"[^>]*>([\s\S]*?)</div>', block, re.IGNORECASE)
            if div_match:
                snippet = _clean_entities(_strip_html(div_match.group(1)))

        if title and url:
            results.append(f"### {title}\nURL: {url}\n摘要: {snippet}")

    # 如果精准匹配失败（Bing 改版），智能回退到旧版的全局抓取策略
    if not results:
        _log("未命中精准解析规则，回退到全局内容解析")
        return _extract_text(html)[:MAX_SEARCH_CHARS]

    return "\n\n".join(results)

def _extract_text(html: str) -> str:
    """优化：将网页内容清洗并转换为大模型最易读的 Markdown 格式"""
    if not html:
        return ""

    # 移除无用的 DOM 噪音
    for tag in ('script', 'style', 'noscript', 'nav', 'footer', 'header',
                 'aside', 'iframe', 'form', 'svg', 'canvas'):
        html = re.sub(rf'(?is)<{tag}[^>]*>.*?</{tag}>', ' ', html)

    # 转换为 Markdown 结构
    # 1. 保留关键超链接：转换为 [文本](URL)
    html = re.sub(r'<a[^>]*href="(https?://[^\"]+)"[^>]*>([\s\S]*?)</a>', r'[\2](\1)', html, flags=re.IGNORECASE)
    # 2. 保留标题层级：转换为 # 标题
    html = re.sub(r'(?i)<h([1-6])[^>]*>([\s\S]*?)</h\1>', r'\n\n# \2\n\n', html)
    # 3. 保留列表：转换为 - 列表项
    html = re.sub(r'(?i)<li[^>]*>([\s\S]*?)</li>', r'\n- \1', html)
    # 4. 段落换行
    html = re.sub(r'(?i)</?(p|div|br|tr|article|section|blockquote|pre)[^>]*>', '\n', html)

    # 清理残余 HTML
    html = _strip_html(html)
    html = _clean_entities(html)

    # 合并多余的换行和空格
    html = re.sub(r'[ \t]{2,}', ' ', html)
    html = re.sub(r'(?m)^[ \t]+', '', html)
    html = re.sub(r'\n{3,}', '\n\n', html)

    return html.strip()

def _json_to_text(data) -> str:
    """将 JSON 数据转为可读文本"""
    # 逻辑保持不变...
    if isinstance(data, dict):
        lines = []
        for key in ("result", "data", "value", "body", "list", "records"):
            val = data.get(key)
            if val is not None:
                if isinstance(val, list) and val:
                    for item in val[:10]:
                        if isinstance(item, dict):
                            lines.append(json.dumps(item, ensure_ascii=False, indent=2))
                elif isinstance(val, dict):
                    lines.append(json.dumps(val, ensure_ascii=False, indent=2))
                elif isinstance(val, str):
                    lines.append(val)
        if lines:
            return "\n".join(lines)
        return json.dumps(data, ensure_ascii=False, indent=2)[:5000]
    elif isinstance(data, list):
        lines = []
        for item in data[:10]:
            if isinstance(item, dict):
                lines.append(json.dumps(item, ensure_ascii=False, indent=2))
        return "\n".join(lines) if lines else json.dumps(data, ensure_ascii=False, indent=2)[:5000]
    return str(data)

def _extract_jsonld(html: str) -> str:
    matches = re.findall(
        r'<script[^>]*type="application/ld\+json"[^>]*>([\s\S]*?)</script>', html)
    if not matches:
        return ""
    lines = []
    for m in matches[:3]:
        try:
            data = json.loads(m)
            if isinstance(data, list):
                data = data[0]
            if isinstance(data, dict):
                for key in ('headline', 'name', 'description', 'datePublished',
                             'author', 'articleBody'):
                    val = data.get(key)
                    if isinstance(val, list) and val:
                        val = val[0].get('name', '') if isinstance(val[0], dict) else str(val[0])
                    if val and isinstance(val, str) and len(val) < 500:
                        lines.append(f"{key}: {val}")
        except Exception:
            pass
    return "\n".join(lines) if lines else ""