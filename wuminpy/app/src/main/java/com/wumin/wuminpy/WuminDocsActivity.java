package com.wumin.wuminpy;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.activity.OnBackPressedCallback;
import androidx.core.content.ContextCompat;

import com.wumin.core.ui.BaseHostActivity;
import com.wumin.wuminpy.databinding.ActivityWuminDocsBinding;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * WuminPy 离线文档页：从 APK 的 {@code assets/docs-site} 加载 MkDocs Material 静态站。
 *
 * <p>资源通过内存中的虚拟 HTTPS origin 提供，不依赖网络或本机 HTTP 服务；
 * 这样 Material 的搜索 worker、DOM Storage 等按正常网站语义工作。</p>
 *
 * <p>文档配色跟随 App 当前生效的 Accent / Bg 预设：从已经叠加 overlay 的 Activity
 * 主题解析实际颜色，在页面加载完成后注入对应 scheme 和 CSS 令牌。页面加载完成前
 * WebView 保持透明，避免先闪一下默认主题。</p>
 */
public class WuminDocsActivity extends BaseHostActivity {

    private static final String TAG = "WuminDocs";
    private static final String DOCS_HOST = "docs.wuminpy.local";
    private static final String DOCS_ORIGIN = "https://" + DOCS_HOST + "/";
    private static final String DOCS_ENTRY = DOCS_ORIGIN + "index.html";
    private static final String ASSET_ROOT = "docs-site/";

