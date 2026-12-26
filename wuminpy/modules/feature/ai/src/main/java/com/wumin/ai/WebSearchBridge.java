package com.wumin.ai;

import com.wumin.logger.AppLog;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Locale;

/**
 * Web 搜索与抓取桥接
 * <p>
 * 为 AI Agent 提供网络搜索和网页内容抓取能力。
 * - web_search: 使用 DuckDuckGo HTML 搜索（无需 API Key）
 * - web_fetch: 下载网页并提取纯文本
 */
public class WebSearchBridge {
    private static final String TAG = "WebSearchBridge";
    private static final int TIMEOUT_MS = 15_000;
    private static final int MAX_RESULTS = 8;
    private static final int MAX_FETCH_CHARS = 30_000;

    /**
     * 搜索网页（使用 DuckDuckGo HTML 搜索，Lite 作为回退）
     *
     * @param query 搜索关键词
     * @param maxResults 最大结果数（<=0 时使用默认 8）
     * @return 搜索结果
     */
    public static String webSearch(String query, int maxResults) {
        if (query == null || query.trim().isEmpty()) {
            return "ERROR: 搜索关键词不能为空";
        }

        int limit = Math.min(maxResults > 0 ? maxResults : MAX_RESULTS, 10);
        String result;

        // ── 主通道: DuckDuckGo HTML ────────────────────────────
        result = _searchDuckDuckGoHTML(query, limit);
        if (result != null && !result.startsWith("ERROR") && !result.startsWith("未找到")) {
            return result;
        }

        // ── 回退: DuckDuckGo Lite（更简洁，CAPTCHA 概率更低） ──
        String liteResult = _searchDuckDuckGoLite(query, limit);
        if (liteResult != null && !liteResult.startsWith("ERROR") && !liteResult.startsWith("未找到")) {
            return liteResult;
        }

        // ── 两个都失败了，返回最有信息的结果 ──────────────────
        if (result != null) return result;
        return liteResult != null ? liteResult : "ERROR: 搜索失败";
    }

    /** 搜索（使用默认结果数） */
    public static String webSearch(String query) {
        return webSearch(query, MAX_RESULTS);
    }

