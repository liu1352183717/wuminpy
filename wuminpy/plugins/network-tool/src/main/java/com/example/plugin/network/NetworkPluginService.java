package com.example.plugin.network;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.wumin.plugin.sdk.AbstractPluginService;
import com.wumin.plugin.sdk.PluginConstants;
import com.wumin.plugin.sdk.PluginInfo;
import com.wumin.plugin.sdk.PluginMethodDispatcher;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * 网络工具插件 — 独立安装 APK (apk_native, AIDL IPC)。
 *
 * <h3>功能</h3>
 * <ul>
 *   <li>HTTP GET / POST 请求（支持自定义 headers）</li>
 *   <li>文件下载（带进度回调事件）</li>
 *   <li>DNS 解析</li>
 *   <li>Ping / TCP 连通性测试</li>
 *   <li>并发请求（多 URL 同时请求）</li>
 *   <li>剪贴板 → 上传 / 下载 → 剪贴板 联动</li>
 * </ul>
 *
 * <h3>Python 调用示例</h3>
 * <pre>
 *   net = load_plugin("com.example.network")
 *
 *   # GET 请求
 *   r = net.http_get(url="https://httpbin.org/get")
 *   print(r.status_code, r.body[:200])
 *
 *   # POST JSON
 *   r = net.http_post(url="https://httpbin.org/post",
 *                     body='{"hello":"world"}',
 *                     content_type="application/json")
 *
 *   # DNS 解析
 *   r = net.dns_lookup(hostname="www.baidu.com")
 *   # → {"hostname": "...", "addresses": ["x.x.x.x", ...]}
 *
 *   # 连通性测试
 *   r = net.tcp_test(host="www.baidu.com", port=80, timeout_ms=3000)
 *   # → {"reachable": true, "latency_ms": 45}
 *
 *   # 下载文件
 *   r = net.download(url="https://example.com/file.zip",
 *                     save_path="/sdcard/file.zip")
 * </pre>
 */
public class NetworkPluginService extends AbstractPluginService {