    private ActivityWuminDocsBinding binding;
    private WebView webView;
    private ThemePalette docsTheme;
    private boolean firstPageShown;
    private boolean loadFailed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 必须在任何 HTML 请求前固定这一页的主题快照；配色变化由 ThemeReloader 重建 Activity。
        docsTheme = readThemePalette();
        binding = ActivityWuminDocsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        applyPageChrome();

        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true);
        }

        // 顶部大返回按钮直接退出文档中心；系统返回键仍交给 handleBack() 逐级回退站内历史。
        binding.docsBack.setOnClickListener(v -> finish());
        binding.docsRetry.setOnClickListener(v -> retryLoad());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleBack();
            }
        });

        webView = binding.webView;
        int surface = themeColor(com.google.android.material.R.attr.colorSurface);
        webView.setBackgroundColor(surface);
        configureWebView();
        webView.loadUrl(DOCS_ENTRY);
    }

    @SuppressLint("SetJavaScriptEnabled")
    @SuppressWarnings("deprecation")
    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setSupportZoom(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        // 配色由 App 显式注入，禁止 WebView 再按系统算法反色或压暗文档。
        if (Build.VERSION.SDK_INT >= 33) {
            settings.setAlgorithmicDarkeningAllowed(false);
        } else if (Build.VERSION.SDK_INT >= 29) {
            settings.setForceDark(WebSettings.FORCE_DARK_OFF);
        }

        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new DocsClient());
    }

    private void handleBack() {
        if (webView != null) {
            if (webView.canGoBack()) {
                webView.goBack();
                return;
            }
            // 虚拟 HTTPS origin 由 shouldInterceptRequest 在内存中响应；部分旧 WebView 会
            // 把这里的真实前进/后退历史判成 canGoBack=false（copyBackForwardList 仍有两项）。
            // 这时交给页面 history.back()，它按同一份历史表回到上一页。
            WebBackForwardList history = webView.copyBackForwardList();
            if (history != null && history.getCurrentIndex() > 0) {
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "handleBack via history.back(), index=" + history.getCurrentIndex());
                }
                webView.evaluateJavascript("history.back()", null);
                return;
            }
        }
        finish();
    }

    private void retryLoad() {
        if (binding == null || webView == null) return;
        loadFailed = false;
        binding.docsError.setVisibility(View.GONE);
        binding.docsProgress.setVisibility(View.VISIBLE);
        webView.loadUrl(DOCS_ENTRY);
    }

    private void showLoadError() {
        loadFailed = true;
        if (binding == null) return;
        binding.docsProgress.setVisibility(View.GONE);
        binding.docsError.setVisibility(View.VISIBLE);
    }

    private void onDocsPageFinished() {
        if (binding == null || webView == null || loadFailed) return;
        binding.docsProgress.setVisibility(View.GONE);
        webView.evaluateJavascript(buildThemeScript(), value -> runOnUiThread(() -> {
            if (binding == null || webView == null) return;
            binding.docsProgress.setVisibility(View.GONE);
            if (!firstPageShown) {
                firstPageShown = true;
                webView.setVisibility(View.VISIBLE);
                webView.setAlpha(0f);
                webView.animate().alpha(1f).setDuration(140).start();
            }
        }));
    }

    private final class DocsClient extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (uri != null && "https".equalsIgnoreCase(uri.getScheme())
                    && DOCS_HOST.equalsIgnoreCase(uri.getHost())) {
                return serveDocsAsset(uri);
            }
            return super.shouldInterceptRequest(view, request);
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return openExternalIfNeeded(request.getUrl());
        }

        @Override
        public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
            loadFailed = false;
            if (binding != null) binding.docsProgress.setVisibility(View.VISIBLE);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            onDocsPageFinished();
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request != null && request.isForMainFrame()) {
                Log.w(TAG, "Docs load failed: " + error.getDescription());
                showLoadError();
            }
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                        WebResourceResponse errorResponse) {
            if (request != null && request.isForMainFrame()
                    && errorResponse != null && errorResponse.getStatusCode() >= 400) {
                Log.w(TAG, "Docs asset HTTP " + errorResponse.getStatusCode() + ": " + request.getUrl());
                showLoadError();
            }
        }
    }

    private boolean openExternalIfNeeded(@Nullable Uri uri) {
        if (uri == null || uri.getScheme() == null) return true;
        String scheme = uri.getScheme();
        if (("https".equalsIgnoreCase(scheme)) && DOCS_HOST.equalsIgnoreCase(uri.getHost())) {
            return false;
        }
        if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)
                || "mailto".equalsIgnoreCase(scheme)) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (ActivityNotFoundException e) {
                Toast.makeText(this, "没有可打开此链接的应用", Toast.LENGTH_SHORT).show();
            }
        }
        return true;
    }

    private WebResourceResponse serveDocsAsset(Uri uri) {
        String relative = uri.getPath();
        if (relative == null) relative = "/";
        while (relative.startsWith("/")) relative = relative.substring(1);
        if (relative.isEmpty() || relative.endsWith("/")) {
            relative += "index.html";
        } else if (!relative.contains(".")) {
            relative += "/index.html";
        }
        if (relative.contains("..") || relative.contains("\\") || relative.indexOf('\0') >= 0) {
            return notFound();
        }

        String mime = guessMimeType(relative);
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store, no-cache, must-revalidate");
        headers.put("Pragma", "no-cache");
        headers.put("X-Content-Type-Options", "nosniff");
        try {
            InputStream stream = getAssets().open(ASSET_ROOT + relative);
            if ("text/html".equals(mime)) {
                try {
                    byte[] raw = readFully(stream);
                    return new WebResourceResponse(mime, "utf-8", 200, "OK", headers,
                            new ByteArrayInputStream(applyEarlyTheme(raw)));
                } finally {
                    stream.close();
                }
            }
            return new WebResourceResponse(mime, isTextMime(mime) ? "utf-8" : null,
                    200, "OK", headers, stream);
        } catch (IOException e) {
            Log.w(TAG, "Missing offline docs asset: " + relative);
            return notFound();
        }
    }

    private static byte[] readFully(InputStream stream) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = stream.read(buffer)) != -1) {
            out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }

    private WebResourceResponse notFound() {
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", headers,
                new ByteArrayInputStream("Not found".getBytes(StandardCharsets.UTF_8)));
    }

    private static String guessMimeType(String path) {
        String lower = path.toLowerCase(Locale.US);
        int dot = lower.lastIndexOf('.');
        String ext = dot >= 0 ? lower.substring(dot + 1) : "";
        switch (ext) {
            case "html":
            case "htm":
                return "text/html";
            case "css":
                return "text/css";
            case "js":
            case "mjs":
                return "application/javascript";
            case "json":
            case "map":
                return "application/json";
            case "xml":
                return "application/xml";
            case "svg":
                return "image/svg+xml";
            case "png":
                return "image/png";
            case "webp":
                return "image/webp";
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "gif":
                return "image/gif";
            case "ico":
                return "image/x-icon";
            case "woff":
                return "font/woff";
            case "woff2":
                return "font/woff2";
            case "ttf":
                return "font/ttf";
            case "txt":
                return "text/plain";
            case "wasm":
                return "application/wasm";
            default:
                return "application/octet-stream";
        }
    }

    private static boolean isTextMime(String mime) {
        return mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json")
                || mime.contains("xml") || mime.contains("svg");
    }

    /**
     * 读取当前 Activity 实际生效的角色。首帧 CSS、加载后脚本都用这同一份快照，
     * 避免两处各自解析主题而产生一瞬间的色差。
     */
    private ThemePalette readThemePalette() {
        int surface = themeColor(com.google.android.material.R.attr.colorSurface);
        boolean dark = isDarkColor(surface);
        int onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface);
        int surfaceContainer = themeColor(
                com.google.android.material.R.attr.colorSurfaceContainer);
        int surfaceContainerHigh = themeColor(
                com.google.android.material.R.attr.colorSurfaceContainerHigh);
        int onPrimaryContainer = themeColor(
                com.google.android.material.R.attr.colorOnPrimaryContainer);
        int primary = themeColor(androidx.appcompat.R.attr.colorPrimary);
        int onPrimary = themeColor(com.google.android.material.R.attr.colorOnPrimary);
        int primaryContainer = themeColor(com.google.android.material.R.attr.colorPrimaryContainer);
        int secondary = themeColor(com.google.android.material.R.attr.colorSecondary);
        int secondaryContainer = themeColor(com.google.android.material.R.attr.colorSecondaryContainer);
        int onSecondaryContainer = themeColor(
                com.google.android.material.R.attr.colorOnSecondaryContainer);
        int tertiary = themeColor(com.google.android.material.R.attr.colorTertiary);
        int tertiaryContainer = themeColor(com.google.android.material.R.attr.colorTertiaryContainer);
        int onTertiaryContainer = themeColor(
                com.google.android.material.R.attr.colorOnTertiaryContainer);
        int error = themeColor(androidx.appcompat.R.attr.colorError);
        int onError = themeColor(com.google.android.material.R.attr.colorOnError);
        int surfaceVariant = themeColor(com.google.android.material.R.attr.colorSurfaceVariant);
        int onSurfaceVariant = themeColor(
                com.google.android.material.R.attr.colorOnSurfaceVariant);
        int outline = themeColor(com.google.android.material.R.attr.colorOutline);

        Map<String, String> vars = new LinkedHashMap<>();
        putThemeColor(vars, "--wumin-primary", primary);
        putThemeColor(vars, "--wumin-on-primary", onPrimary);
        putThemeColor(vars, "--wumin-primary-container", primaryContainer);
        putThemeColor(vars, "--wumin-on-primary-container", onPrimaryContainer);
        putThemeColor(vars, "--wumin-secondary", secondary);
        putThemeColor(vars, "--wumin-secondary-container", secondaryContainer);
        putThemeColor(vars, "--wumin-on-secondary-container", onSecondaryContainer);
        putThemeColor(vars, "--wumin-tertiary", tertiary);
        putThemeColor(vars, "--wumin-tertiary-container", tertiaryContainer);
        putThemeColor(vars, "--wumin-on-tertiary-container", onTertiaryContainer);
        putThemeColor(vars, "--wumin-error", error);
        putThemeColor(vars, "--wumin-on-error", onError);
        vars.put("--wumin-background", cssColor(surface));
        putThemeColor(vars, "--wumin-surface", surface);
        putThemeColor(vars, "--wumin-surface-container", surfaceContainer);
        putThemeColor(vars, "--wumin-surface-container-high", surfaceContainerHigh);
        putThemeColor(vars, "--wumin-on-surface", onSurface);
        putThemeColor(vars, "--wumin-surface-variant", surfaceVariant);
        putThemeColor(vars, "--wumin-on-surface-variant", onSurfaceVariant);
        putThemeColor(vars, "--wumin-outline", outline);
        vars.put("--wumin-outline-alpha",
                String.format(Locale.US, "%.3f", Color.alpha(outline) / 255.0));
        vars.put("--wumin-code-bg", cssColor(dark ? surfaceContainerHigh : surfaceContainer));
        vars.put("--wumin-code-fg", cssColor(onSurface));

        // 页脚跟随主色/背景，而不是永远保留默认玫红深底。
        int footerBg = dark ? surfaceContainer : onPrimaryContainer;
        vars.put("--wumin-footer-bg", cssColor(footerBg));
        vars.put("--wumin-footer-bg-dark", cssColor(scaleColor(footerBg, 0.8f)));

        return new ThemePalette(dark, dark ? "slate" : "default", vars);
    }

    private static final class ThemePalette {
        final boolean dark;
        final String scheme;
        final Map<String, String> vars;

        ThemePalette(boolean dark, String scheme, Map<String, String> vars) {
            this.dark = dark;
            this.scheme = scheme;
            this.vars = vars;
        }
    }

    /**
     * 把主题写进 HTML 响应本身：在解析 body 前就设置正确的 scheme 与首页类名，
     * 在 head 末尾预置主题变量并锁定 Material 的 palette 读取。静态站默认是玫红，
     * 如果等 onPageFinished 才 evaluateJavascript，站内跳转会先画出一帧玫红再变回 App 主题。
     */
    private byte[] applyEarlyTheme(byte[] raw) {
        if (docsTheme == null) return raw;
        String html = new String(raw, StandardCharsets.UTF_8);
        String bodyDefault = "<body dir=\"ltr\" data-md-color-scheme=\"default\"";
        if (!html.contains("</head>") || !html.contains(bodyDefault)) return raw;

        html = html.replace(bodyDefault,
                "<body dir=\"ltr\" data-md-color-scheme=\"" + docsTheme.scheme + "\"");
        if (html.contains("wumin-hero wumin-hero--app")) {
            html = html.replace("<article class=\"md-content__inner md-typeset\">",
                    "<article class=\"md-content__inner md-typeset wumin-home\">");
        }
        return html.replace("</head>", buildEarlyThemeHead() + "\n  </head>")
                .getBytes(StandardCharsets.UTF_8);
    }

    /** 首帧主题：App 自己的 token 覆盖静态 Rose/Cream，同时让 Material 的 palette 始终读到当前档。 */
    private String buildEarlyThemeHead() {
        StringBuilder style = new StringBuilder(
                "<style id=\"wumin-app-theme-early\">\n:root,body{color-scheme:")
                .append(docsTheme.dark ? "dark" : "light").append(';');
        for (Map.Entry<String, String> entry : docsTheme.vars.entrySet()) {
            style.append(entry.getKey()).append(':').append(entry.getValue()).append(" !important;");
        }
        style.append("}\n.md-header__option{display:none !important;}\n</style>\n");

        String palette = "{\"index\":" + (docsTheme.dark ? 1 : 0)
                + ",\"color\":{\"scheme\":\"" + docsTheme.scheme + "\",\"media\":\""
                + (docsTheme.dark ? "(prefers-color-scheme: dark)" : "(prefers-color-scheme: light)")
                + "\",\"primary\":\"custom\",\"accent\":\"custom\"}}";
        return style
                .append("<script id=\"wumin-app-theme-early-boot\">(function(){")
                .append("var r=document.documentElement;r.classList.add('wumin-app-docs');")
                .append("var g=window.__md_get;if(typeof g==='function'){")
                .append("window.__md_get=function(k){if(k==='__palette'){return ")
                .append(palette)
                .append(";}return g.apply(this,arguments);};}")
                .append("})();</script>")
                .toString();
    }

    /**
     * 生成页面加载后的脚本：切换 Material palette，并把同一份主题角色写入 --wumin-* 令牌。
     * 文档的 --md-* 变量继续引用这些令牌，因此所有 Material 组件一起换色。
     */
    private String buildThemeScript() {
        ThemePalette theme = docsTheme != null ? docsTheme : readThemePalette();
        StringBuilder data = new StringBuilder("{\"scheme\":\"")
                .append(theme.scheme).append("\",\"vars\":{");
        boolean first = true;
        for (Map.Entry<String, String> entry : theme.vars.entrySet()) {
            if (!first) data.append(',');
            first = false;
            data.append('"').append(entry.getKey()).append("\":\"").append(entry.getValue()).append('"');
        }
        data.append("}}");

        return "(function(){var T=" + data + ";try{"
                + "var root=document.documentElement,head=document.head||root;"
                + "var inner=document.querySelector('.md-content__inner');"
                + "if(inner&&document.querySelector('.wumin-hero')){inner.classList.add('wumin-home');}"
                + "var current=document.body?document.body.getAttribute('data-md-color-scheme'):null;"
                + "if(!current){current=root.getAttribute('data-md-color-scheme');}"
                + "if(current!==T.scheme){var radio=document.getElementById(T.scheme==='slate'?'__palette_1':'__palette_0');if(radio){radio.click();}}"
                + "var css='[data-md-color-scheme=\"'+T.scheme+'\"]{';"
                + "for(var k in T.vars){if(Object.prototype.hasOwnProperty.call(T.vars,k)){css+=k+':'+T.vars[k]+' !important;';}}"
                + "css+='}';"
                // App 自己的主题入口是配色方案；隐藏网页内切换，避免与 App 主题分叉。
                + "css+='.md-header__option{display:none !important;}';"
                + "var style=document.getElementById('wumin-app-theme');"
                + "if(!style){style=document.createElement('style');style.id='wumin-app-theme';head.appendChild(style);}"
                + "style.textContent=css;"
                + "root.classList.add('wumin-app-docs');"
                // Material 9.8 把行选择按钮标题硬编码为英文；App 内统一成中文提示。
                + "var selects=document.querySelectorAll('.md-code__button[data-md-type=\"select\"]');"
                + "for(var ci=0;ci<selects.length;ci++){selects[ci].setAttribute('title','选择代码行');selects[ci].setAttribute('aria-label','选择代码行');}"
                + "root.style.setProperty('color-scheme',T.scheme==='slate'?'dark':'light');"
                + "}catch(e){}})();";
    }

    /** 只解析 Activity 当前主题里真实生效的颜色；不在 Java 中另写一份主题色。 */
    private int themeColor(int attr) {
        TypedValue value = new TypedValue();
        if (!getTheme().resolveAttribute(attr, value, true)) return Color.TRANSPARENT;
        try {
            if (value.resourceId != 0) return ContextCompat.getColor(this, value.resourceId);
            return value.data;
        } catch (RuntimeException e) {
            return Color.TRANSPARENT;
        }
    }

    private static boolean isDarkColor(int color) {
        double luminance = (0.2126 * Color.red(color) + 0.7152 * Color.green(color)
                + 0.0722 * Color.blue(color)) / 255.0;
        return luminance < 0.5;
    }

    private static String cssColor(int color) {
        int alpha = Color.alpha(color);
        int red = Color.red(color);
        int green = Color.green(color);
        int blue = Color.blue(color);
        if (alpha == 255) {
            return String.format(Locale.US, "#%02X%02X%02X", red, green, blue);
        }
        return String.format(Locale.US, "rgba(%d,%d,%d,%.3f)", red, green, blue, alpha / 255.0);
    }

    private static String cssRgb(int color) {
        return Color.red(color) + ", " + Color.green(color) + ", " + Color.blue(color);
    }

    private static void putThemeColor(Map<String, String> vars, String token, int color) {
        vars.put(token, cssColor(color));
        vars.put(token + "-rgb", cssRgb(color));
    }

    private static int scaleColor(int color, float factor) {
        return Color.rgb(
                Math.min(255, Math.round(Color.red(color) * factor)),
                Math.min(255, Math.round(Color.green(color) * factor)),
                Math.min(255, Math.round(Color.blue(color) * factor)));
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.animate().cancel();
            webView.stopLoading();
            webView.setWebChromeClient(null);
            webView.destroy();
            webView = null;
        }
        binding = null;
        super.onDestroy();
    }
}
