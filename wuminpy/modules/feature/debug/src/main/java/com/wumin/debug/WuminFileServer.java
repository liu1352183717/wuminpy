package com.wumin.debug;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

import fi.iki.elonen.NanoHTTPD;

/**
 * 给 VS Code 扩展提供脚本目录文件的能力。
 *
 * 安全约定：
 * 1. ADB 模式下只监听 127.0.0.1（配合 adb forward 使用），不对局域网暴露；
 * 2. LAN 模式下监听所有网卡，但 {@code /download_abs}（可读任意绝对路径）
 *    需要与控制通道相同的 6 位 token，且本地回环请求免 token；
 * 3. 所有路径都做 canonical 校验，禁止 ../ 与符号链接逃逸出允许的根目录。
 */
public class WuminFileServer extends NanoHTTPD {
    private static final String TAG = "WuminFileServer";
    private static final String ROOT_DIR = "/sdcard/pyscripts/";
    /** LAN 模式下复用控制通道的 token；ADB 模式为 null。 */
    private final String token;
    private final boolean loopbackOnly;

    public WuminFileServer(int port, boolean loopbackOnly, String token) {
        super(loopbackOnly ? "127.0.0.1" : null, port);
        this.loopbackOnly = loopbackOnly;
        this.token = token;
        Log.i(TAG, "文件服务初始化: " + (loopbackOnly ? "127.0.0.1" : "0.0.0.0") + ":" + port);
    }

    @Override
    public Response serve(IHTTPSession session) {
        String uri = session.getUri();
        Log.i(TAG, "收到 HTTP 请求: " + uri + " 来自 " + session.getRemoteIpAddress());

        try {
            if ("/api/tree".equals(uri)) {
                JSONArray tree = new JSONArray();
                File root = new File(ROOT_DIR).getCanonicalFile();
                if (root.exists()) {
                    buildTree(root, root, tree);
                }
                return newFixedLengthResponse(Response.Status.OK, "application/json", tree.toString());
            }

            if ("/download".equals(uri) || "/download_abs".equals(uri)) {
                boolean absolute = "/download_abs".equals(uri);
                // 绝对路径读取属于敏感操作：非本机请求必须带 token
                if (absolute && !isFromLoopback(session) && !isTokenValid(session)) {
                    return newFixedLengthResponse(Response.Status.UNAUTHORIZED,
                            MIME_PLAINTEXT, "Unauthorized: missing or invalid token");
                }

                String path = session.getParms().get("path");
                if (path == null || path.isEmpty()) {
                    return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Missing path");
                }
                if (path.indexOf('\0') >= 0) {
                    return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Invalid path");
                }

                File file = absolute ? resolveAbsolute(path) : resolveInsideRoot(path);
                if (file == null) {
                    return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Access Denied");
                }
                if (!file.exists() || !file.isFile()) {
                    return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "File not found");
                }

                InputStream fis = new FileInputStream(file);
                return newChunkedResponse(Response.Status.OK,
                        absolute ? "text/plain" : "application/octet-stream", fis);
            }
        } catch (Exception e) {
            Log.e(TAG, "HTTP 服务异常", e);
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT,
                    "Internal error");
        }

        return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "API Not Found");
    }

    /** 只允许读取脚本根目录内的文件，防止 ../ 逃逸。 */
    private File resolveInsideRoot(String relativePath) throws Exception {
        File root = new File(ROOT_DIR).getCanonicalFile();
        File target = new File(root, relativePath).getCanonicalFile();
        if (!target.getPath().equals(root.getPath())
                && !target.getPath().startsWith(root.getPath() + File.separator)) {
            Log.w(TAG, "拒绝越界读取: " + relativePath);
            return null;
        }
        return target;
    }

    /** 绝对路径读取：限定在 SD 卡与本应用数据目录，且禁止 .. 逃逸。 */
    private File resolveAbsolute(String absPath) throws Exception {
        File target = new File(absPath).getCanonicalFile();
        String path = target.getPath();
        boolean allowed = path.startsWith("/sdcard/")
                || path.startsWith("/storage/")
                || path.startsWith("/data/user/0/");
        if (!allowed) {
            Log.w(TAG, "拒绝越权路径: " + absPath);
            return null;
        }
        return target;
    }

    private boolean isFromLoopback(IHTTPSession session) {
        String ip = session.getRemoteIpAddress();
        return ip == null || "127.0.0.1".equals(ip) || "::1".equals(ip) || "localhost".equals(ip);
    }

    private boolean isTokenValid(IHTTPSession session) {
        if (token == null || token.isEmpty()) return false;
        String provided = session.getParms().get("token");
        if (provided == null) {
            provided = session.getHeaders().get("x-debug-token");
        }
        return token.equals(provided);
    }

    // 递归遍历文件夹，生成一维文件列表（带相对路径）
    private void buildTree(File currentDir, File rootDir, JSONArray tree) throws Exception {
        File[] files = currentDir.listFiles();
        if (files == null) return;

        for (File f : files) {
            if (f.isDirectory()) {
                buildTree(f, rootDir, tree);
            } else {
                String relativePath = f.getAbsolutePath().substring(rootDir.getAbsolutePath().length() + 1);
                JSONObject obj = new JSONObject();
                obj.put("path", relativePath);
                obj.put("size", f.length());
                tree.put(obj);
            }
        }
    }
}