    private static final String TAG = "NetworkPlugin";
    private static final java.util.concurrent.ExecutorService sIoPool =
            java.util.concurrent.Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "Network-IO");
                t.setDaemon(true);
                return t;
            });
    private static final int CONNECT_TIMEOUT = 15000;
    private static final int READ_TIMEOUT = 30000;
    private static final int MAX_REDIRECTS = 5;

    private Handler mHandler;
    private int mHeartbeatCount;
    private boolean mActivated;

    // 下载任务追踪: downloadId → DownloadState
    private final ConcurrentHashMap<String, DownloadState> mDownloads = new ConcurrentHashMap<>();
    private final AtomicInteger mDownloadSeq = new AtomicInteger(0);

    private static class DownloadState {
        String url;
        String savePath;
        long totalBytes;
        long downloadedBytes;
        boolean done;
        String error;
    }

    // ── 方法分发器 ──────────────────────────────────────────────

    private final PluginMethodDispatcher dispatcher = new PluginMethodDispatcher()

            // ─── 基本方法 ─────────────────────────────────
            .on("ping", params -> {
                Bundle r = new Bundle();
                r.putString("pong", params.getString("msg", ""));
                r.putInt("protocol_version", PluginConstants.PROTOCOL_VERSION);
                r.putInt("pid", android.os.Process.myPid());
                return r;
            })
            .on("echo", params -> {
                Bundle r = new Bundle();
                r.putString("echo", params.getString("msg", ""));
                r.putString("from", "NetworkPlugin");
                r.putInt("protocol_version", PluginConstants.PROTOCOL_VERSION);
                return r;
            })
            .on("add", params -> {
                Bundle r = new Bundle();
                r.putInt("result", params.getInt("a", 0) + params.getInt("b", 0));
                return r;
            })
            .on("get_status", params -> {
                Bundle r = new Bundle();
                r.putBoolean("activated", mActivated);
                r.putInt("heartbeat_count", mHeartbeatCount);
                r.putInt("protocol_version", PluginConstants.PROTOCOL_VERSION);
                r.putInt("pid", android.os.Process.myPid());
                r.putInt("active_downloads", mDownloads.size());
                return r;
            })

            // ─── HTTP GET ─────────────────────────────────
            .on("http_get", params -> {
                String url = params.getString("url", "");
                if (url.isEmpty()) return error("url is required");

                Map<String, String> headers = parseHeaders(params.getString("headers"));
                try {
                    HttpResult result = httpRequest("GET", url, headers, null, null);
                    return result.toBundle();
                } catch (Exception e) {
                    Log.e(TAG, "http_get failed: " + url, e);
                    return error(e.getMessage());
                }
            })

            // ─── HTTP POST ─────────────────────────────────
            .on("http_post", params -> {
                String url = params.getString("url", "");
                if (url.isEmpty()) return error("url is required");

                String body = params.getString("body", "");
                String contentType = params.getString("content_type",
                        "application/x-www-form-urlencoded");
                Map<String, String> headers = parseHeaders(params.getString("headers"));

                try {
                    HttpResult result = httpRequest("POST", url, headers, contentType, body);
                    return result.toBundle();
                } catch (Exception e) {
                    Log.e(TAG, "http_post failed: " + url, e);
                    return error(e.getMessage());
                }
            })

            // ─── HTTP PUT / DELETE / PATCH ─────────────────
            .on("http_request", params -> {
                String method = params.getString("method", "GET").toUpperCase(Locale.ROOT);
                String url = params.getString("url", "");
                if (url.isEmpty()) return error("url is required");

                String body = params.getString("body", "");
                String contentType = params.getString("content_type", "");
                Map<String, String> headers = parseHeaders(params.getString("headers"));
                int timeoutMs = params.getInt("timeout_ms", CONNECT_TIMEOUT);

                try {
                    HttpResult result = httpRequest(method, url, headers, contentType, body);
                    return result.toBundle();
                } catch (Exception e) {
                    return error(e.getMessage());
                }
            })

            // ─── DNS 解析 ──────────────────────────────────
            .on("dns_lookup", params -> {
                String hostname = params.getString("hostname", "");
                if (hostname.isEmpty()) return error("hostname is required");

                try {
                    InetAddress[] addrs = InetAddress.getAllByName(hostname);
                    ArrayList<String> addrList = new ArrayList<>();
                    for (InetAddress a : addrs) {
                        addrList.add(a.getHostAddress());
                    }
                    Bundle r = new Bundle();
                    r.putString("hostname", hostname);
                    r.putStringArrayList("addresses", addrList);
                    r.putInt("count", addrList.size());
                    r.putBoolean("ok", true);
                    return r;
                } catch (Exception e) {
                    return error(e.getMessage());
                }
            })

            // ─── TCP 连通性测试 ────────────────────────────
            .on("tcp_test", params -> {
                String host = params.getString("host", "");
                int port = params.getInt("port", 80);
                int timeoutMs = params.getInt("timeout_ms", 5000);

                if (host.isEmpty()) return error("host is required");

                long t0 = System.currentTimeMillis();
                Bundle r = new Bundle();
                try {
                    java.net.Socket socket = new java.net.Socket();
                    socket.connect(new java.net.InetSocketAddress(host, port), timeoutMs);
                    long latency = System.currentTimeMillis() - t0;
                    socket.close();
                    r.putBoolean("reachable", true);
                    r.putLong("latency_ms", latency);
                    r.putString("host", host);
                    r.putInt("port", port);
                } catch (Exception e) {
                    r.putBoolean("reachable", false);
                    r.putString("error", e.getMessage());
                    r.putLong("latency_ms", System.currentTimeMillis() - t0);
                }
                return r;
            })

            // ─── 并发请求 ──────────────────────────────────
            .on("multi_get", params -> {
                // 参数: urls = JSON array string like '["url1","url2"]'
                String urlsJson = params.getString("urls", "[]");
                ArrayList<String> urls = new ArrayList<>();
                try {
                    org.json.JSONArray arr = new org.json.JSONArray(urlsJson);
                    for (int i = 0; i < arr.length(); i++) {
                        urls.add(arr.getString(i));
                    }
                } catch (Exception e) {
                    return error("urls must be a JSON array string");
                }

                if (urls.isEmpty()) return error("urls is empty");

                // 并发请求（每个在独立线程中）
                int total = urls.size();
                final java.util.concurrent.CountDownLatch latch =
                        new java.util.concurrent.CountDownLatch(total);
                final Map<String, Bundle> results = new ConcurrentHashMap<>();
                final long[] elapsedMs = {0};
                final long t0 = System.currentTimeMillis();

                for (int i = 0; i < total; i++) {
                    final String reqUrl = urls.get(i);
                    sIoPool.execute(() -> {
                        try {
                            HttpResult hr = httpRequest("GET", reqUrl,
                                    null, null, null);
                            results.put(reqUrl, hr.toBundle());
                        } catch (Exception e) {
                            results.put(reqUrl, error(e.getMessage()));
                        } finally {
                            latch.countDown();
                        }
                    });
                }

                try {
                    latch.await(60000, java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {}
                elapsedMs[0] = System.currentTimeMillis() - t0;

                Bundle r = new Bundle();
                r.putInt("total", total);
                r.putInt("completed", results.size());
                r.putLong("elapsed_ms", elapsedMs[0]);

                // 把结果打包成 key:url → value:resultBundle
                for (Map.Entry<String, Bundle> e : results.entrySet()) {
                    r.putBundle(e.getKey(), e.getValue());
                }
                return r;
            })

            // ─── 下载文件 ──────────────────────────────────
            .on("download", params -> {
                String url = params.getString("url", "");
                String rawSavePath = params.getString("save_path", "");
                if (url.isEmpty()) return error("url is required");

                final String savePath;
                if (rawSavePath.isEmpty()) {
                    savePath = new File(getCacheDir(),
                            "download_" + System.currentTimeMillis()).getAbsolutePath();
                } else {
                    savePath = rawSavePath;
                }

                String dlId = "dl-" + mDownloadSeq.incrementAndGet();
                DownloadState state = new DownloadState();
                state.url = url;
                state.savePath = savePath;
                mDownloads.put(dlId, state);

                // 下载在后台线程
                sIoPool.execute(() -> {
                    HttpURLConnection conn = null;
                    try {
                        conn = openConnection(url, "GET", null);
                        conn.setConnectTimeout(CONNECT_TIMEOUT);
                        conn.setReadTimeout(READ_TIMEOUT);
                        conn.connect();

                        int code = conn.getResponseCode();
                        if (code < 200 || code >= 400) {
                            state.error = "HTTP " + code;
                            state.done = true;
                            sendDownloadEvent(dlId);
                            return;
                        }

                        state.totalBytes = conn.getContentLength();
                        File outFile = new File(savePath);
                        outFile.getParentFile().mkdirs();

                        try (InputStream in = conn.getInputStream();
                             FileOutputStream out = new FileOutputStream(outFile)) {
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = in.read(buf)) != -1) {
                                out.write(buf, 0, n);
                                state.downloadedBytes += n;
                                // 每 10% 发一次进度事件
                                if (state.totalBytes > 0) {
                                    int pct = (int) (state.downloadedBytes * 100 / state.totalBytes);
                                    if (pct % 10 == 0) sendDownloadEvent(dlId);
                                }
                            }
                        }
                        state.done = true;
                        sendDownloadEvent(dlId);
                    } catch (Exception e) {
                        state.error = e.getMessage();
                        state.done = true;
                        sendDownloadEvent(dlId);
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                });

                Bundle r = new Bundle();
                r.putString("download_id", dlId);
                r.putString("url", url);
                r.putString("save_path", savePath);
                r.putBoolean("ok", true);
                return r;
            })

            // ─── 查询下载状态 ──────────────────────────────
            .on("download_status", params -> {
                String dlId = params.getString("download_id", "");
                DownloadState state = mDownloads.get(dlId);
                Bundle r = new Bundle();
                if (state == null) {
                    r.putString("error", "download not found: " + dlId);
                    return r;
                }
                r.putString("download_id", dlId);
                r.putString("url", state.url);
                r.putString("save_path", state.savePath);
                r.putLong("total_bytes", state.totalBytes);
                r.putLong("downloaded_bytes", state.downloadedBytes);
                r.putBoolean("done", state.done);
                if (state.error != null) r.putString("error", state.error);
                if (state.totalBytes > 0) {
                    r.putInt("progress_pct",
                            (int) (state.downloadedBytes * 100 / state.totalBytes));
                }
                return r;
            })

            // ─── 调用宿主服务 ──────────────────────────────
            .on("call_host", params -> {
                Bundle svcResult = requestHostService("get_app_version", new Bundle());
                Bundle r = new Bundle();
                if (svcResult != null && svcResult.containsKey("version")) {
                    r.putString("host_version", svcResult.getString("version"));
                    r.putBoolean("host_service_ok", true);
                } else {
                    r.putBoolean("host_service_ok", false);
                }
                return r;
            });

    // ── 生命周期 ─────────────────────────────────────────────────

    @Override
    public void onCreate() {
        super.onCreate();
        mHandler = new Handler(Looper.getMainLooper());
        Log.i(TAG, "Service created");
    }

    @Override
    protected void onActivate(Bundle config) {
        mActivated = true;

        int hostVersion = config.getInt(PluginConstants.KEY_PROTOCOL_VERSION, -1);
        Log.i(TAG, "已激活 pid=" + android.os.Process.myPid()
                + " protocol=" + hostVersion);

        notifyStatus(PluginConstants.STATUS_ACTIVATED,
                "NetworkPlugin 已就绪 (pid=" + android.os.Process.myPid() + ")");

        Bundle hello = new Bundle();
        hello.putString("msg", "网络工具插件已上线");
        hello.putString("plugin_type", PluginConstants.TYPE_APK_NATIVE);
        hello.putInt("pid", android.os.Process.myPid());
        sendEvent("network.hello", hello);

        startHeartbeat();
    }

    @Override
    protected void onDeactivate() {
        mActivated = false;
        stopHeartbeat();
        Log.i(TAG, "已停用, 心跳=" + mHeartbeatCount);
    }

    @Override
    protected Bundle onCall(String method, Bundle params) {
        try {
            Bundle result = dispatcher.dispatch(method, params);
            Log.d(TAG, "RPC " + method + " → ok");
            return result;
        } catch (PluginMethodDispatcher.MethodNotFoundException e) {
            Log.w(TAG, "Unknown method: " + method);
            return error("Unknown method: " + method);
        }
    }

    @Override
    protected void onPluginEvent(String eventType, Bundle data) {
        if ("demo.ping".equals(eventType)) {
            Bundle pong = new Bundle();
            pong.putString("reply", "pong from NetworkPlugin");
            pong.putInt("pid", android.os.Process.myPid());
            sendEvent("demo.pong", pong);
        }
    }

    @Override
    protected PluginInfo onGetPluginInfo() {
        PluginInfo info = new PluginInfo();
        info.pluginId = "com.example.network";
        info.pluginName = "Network Tool Plugin";
        info.versionName = "1.0.0";
        info.versionCode = 1;
        info.description = "HTTP GET/POST, download, DNS lookup, TCP test — AIDL cross-process network plugin.";
        info.author = "WuminPy Team";
        info.pluginType = PluginConstants.TYPE_APK_NATIVE;
        info.packageName = getPackageName();
        info.serviceClassName = NetworkPluginService.class.getName();
        return info;
    }

    // ── HTTP 核心 ───────────────────────────────────────────────

    private HttpResult httpRequest(String method, String url,
                                    Map<String, String> headers,
                                    String contentType, String body) throws Exception {
        HttpResult result = new HttpResult();
        result.url = url;
        result.method = method;

        HttpURLConnection conn = null;
        int redirects = 0;
        String currentUrl = url;
        String currentMethod = method;

        while (redirects <= MAX_REDIRECTS) {
            conn = openConnection(currentUrl, currentMethod, headers);
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            conn.setInstanceFollowRedirects(false);

            if (contentType != null && !contentType.isEmpty()) {
                conn.setRequestProperty("Content-Type", contentType);
            }
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }

            // 写入 body
            if (body != null && !body.isEmpty() &&
                    ("POST".equals(currentMethod) || "PUT".equals(currentMethod)
                            || "PATCH".equals(currentMethod))) {
                conn.setDoOutput(true);
                byte[] bodyBytes = body.getBytes("UTF-8");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bodyBytes);
                }
            }

            conn.connect();
            int code = conn.getResponseCode();

            // 处理重定向
            if (code >= 300 && code < 400) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location != null && redirects < MAX_REDIRECTS) {
                    // 302 重定向：GET 不传 body
                    currentUrl = location;
                    if (code == 302) currentMethod = "GET";
                    redirects++;
                    continue;
                }
            }

            result.statusCode = code;
            result.statusMessage = conn.getResponseMessage();

            // 收集响应头
            Map<String, List<String>> respHeaders = conn.getHeaderFields();
            if (respHeaders != null) {
                for (Map.Entry<String, List<String>> e : respHeaders.entrySet()) {
                    if (e.getKey() != null && !e.getValue().isEmpty()) {
                        result.responseHeaders.put(e.getKey(), e.getValue().get(0));
                    }
                }
            }

            // 读取响应体
            InputStream in = (code >= 200 && code < 400)
                    ? conn.getInputStream() : conn.getErrorStream();
            if (in != null) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    baos.write(buf, 0, n);
                }
                result.body = baos.toString("UTF-8");
                result.bodySize = result.body.length();
                in.close();
            }

            break;
        }

        if (conn != null) conn.disconnect();
        return result;
    }

    private HttpURLConnection openConnection(String url, String method,
                                              Map<String, String> headers) throws Exception {
        URL u = new URL(url);
        HttpURLConnection conn = (HttpURLConnection) u.openConnection();
        conn.setRequestMethod(method);
        conn.setRequestProperty("User-Agent",
                "WuminPy-NetworkPlugin/1.0");
        conn.setRequestProperty("Accept",
                "*/*");
        // 容忍所有 SSL 证书（内部/测试用）
        if (url.startsWith("https") && headers != null
                && "true".equals(headers.get("_skip_ssl"))) {
            trustAllCerts(conn);
        }
        return conn;
    }

    @SuppressWarnings("all")
    private void trustAllCerts(HttpURLConnection conn) throws Exception {
        TrustManager[] trustAll = new TrustManager[] {
            new X509TrustManager() {
                public void checkClientTrusted(
                        java.security.cert.X509Certificate[] c, String a) {}
                public void checkServerTrusted(
                        java.security.cert.X509Certificate[] c, String a) {}
                public java.security.cert.X509Certificate[] getAcceptedIssuers() {
                    return new java.security.cert.X509Certificate[0];
                }
            }
        };
        SSLContext sc = SSLContext.getInstance("TLS");
        sc.init(null, trustAll, new java.security.SecureRandom());
        ((HttpsURLConnection) conn).setSSLSocketFactory(sc.getSocketFactory());
        ((HttpsURLConnection) conn).setHostnameVerifier(
                (hostname, session) -> true);
    }

    // ── 下载事件 ────────────────────────────────────────────────

    private void sendDownloadEvent(String downloadId) {
        DownloadState s = mDownloads.get(downloadId);
        if (s == null) return;
        Bundle evt = new Bundle();
        evt.putString("download_id", downloadId);
        evt.putString("url", s.url);
        evt.putLong("downloaded_bytes", s.downloadedBytes);
        evt.putLong("total_bytes", s.totalBytes);
        evt.putBoolean("done", s.done);
        if (s.error != null) evt.putString("error", s.error);
        if (s.totalBytes > 0) {
            evt.putInt("progress_pct",
                    (int) (s.downloadedBytes * 100 / s.totalBytes));
        }
        sendEvent("network.download.progress", evt);
    }

    // ── 心跳 ─────────────────────────────────────────────────────

    private void startHeartbeat() {
        mHeartbeatCount = 0;
        if (mHandler == null) return;
        mHandler.post(new Runnable() {
            @Override public void run() {
                if (!mActivated || mHandler == null) return;
                mHeartbeatCount++;
                if (mHeartbeatCount % 6 == 0) {  // 每30s
                    Bundle beat = new Bundle();
                    beat.putInt("count", mHeartbeatCount);
                    beat.putInt("pid", android.os.Process.myPid());
                    beat.putInt("active_downloads", mDownloads.size());
                    sendEvent("network.heartbeat", beat);
                }
                mHandler.postDelayed(this, 5000);
            }
        });
    }

    private void stopHeartbeat() {
        if (mHandler != null) mHandler.removeCallbacksAndMessages(null);
    }

    @Override
    public void onDestroy() {
        stopHeartbeat();
        super.onDestroy();
    }

    // ── 工具 ─────────────────────────────────────────────────────

    private static Bundle error(String msg) {
        Bundle r = new Bundle();
        r.putString("error", msg);
        return r;
    }

    private static Map<String, String> parseHeaders(String json) {
        Map<String, String> map = new LinkedHashMap<>();
        if (json == null || json.isEmpty()) return map;
        try {
            org.json.JSONObject obj = new org.json.JSONObject(json);
            java.util.Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                map.put(k, obj.getString(k));
            }
        } catch (Exception ignored) {}
        return map;
    }

    /** HTTP 请求结果 */
    private static class HttpResult {
        String url;
        String method;
        int statusCode;
        String statusMessage;
        String body = "";
        int bodySize;
        Map<String, String> responseHeaders = new LinkedHashMap<>();

        Bundle toBundle() {
            Bundle b = new Bundle();
            b.putString("url", url);
            b.putString("method", method);
            b.putInt("status_code", statusCode);
            b.putString("status_message", statusMessage != null ? statusMessage : "");
            b.putString("body", body);
            b.putInt("body_size", bodySize);

            // 打包响应头
            ArrayList<String> headerKeys = new ArrayList<>();
            ArrayList<String> headerValues = new ArrayList<>();
            for (Map.Entry<String, String> e : responseHeaders.entrySet()) {
                headerKeys.add(e.getKey());
                headerValues.add(e.getValue());
            }
            b.putStringArrayList("header_keys", headerKeys);
            b.putStringArrayList("header_values", headerValues);

            b.putBoolean("ok", statusCode >= 200 && statusCode < 400);
            return b;
        }
    }
}
