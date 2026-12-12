#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 docs/*.md 打包成单文件离线文档站（无第三方依赖）。

用法：
    python3 tools/build_docs.py            # 输出 docs/site/index.html
    cp docs/site/index.html /sdcard/Download/DSH-Go/wuminpy_docs.html
"""
import html
import os
import re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DOCS = os.path.join(ROOT, "docs")
OUT_DIR = os.path.join(DOCS, "site")
OUT_FILE = os.path.join(OUT_DIR, "index.html")

ORDER = [
    "使用手册.md",
    "快速开始.md",
    "MCP工具.md",
    "版本历史.md",
    "性能基线.md",
    "faq.md",
    "故障排查.md",
]


def esc(text):
    return html.escape(text, quote=False)


def inline(text):
    text = esc(text)
    text = re.sub(r"`([^`]+)`", r"<code>\1</code>", text)
    text = re.sub(r"\*\*([^*]+)\*\*", r"<strong>\1</strong>", text)
    text = re.sub(r"\[([^\]]+)\]\(([^)]+)\)", r'<a href="\2">\1</a>', text)
    return text


def convert(md):
    lines = md.splitlines()
    out = []
    i = 0
    in_code = False
    code_buf = []
    list_open = None
    table_buf = []

    def close_list():
        nonlocal list_open
        if list_open:
            out.append("</%s>" % list_open)
            list_open = None

    def flush_table():
        nonlocal table_buf
        if not table_buf:
            return
        rows = [r for r in table_buf if not re.match(r"^\s*\|?[\s:|-]+\|?\s*$", r)]
        if rows:
            out.append("<table>")
            for idx, row in enumerate(rows):
                cells = [c.strip() for c in row.strip().strip("|").split("|")]
                tag = "th" if idx == 0 else "td"
                out.append("<tr>" + "".join(
                    "<%s>%s</%s>" % (tag, inline(c), tag) for c in cells) + "</tr>")
            out.append("</table>")
        table_buf = []

    while i < len(lines):
        line = lines[i]
        if line.strip().startswith("```"):
            if in_code:
                out.append("<pre><code>%s</code></pre>" % esc("\n".join(code_buf)))
                code_buf = []
                in_code = False
            else:
                close_list()
                flush_table()
                in_code = True
            i += 1
            continue
        if in_code:
            code_buf.append(line)
            i += 1
            continue

        stripped = line.strip()
        if not stripped:
            close_list()
            flush_table()
            i += 1
            continue

        if stripped.startswith("|"):
            table_buf.append(stripped)
            i += 1
            continue
        else:
            flush_table()

        m = re.match(r"^(#{1,6})\s+(.*)$", stripped)
        if m:
            close_list()
            level = len(m.group(1))
            text = m.group(2)
            anchor = re.sub(r"[^\w\u4e00-\u9fa5]+", "-", text).strip("-").lower()
            out.append('<h%d id="%s">%s</h%d>' % (level, anchor, inline(text), level))
            i += 1
            continue

        m = re.match(r"^[-*]\s+(.*)$", stripped)
        if m:
            if list_open != "ul":
                close_list()
                out.append("<ul>")
                list_open = "ul"
            out.append("<li>%s</li>" % inline(m.group(1)))
            i += 1
            continue

        m = re.match(r"^\d+\.\s+(.*)$", stripped)
        if m:
            if list_open != "ol":
                close_list()
                out.append("<ol>")
                list_open = "ol"
            out.append("<li>%s</li>" % inline(m.group(1)))
            i += 1
            continue

        if stripped.startswith(">"):
            close_list()
            out.append("<blockquote>%s</blockquote>" % inline(stripped[1:].strip()))
            i += 1
            continue

        if re.match(r"^-{3,}$", stripped):
            close_list()
            out.append("<hr>")
            i += 1
            continue

        close_list()
        out.append("<p>%s</p>" % inline(stripped))
        i += 1

    if in_code and code_buf:
        out.append("<pre><code>%s</code></pre>" % esc("\n".join(code_buf)))
    close_list()
    flush_table()
    return "\n".join(out)


def main():
    files = [f for f in ORDER if os.path.exists(os.path.join(DOCS, f))]
    for f in sorted(os.listdir(DOCS)):
        if f.endswith(".md") and f not in files:
            files.append(f)
    pages = []
    nav = []
    for idx, name in enumerate(files):
        with open(os.path.join(DOCS, name), encoding="utf-8") as fh:
            body = convert(fh.read())
        title = name[:-3]
        pages.append('<section class="page" id="p%d"><h1>%s</h1>%s</section>'
                     % (idx, esc(title), body))
        nav.append('<a href="#p%d">%s</a>' % (idx, esc(title)))

    doc = ("""<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>WuminPy 文档</title>