    /**
     * 抓取网页内容并提取纯文本
     *
     * @param urlStr 目标 URL
     * @return 提取的纯文本内容（截断到 30000 字符）
     */
    public static String webFetch(String urlStr) {
        if (urlStr == null || urlStr.trim().isEmpty()) {
            return "ERROR: URL 不能为空";
        }

        if (!urlStr.startsWith("http://") && !urlStr.startsWith("https://")) {
            return "ERROR: 不支持的协议，仅支持 http/https";
        }

        try {
            URL url = new URL(urlStr);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            conn.setInstanceFollowRedirects(true);

            // 检查内容类型，跳过非文本/HTML内容
            String contentType = conn.getContentType();
            if (contentType != null) {
                String lower = contentType.toLowerCase(Locale.ROOT);
                if (lower.contains("image/") || lower.contains("video/") ||
                        lower.contains("audio/") || lower.contains("application/")) {
                    return "ERROR: 不支持的内容类型: " + contentType;
                }
            }

            StringBuilder raw = new StringBuilder();
            String encoding = "UTF-8";
            // 尝试从 content-type 获取编码
            if (contentType != null && contentType.contains("charset=")) {
                String[] parts = contentType.split("charset=");
                if (parts.length > 1) {
                    encoding = parts[1].trim().split(";")[0].trim();
                }
            }

            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), encoding))) {
                String line;
                while ((line = br.readLine()) != null && raw.length() < MAX_FETCH_CHARS * 2) {
                    raw.append(line).append("\n");
                }
            }
            conn.disconnect();

            String html = raw.toString();
            String text = extractText(html);

            if (text.length() > MAX_FETCH_CHARS) {
                text = text.substring(0, MAX_FETCH_CHARS) + "\n... (内容过长，已截断)";
            }

            if (text.trim().isEmpty()) {
                return "(页面内容为空)";
            }

            return text;

        } catch (java.net.SocketTimeoutException e) {
            return "ERROR: 请求超时 (" + TIMEOUT_MS / 1000 + "s)";
        } catch (java.io.FileNotFoundException e) {
            return "ERROR: 页面不存在 (404)";
        } catch (Exception e) {
            AppLog.e(TAG, "webFetch error: " + urlStr, e);
            return "ERROR: 抓取失败 - " + e.getMessage();
        }
    }

    // ── HTML 解析辅助方法 ──────────────────────────────────────

    /** DuckDuckGo HTML 搜索（主通道） */
    private static String _searchDuckDuckGoHTML(String query, int limit) {
        try {
            String encodedQuery = URLEncoder.encode(query, "UTF-8");
            String searchUrl = "https://html.duckduckgo.com/html/?q=" + encodedQuery;

            URL url = new URL(searchUrl);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");

            StringBuilder html = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    html.append(line).append("\n");
                }
            }
            conn.disconnect();

            return parseDuckDuckGoResults(html.toString(), limit);

        } catch (Exception e) {
            AppLog.e(TAG, "DuckDuckGo HTML search error: " + query, e);
            return "ERROR: " + e.getMessage();
        }
    }

    /** DuckDuckGo Lite 搜索（回退通道，更轻量，CAPTCHA 概率更低） */
    private static String _searchDuckDuckGoLite(String query, int limit) {
        try {
            String encodedQuery = URLEncoder.encode(query, "UTF-8");
            String searchUrl = "https://lite.duckduckgo.com/lite/?q=" + encodedQuery;

            URL url = new URL(searchUrl);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            conn.setInstanceFollowRedirects(true);

            StringBuilder html = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    html.append(line).append("\n");
                }
            }
            conn.disconnect();

            return parseLiteResults(html.toString(), limit);

        } catch (Exception e) {
            AppLog.e(TAG, "DuckDuckGo Lite search error: " + query, e);
            return "ERROR: " + e.getMessage();
        }
    }

    /**
     * 解析 DuckDuckGo Lite 搜索结果
     * Lite 页面结构: <a href="URL" rel="nofollow">Title</a><br><span>Description</span>
     */
    private static String parseLiteResults(String html, int maxResults) {
        List<String> results = new ArrayList<>();

        // Lite 格式: <a[^>]*href="(https?://[^"]+)"[^>]*>([^<]+)</a>
        // 后面跟 <span class="link-text">URL</span> 和描述文本
        Pattern linkPattern = Pattern.compile(
                "<a[^>]*href=\"(https?://[^\"]+)\"[^>]*rel=\"nofollow\"[^>]*>([^<]+)</a>" +
                        "[\\s\\S]*?<span[^>]*class=\"[^\"]*link-text[^\"]*\"[^>]*>([^<]*)</span>" +
                        "[\\s\\S]*?<td[^>]*class=\"[^\"]*result-snippet[^\"]*\"[^>]*>([^<]*)",
                Pattern.CASE_INSENSITIVE);

        Matcher matcher = linkPattern.matcher(html);
        while (matcher.find() && results.size() < maxResults) {
            String url = decodeHtml(matcher.group(1).trim());
            String title = decodeHtml(matcher.group(2).trim());
            String linkText = matcher.group(3) != null ? decodeHtml(matcher.group(3).trim()) : "";
            String snippet = matcher.group(4) != null ? decodeHtml(matcher.group(4).trim()) : "";

            if (!url.isEmpty() && !title.isEmpty() && !url.contains("duckduckgo.com")) {
                String desc = snippet.isEmpty() ? linkText : snippet;
                results.add(formatResult(title, url, desc));
            }
        }

        // 备选 Lite 匹配：更宽松的模式
        if (results.isEmpty()) {
            Pattern simplePattern = Pattern.compile(
                    "<a[^>]*href=\"(https?://[^\"]+)\"[^>]*>([^<]+)</a>" +
                            "[\\s\\S]{0,500}?<td[^>]*>\\s*([^<]{5,200}?)\\s*</td>",
                    Pattern.CASE_INSENSITIVE);
            matcher = simplePattern.matcher(html);
            while (matcher.find() && results.size() < maxResults) {
                String url = decodeHtml(matcher.group(1).trim());
                String title = decodeHtml(matcher.group(2).trim());
                String snippet = decodeHtml(matcher.group(3).trim());
                if (!url.isEmpty() && !title.isEmpty() && !url.contains("duckduckgo.com")) {
                    results.add(formatResult(title, url, snippet));
                }
            }
        }

        return results.isEmpty() ? "未找到搜索结果（请稍后重试）"
                : String.join("\n---\n", results);
    }

    /**
     * 解析 DuckDuckGo HTML 搜索结果
     */
    private static String parseDuckDuckGoResults(String html, int maxResults) {
        List<String> results = new ArrayList<>();

        // 匹配每个搜索结果块: <a rel="nofollow" class="result__a" href="URL">Title</a>
        // 以及随后的摘要: <a class="result__snippet">Snippet</a>
        Pattern resultPattern = Pattern.compile(
                "<a[^>]*rel=\"nofollow\"[^>]*class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>([^<]+)</a>" +
                        "[\\s\\S]*?<a[^>]*class=\"result__snippet\"[^>]*>([^<]+)</a>",
                Pattern.CASE_INSENSITIVE);

        // 备选：匹配更宽松的模式
        Pattern altPattern = Pattern.compile(
                "<a[^>]*class=\"[^\"]*result__a[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>([^<]+)</a>" +
                        "[\\s\\S]*?class=\"[^\"]*result__snippet[^\"]*\"[^>]*>([^<]+)",
                Pattern.CASE_INSENSITIVE);

        Matcher matcher = resultPattern.matcher(html);
        boolean found = false;

        while (matcher.find() && results.size() < maxResults) {
            String url = decodeHtml(matcher.group(1).trim());
            String title = decodeHtml(matcher.group(2).trim());
            String snippet = decodeHtml(matcher.group(3).trim());

            if (!url.isEmpty() && !title.isEmpty()) {
                results.add(formatResult(title, url, snippet));
                found = true;
            }
        }

        // 备选模式
        if (!found) {
            matcher = altPattern.matcher(html);
            while (matcher.find() && results.size() < maxResults) {
                String url = decodeHtml(matcher.group(1).trim());
                String title = decodeHtml(matcher.group(2).trim());
                String snippet = decodeHtml(matcher.group(3).trim());
                if (!url.isEmpty() && !title.isEmpty()) {
                    results.add(formatResult(title, url, snippet));
                    found = true;
                }
            }
        }

        if (results.isEmpty()) {
            // 最后的备选：简单提取所有链接
            Pattern simplePattern = Pattern.compile(
                    "<a[^>]*href=\"(https?://[^\"]+)\"[^>]*class=\"[^\"]*result[^\"]*\"[^>]*>([^<]+)</a>",
                    Pattern.CASE_INSENSITIVE);
            matcher = simplePattern.matcher(html);
            while (matcher.find() && results.size() < maxResults) {
                String url = matcher.group(1).trim();
                String title = decodeHtml(matcher.group(2).trim());
                if (!url.isEmpty() && !title.isEmpty() && !url.contains("duckduckgo.com")) {
                    results.add("🔗 " + title + "\n" + url + "\n");
                }
            }
        }

        return results.isEmpty() ? "未找到搜索结果（DuckDuckGo 可能限制了请求，请稍后重试）"
                : String.join("\n---\n", results);
    }

    private static String formatResult(String title, String url, String snippet) {
        return "🔗 " + title + "\n" + url + "\n" +
                (snippet.isEmpty() ? "" : "📝 " + snippet);
    }

    /**
     * 从 HTML 提取纯文本（简化版）
     */
    private static String extractText(String html) {
        if (html == null || html.isEmpty()) return "";

        // 移除 script 和 style 标签
        html = html.replaceAll("(?is)<script[^>]*>.*?</script>", " ");
        html = html.replaceAll("(?is)<style[^>]*>.*?</style>", " ");
        html = html.replaceAll("(?is)<noscript[^>]*>.*?</noscript>", " ");

        // 移除 HTML 注释
        html = html.replaceAll("<!--.*?-->", " ");

        // 将常见块级标签替换为换行
        html = html.replaceAll("(?i)</?(div|p|h[1-6]|li|tr|br|hr|article|section|header|footer|nav|main)[^>]*>", "\n");

        // 移除所有剩余的 HTML 标签
        html = html.replaceAll("<[^>]+>", " ");

        // 解码 HTML 实体
        html = decodeHtml(html);

        // 清理空白
        html = html.replaceAll("&nbsp;", " ");
        html = html.replaceAll("\\s{3,}", "\n\n");
        html = html.replaceAll("(?m)^[ \t]+", "");
        html = html.replaceAll("(?m)\n{3,}", "\n\n");

        return html.trim();
    }

    /**
     * 解码 HTML 实体
     */
    private static String decodeHtml(String text) {
        if (text == null) return "";
        return text
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&#x27;", "'")
                .replace("&apos;", "'")
                .replace("&#x2F;", "/")
                .replaceAll("&#(\\d+);", "")
                .replaceAll("&#[xX]([0-9a-fA-F]+);", "");
    }
}
