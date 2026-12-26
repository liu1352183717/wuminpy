package com.wumin.virtualui;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 虚拟屏调试 socket：127.0.0.1:17891，行式协议，一行命令回一行 JSON。
 *
 * <p>协议与 vdisplay-test 的 127.0.0.1:17890 基本一致（tree/text/click/tap/settext/
 * resize/capture/logs/status/help 等），额外有 back；端口不同以便两个 App 可同时运行。</p>
 */
final class UiDebugServer {

    static final int PORT = 17891;
    /** 调试令牌文件（app 私有目录）。service onCreate 写新随机值，主进程实现读它鉴权。 */
    static final String TOKEN_FILE = "virtual-ui.token";
    private static final int MAX_CLIENTS = 8;
    private static final int MAX_LINE = 65536;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running;
    private volatile String token;
    private final java.util.concurrent.atomic.AtomicInteger clients =
            new java.util.concurrent.atomic.AtomicInteger();

    synchronized void start(String authToken) throws Exception {
        if (running) {
            return;
        }
        this.token = authToken == null ? "" : authToken;
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT));
        serverSocket = ss;
        running = true;
        acceptThread = new Thread(this::acceptLoop, "UiDebugServer");
        acceptThread.setDaemon(true);
        acceptThread.start();
        VirtualUiLog.record("调试 socket 监听 127.0.0.1:" + PORT);
    }

    synchronized void stop() {
        running = false;
        ServerSocket ss = serverSocket;
        serverSocket = null;
        if (ss != null) {
            try {
                ss.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                if (clients.incrementAndGet() > MAX_CLIENTS) {
                    clients.decrementAndGet();
                    try {
                        client.close();
                    } catch (Throwable ignored) {
                    }
                    continue;
                }
                Thread t = new Thread(() -> serve(client), "VirtualUiDebugClient");
                t.setDaemon(true);
                t.start();
            } catch (Throwable t) {
                if (running) {
                    VirtualUiLog.warn("调试 socket accept 结束: " + t);
                }
                return;
            }
        }
    }

    private void serve(Socket socket) {
        try (Socket s = socket;
             BufferedReader in = new BufferedReader(
                     new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
             BufferedWriter out = new BufferedWriter(
                     new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8))) {
            // 认证/空闲读取超时：未鉴权的慢客户端最多占用 5 秒（8 个槽位）。
            s.setSoTimeout(5000);
            String authLine;
            try {
                // 绝对截止时间（不是每次 read 重置的 soTimeout）：慢慢滴字节也拖不过 5 秒。
                authLine = readLineBounded(in, MAX_LINE, SystemClock.uptimeMillis() + 5000L);
            } catch (java.io.IOException ioe) {
                out.write("{\"ok\":false,\"cmd\":\"auth\",\"error\":\"鉴权超时或首个命令过长\"}");
                out.write('\n');
                out.flush();
                return;
            }
            if (authLine == null) {
                return;
            }
            boolean authed = false;
            String expected = token;
            if (expected == null || expected.isEmpty()) {
                authed = true;
            } else if (authLine.startsWith("auth ")) {
                String given = authLine.substring(5).trim();
                authed = expected.equals(given);
            }
            if (!authed) {
                out.write("{\"ok\":false,\"cmd\":\"auth\",\"error\":\"未授权：先发送 auth <token>\"}");
                out.write('\n');
                out.flush();
                return;
            }
            if (!authLine.startsWith("auth ")) {
                // 兼容旧的「直接发命令」用法？不再允许：安全要求必须先鉴权。
                out.write("{\"ok\":false,\"cmd\":\"auth\",\"error\":\"未授权：先发送 auth <token>\"}");
                out.write('\n');
                out.flush();
                return;
            }
            out.write("{\"ok\":true,\"cmd\":\"auth\"}");
            out.write('\n');
            out.flush();
            while (true) {
                String line;
                try {
                    line = readLineBounded(in, MAX_LINE, 0L);
                } catch (java.io.IOException ioe) {
                    out.write("{\"ok\":false,\"error\":\"命令过长或读取超时\"}");
                    out.write('\n');
                    out.flush();
                    break;
                }
                if (line == null) {
                    break;
                }
                String response = dispatch(line);
                out.write(response);
                out.write('\n');
                out.flush();
            }
        } catch (Throwable t) {
            if (!(t instanceof java.net.SocketTimeoutException)
                    && !(t instanceof java.net.SocketException)) {
                VirtualUiLog.warn("调试客户端断开: " + t);
            }
        } finally {
            clients.decrementAndGet();
        }
    }

    /**
     * 真正的有界读：逐字符读到换行为止，超过 max（含 \r，计入 seen）立即抛错，不先分配整行。
     * deadlineUptimeMs > 0 时是绝对截止时间（鉴权行用），到点立即抛错。
     */
    private static String readLineBounded(BufferedReader in, int max, long deadlineUptimeMs)
            throws java.io.IOException {
        StringBuilder sb = new StringBuilder(Math.min(max, 256));
        int c;
        int seen = 0;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                return sb.toString();
            }
            seen++;
            if (seen > max) {
                throw new java.io.IOException("line too long (> " + max + " chars)");
            }
            if (deadlineUptimeMs > 0L && SystemClock.uptimeMillis() > deadlineUptimeMs) {
                throw new java.io.IOException("auth deadline exceeded");
            }
            if (c == '\r') {
                continue;
            }
            sb.append((char) c);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    // ---------------- 命令分发 ----------------

    static String dispatch(String line) {
        String cmd = "";
        try {
            String trimmed = line == null ? "" : line.trim();
            if (trimmed.isEmpty()) {
                throw new IllegalArgumentException("空命令");
            }
            String[] head = trimmed.split("\\s+", 2);
            cmd = head[0];
            String rest = head.length > 1 ? head[1].trim() : "";
            Object data = handle(cmd, rest);
            JSONObject o = new JSONObject();
            o.put("ok", true);
            o.put("cmd", cmd);
            o.put("data", data == null ? JSONObject.NULL : data);
            o.put("ts", System.currentTimeMillis());
            return o.toString();
        } catch (Throwable t) {
            try {
                JSONObject o = new JSONObject();
                o.put("ok", false);
                o.put("cmd", cmd);
                String msg = t.getMessage();
                o.put("error", msg == null || msg.isEmpty() ? t.toString() : msg);
                o.put("ts", System.currentTimeMillis());
                return o.toString();
            } catch (Throwable ignored) {
                return "{\"ok\":false,\"error\":\"command failed\"}";
            }
        }
    }

    private static Object handle(String cmd, String rest) throws Exception {
        UiDebugHost session = UiDebugSessionManager.get().current();
        switch (cmd) {
            case "ping":
                return new JSONObject().put("pong", true);
            case "help":
                return help();
            case "status":
                return statusData(session);
            case "logs": {
                int n = rest.isEmpty() ? 80 : Integer.parseInt(rest.split("\\s+")[0]);
                JSONArray arr = new JSONArray();
                for (String s : VirtualUiLog.recent(n)) {
                    arr.put(s);
                }
                JSONObject o = new JSONObject();
                o.put("lines", arr);
                o.put("count", arr.length());
                return o;
            }
            case "tree": {
                int depth = rest.isEmpty() ? 12 : Integer.parseInt(rest.split("\\s+")[0]);
                final UiDebugHost s = requireSession(session);
                return onMain(() -> treeData(s, depth));
            }
            case "text": {
                requireArg(rest, "text <target>");
                final UiDebugHost s = requireSession(session);
                final String target = rest;
                return onMain(() -> {
                    View v = resolveView(s, target);
                    JSONObject o = new JSONObject();
                    o.put("id", ViewTreeDumper.idName(v) == null ? "?" : ViewTreeDumper.idName(v));
                    o.put("cls", v.getClass().getSimpleName());
                    if (v instanceof TextView) {
                        CharSequence t = ((TextView) v).getText();
                        o.put("text", t == null ? "" : t.toString());
                    } else {
                        o.put("text", JSONObject.NULL);
                        o.put("note", "目标不是 TextView");
                    }
                    return o;
                });
            }
            case "click": {
                requireArg(rest, "click <target>");
                final UiDebugHost s = requireSession(session);
                final String target = rest;
                Object result = onMain(() -> clickData(s, target));
                settle();
                return result;
            }
            case "tap": {
                String[] parts = rest.split("\\s+");
                if (parts.length < 2) {
                    throw new IllegalArgumentException("用法: tap <x> <y>");
                }
                final float x = Float.parseFloat(parts[0]);
                final float y = Float.parseFloat(parts[1]);
                final UiDebugHost s = requireSession(session);
                return tapData(s, x, y);
            }
            case "settext": {
                String[] parts = rest.split("\\s+", 2);
                if (parts.length < 2) {
                    throw new IllegalArgumentException("用法: settext <target> <text>");
                }
                final UiDebugHost s = requireSession(session);
                final String target = parts[0];
                final String text = parts[1];
                Object result = onMain(() -> setTextData(s, target, text));
                settle();
                return result;
            }
            case "resize": {
                String[] parts = rest.split("\\s+");
                if (parts.length < 3) {
                    throw new IllegalArgumentException("用法: resize <target> <w> <h>");
                }
                final UiDebugHost s = requireSession(session);
                final String target = parts[0];
                final int w = Integer.parseInt(parts[1]);
                final int h = Integer.parseInt(parts[2]);
                return onMain(() -> resizeData(s, target, w, h));
            }
            case "capture": {
                final UiDebugHost s = requireSession(session);
                // 主线程只把当前画面画成 Bitmap；PNG 压缩 + 写文件在本 socket 服务线程做。
                android.graphics.Bitmap bmp = onMain(s::captureBitmap);
                android.content.Context ctx = UiDebugSessionManager.get().appContext();
                if (ctx == null) {
                    bmp.recycle();
                    throw new IllegalStateException("调试会话管理器缺少 Context");
                }
                return UiDebugCapture.writePng(ctx, bmp, s.captureSource());
            }
            case "back": {
                final UiDebugHost s = requireSession(session);
                onMain(() -> {
                    s.dispatchBack();
                    return null;
                });
                settle();
                return new JSONObject().put("back", true);
            }
            default:
                throw new IllegalArgumentException("未知命令: " + cmd + "（help 查看命令表）");
        }
    }

    private static UiDebugHost requireSession(UiDebugHost session) {
        if (session == null) {
            throw new IllegalStateException("没有运行中的 UI 调试会话（先 vdisplay_run 或在编辑器里点运行预览）");
        }
        return session;
    }

    private static void requireArg(String rest, String usage) {
        if (rest == null || rest.trim().isEmpty()) {
            throw new IllegalArgumentException("用法: " + usage);
        }
    }

    private static JSONObject statusData(UiDebugHost session) throws Exception {
        JSONObject o = new JSONObject();
        o.put("pid", android.os.Process.myPid());
        o.put("port", PORT);
        o.put("debugServerRunning", true);
        if (session != null) {
            return onMain(() -> {
                JSONObject s = session.statusJson();
                JSONObject out = new JSONObject();
                out.put("session", s);
                return out;
            });
        }
        JSONObject out = new JSONObject();
        out.put("running", false);
        out.put("pending", UiDebugSessionManager.get().hasPending());
        out.put("pendingMode", UiDebugSessionManager.get().pendingMode());
        String err = UiDebugSessionManager.get().lastError();
        out.put("lastError", err == null ? JSONObject.NULL : err);
        JSONObject wrapper = new JSONObject();
        wrapper.put("session", JSONObject.NULL);
        wrapper.put("info", out);
        return wrapper;
    }

    private static JSONObject help() throws Exception {
        JSONObject o = new JSONObject();
        o.put("protocol", "one line command -> one line JSON {ok,cmd,data|error,ts}");
        o.put("viewTargets", "path 0/1/0 | id:<resource> | text:<text>（裸串先 id 后文本）");
        JSONArray cmds = new JSONArray();
        cmds.put("ping");
        cmds.put("status");
        cmds.put("tree [maxDepth]");
        cmds.put("text <target>");
        cmds.put("click <target>");
        cmds.put("tap <x> <y>（View 树 bounds 的屏幕坐标；虚拟屏=虚拟屏坐标，悬浮=主屏坐标）");
        cmds.put("settext <target> <text>");
        cmds.put("resize <target> <w> <h>");
        cmds.put("capture（保存 PNG，返回 path）");
        cmds.put("back（触发 on_back / 路由返回）");
        cmds.put("logs [n]");
        cmds.put("help");
        o.put("commands", cmds);
        return o;
    }

    private static View resolveView(UiDebugHost s, String target) {
        View root = s.getContentRootView();
        if (root == null) {
            throw new IllegalStateException("虚拟屏 UI 还没有挂载根 View");
        }
        View v = ViewTreeDumper.resolve(root, target);
        if (v == null) {
            throw new IllegalArgumentException("找不到 View: " + target);
        }
        return v;
    }

    private static JSONObject treeData(UiDebugHost s, int maxDepth) throws Exception {
        View root = s.getContentRootView();
        if (root == null) {
            throw new IllegalStateException("虚拟屏 UI 还没有挂载根 View");
        }
        JSONObject o = new JSONObject();
        o.put("displayId", s.statusJson().optInt("displayId", -1));
        o.put("rootAttached", root.isAttachedToWindow());
        o.put("rootSize", root.getWidth() + "x" + root.getHeight());
        o.put("maxDepth", maxDepth);
        o.put("tree", ViewTreeDumper.dump(root, maxDepth));
        return o;
    }

    private static JSONObject clickData(UiDebugHost s, String target) throws Exception {
        View v = resolveView(s, target);
        boolean clicked = v.performClick();
        JSONObject o = new JSONObject();
        o.put("id", ViewTreeDumper.idName(v) == null ? "?" : ViewTreeDumper.idName(v));
        o.put("cls", v.getClass().getSimpleName());
        o.put("clickable", v.isClickable());
        o.put("clicked", clicked);
        return o;
    }

    private static JSONObject setTextData(UiDebugHost s, String target, String text) throws Exception {
        View v = resolveView(s, target);
        if (!(v instanceof TextView)) {
            throw new IllegalArgumentException("目标不是 TextView: " + target);
        }
        TextView tv = (TextView) v;
        String before = tv.getText() == null ? "" : tv.getText().toString();
        tv.setText(text);
        JSONObject o = new JSONObject();
        o.put("id", ViewTreeDumper.idName(v) == null ? "?" : ViewTreeDumper.idName(v));
        o.put("before", before);
        o.put("after", tv.getText() == null ? "" : tv.getText().toString());
        return o;
    }

    private static JSONObject resizeData(UiDebugHost s, String target, int w, int h) throws Exception {
        View v = resolveView(s, target);
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        JSONObject o = new JSONObject();
        o.put("id", ViewTreeDumper.idName(v) == null ? "?" : ViewTreeDumper.idName(v));
        o.put("wasW", v.getWidth());
        o.put("wasH", v.getHeight());
        if (lp != null) {
            lp.width = w;
            lp.height = h;
            v.setLayoutParams(lp);
            v.requestLayout();
        }
        o.put("requestedW", w);
        o.put("requestedH", h);
        return o;
    }

    /**
     * 在根 View 上派发一次真实 DOWN/UP。View.onTouchEvent 的 performClick 是
     * ACTION_UP 里 post 出去的，所以必须让出主线程等下一轮消息（同 vdisplay-test）。
     */
    private static JSONObject tapData(UiDebugHost s, final float x, final float y) throws Exception {
        final JSONObject o = new JSONObject();
        o.put("x", x);
        o.put("y", y);
        if (Looper.myLooper() == Looper.getMainLooper()) {
            View root = s.getContentRootView();
            if (root == null) {
                throw new IllegalStateException("UI 还没有挂载根 View");
            }
            dispatchTapAtScreen(root, x, y, o);
            return o;
        }
        CountDownLatch latch = new CountDownLatch(1);
        final Throwable[] error = new Throwable[1];
        MAIN.post(() -> {
            try {
                View root = s.getContentRootView();
                if (root == null) {
                    throw new IllegalStateException("UI 还没有挂载根 View");
                }
                dispatchTapAtScreen(root, x, y, o);
            } catch (Throwable t) {
                error[0] = t;
            }
        });
        MAIN.postDelayed(latch::countDown, 250);
        if (!latch.await(4, TimeUnit.SECONDS)) {
            throw new IllegalStateException("tap 等待主线程超时");
        }
        if (error[0] != null) {
            throw new IllegalStateException("tap 失败: " + error[0]);
        }
        settle();
        return o;
    }

    /**
     * 树里的 bounds 是屏幕坐标（getLocationOnScreen），而 dispatchTouchEvent 要根 View 的本地坐标。
     * 虚拟屏的根内容容器在 (0,0) 所以差值为 0；悬浮 Activity 要减去内容根的屏幕位置（窗口 x/y、
     * 状态栏与标题栏偏移都由它处理）。
     */
    private static void dispatchTapAtScreen(View root, float screenX, float screenY, JSONObject o) {
        int[] loc = new int[2];
        root.getLocationOnScreen(loc);
        dispatchTapSync(root, screenX - loc[0], screenY - loc[1], o);
        try {
            o.put("localX", screenX - loc[0]);
            o.put("localY", screenY - loc[1]);
        } catch (Throwable ignored) {
        }
    }

    private static void dispatchTapSync(View root, float x, float y, JSONObject o) {
        long t = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0);
        boolean handledDown;
        try {
            handledDown = root.dispatchTouchEvent(down);
        } finally {
            down.recycle();
        }
        long t2 = SystemClock.uptimeMillis();
        MotionEvent up = MotionEvent.obtain(t2, t2, MotionEvent.ACTION_UP, x, y, 0);
        boolean handledUp;
        try {
            handledUp = root.dispatchTouchEvent(up);
        } finally {
            up.recycle();
        }
        try {
            o.put("handledDown", handledDown);
            o.put("handledUp", handledUp);
        } catch (Throwable ignored) {
        }
    }

    private static void settle() {
        try {
            Thread.sleep(120);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------------- 主线程执行 ----------------

    interface MainCallable<T> {
        T call() throws Exception;
    }

    private static <T> T onMain(MainCallable<T> block) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return block.call();
        }
        final Object[] result = new Object[1];
        final Throwable[] error = new Throwable[1];
        CountDownLatch latch = new CountDownLatch(1);
        boolean posted = MAIN.post(() -> {
            try {
                result[0] = block.call();
            } catch (Throwable t) {
                error[0] = t;
            } finally {
                latch.countDown();
            }
        });
        if (!posted) {
            throw new IllegalStateException("主线程 Handler 不可用");
        }
        if (!latch.await(4, TimeUnit.SECONDS)) {
            throw new IllegalStateException("等待主线程超时 4s（UI 线程可能被阻塞）");
        }
        if (error[0] != null) {
            if (error[0] instanceof Exception) {
                throw (Exception) error[0];
            }
            throw new IllegalStateException(error[0]);
        }
        @SuppressWarnings("unchecked")
        T value = (T) result[0];
        return value;
    }
}