<style>
:root { --bg:#0f1216; --card:#161b22; --text:#e6edf3; --muted:#8b949e; --line:#30363d; --acc:#3fb950; }
* { box-sizing:border-box; }
body { margin:0; font:16px/1.7 -apple-system,"PingFang SC","Microsoft YaHei",sans-serif;
  background:var(--bg); color:var(--text); }
header { position:sticky; top:0; background:rgba(15,18,22,.95); border-bottom:1px solid var(--line);
  padding:12px 20px; font-weight:600; }
header span { color:var(--acc); }
.wrap { display:flex; max-width:1180px; margin:0 auto; }
nav { width:230px; flex:none; padding:20px 12px; border-right:1px solid var(--line);
  position:sticky; top:53px; height:calc(100vh - 53px); overflow:auto; }
nav a { display:block; color:var(--muted); text-decoration:none; padding:7px 10px; border-radius:8px; }
nav a:hover { color:var(--text); background:var(--card); }
main { flex:1; padding:24px; min-width:0; }
.page { display:none; max-width:820px; }
.page.active { display:block; }
.page h1 { font-size:26px; border-bottom:1px solid var(--line); padding-bottom:10px; }
.page h2 { font-size:21px; margin-top:30px; }
.page h3 { font-size:18px; margin-top:24px; }
.page p, .page li { color:#c9d1d9; }
a { color:var(--acc); }
code { background:#21262d; padding:2px 6px; border-radius:6px; font-size:.92em; }
pre { background:#0d1117; border:1px solid var(--line); border-radius:10px; padding:14px; overflow:auto; }
pre code { background:none; padding:0; }
table { border-collapse:collapse; width:100%; margin:14px 0; }
th, td { border:1px solid var(--line); padding:8px 10px; text-align:left; }
th { background:var(--card); }
blockquote { border-left:3px solid var(--acc); margin:12px 0; padding:6px 14px; color:var(--muted); }
@media (max-width:760px) {
  .wrap { display:block; }
  nav { position:static; width:auto; height:auto; border-right:0; border-bottom:1px solid var(--line);
    display:flex; gap:6px; overflow-x:auto; }
  main { padding:16px; }
}
</style></head>
<body>
<header>Wumin<span>Py</span> 文档 · 离线版</header>
<div class="wrap">
<nav>__NAV__</nav>
<main>__MAIN__</main>
</div>
<script>
function show() {
  var id = (location.hash || '#p0').slice(1);
  var pages = document.querySelectorAll('.page');
  for (var i = 0; i < pages.length; i++) pages[i].classList.remove('active');
  var el = document.getElementById(id) || document.getElementById('p0');
  if (el) el.classList.add('active');
  window.scrollTo(0, 0);
}
window.addEventListener('hashchange', show);
window.addEventListener('DOMContentLoaded', show);
</script>
</body></html>""").replace("__NAV__", "\n".join(nav)).replace("__MAIN__", "\n".join(pages))

    os.makedirs(OUT_DIR, exist_ok=True)
    with open(OUT_FILE, "w", encoding="utf-8") as fh:
        fh.write(doc)
    print("built %s (%d pages, %.0f KB)" % (
        OUT_FILE, len(pages), os.path.getsize(OUT_FILE) / 1024))


if __name__ == "__main__":
    main()
