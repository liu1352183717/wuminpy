package com.wumin.automation.tool;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.wumin.logger.AppLog;

import com.wumin.core.AppServices;
import com.wumin.python.api.PythonExec;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 常驻内嵌 Python 会话：只启动一次脚本服务，之后通过本地 socket 发送代码。
 * 进程内解释器，可用 javabridge；崩溃或超时会自动重启。
 */
public final class InlinePythonSession {

    private static final String TAG = "InlinePythonSession";

    /** 在主线程执行（脚本服务启动/停止需要 Looper）。 */
    private static <T> T onMain(java.util.concurrent.Callable<T> task) throws Exception {
        final AtomicReference<T> value = new AtomicReference<>();
        final AtomicReference<Throwable> error = new AtomicReference<>();
        final CountDownLatch latch = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                value.set(task.call());
            } catch (Throwable t) {
                error.set(t);
            } finally {
                latch.countDown();
            }
        });
        if (!latch.await(15, TimeUnit.SECONDS)) {
            throw new IllegalStateException("主线程等待超时");
        }
        if (error.get() != null) {
            throw new IllegalStateException(String.valueOf(error.get().getMessage()));
        }
        return value.get();
    }
    private static final int[] PORTS = {8123, 8124, 8125, 8126};

    /**
     * 会话空闲多久后自行退出（秒）。常驻会话会长期占用脚本池的一个槽位
     * （池子只有 5 个），忘掉它就会让后续脚本任务排队 —— 所以空闲到点
     * 主动退出，把槽位还回去；下次 python_eval 会重新拉起会话。
     */
    private static final int IDLE_TIMEOUT_SEC = 600;

    private static int port = -1;
    private static String scriptId;

    private InlinePythonSession() {
    }

    public static synchronized boolean isRunning() {
        return port > 0;
    }

    public static synchronized int port() {
        return port;
    }

    /** 确保会话已启动；启动脚本服务并等待 ready 文件。 */
    public static synchronized void ensureStarted(Context context) throws Exception {
        if (isRunning()) {
            try {
                JSONObject r = sendOnce(port, "{\"code\": \"pass\\n\"}\n", 3000);
                if (r.optBoolean("ok", false)) return;
            } catch (Exception ignored) {
            }
            stop(context);
        }
        File home = new File(context.getFilesDir(), "home");
        File ready = new File(context.getCacheDir(), "session_ready.txt");
        //noinspection ResultOfMethodCallIgnored
        ready.delete();

        Exception last = null;
        for (int candidate : PORTS) {
            try {
                int bound = startOn(context, home, ready, candidate);
                port = bound;
                return;
            } catch (Exception e) {
                last = e;
                AppLog.w(TAG, "端口 " + candidate + " 启动失败: " + e.getMessage());
            }
        }
        throw new IllegalStateException("会话启动失败: " + (last == null ? "未知" : last.getMessage()));
    }

    private static int startOn(Context context, File home, File ready, int candidate) throws Exception {
        File script = new File(home, "py_session.py");
        String code = "import socket, json, io, contextlib, traceback, sys\n"
                + "PORT = " + candidate + "\n"
                + "IDLE = " + IDLE_TIMEOUT_SEC + "\n"
                + "READY = " + pyStr(ready.getAbsolutePath()) + "\n"
                + "srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)\n"
                + "srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)\n"
                + "srv.bind(('127.0.0.1', PORT))\n"
                + "srv.listen(4)\n"
                + "srv.settimeout(IDLE)\n"
                + "open(READY, 'w').write(str(PORT))\n"
                + "globs = {'__name__': '__main__'}\n"
                + "while True:\n"
                + "    try:\n"
                + "        conn, _ = srv.accept()\n"
                + "    except TimeoutError:\n"
                + "        break\n"
                + "    try:\n"
                + "        data = b''\n"
                + "        while not data.endswith(b'\\n'):\n"
                + "            chunk = conn.recv(65536)\n"
                + "            if not chunk:\n"
                + "                break\n"
                + "            data += chunk\n"
                + "        req = json.loads(data.decode('utf-8'))\n"
                + "        if req.get('cmd') == 'exit':\n"
                + "            conn.sendall(b'{\"ok\": true, \"output\": \"\"}\\n')\n"
                + "            break\n"
                + "        buf = io.StringIO()\n"
                + "        ok = True\n"
                + "        try:\n"
                + "            with contextlib.redirect_stdout(buf):\n"
                + "                exec(compile(req['code'], '<session>', 'exec'), globs)\n"
                + "        except Exception:\n"
                + "            ok = False\n"
                + "            buf.write(traceback.format_exc())\n"
                + "        resp = json.dumps({'ok': ok, 'output': buf.getvalue()}, ensure_ascii=False)\n"
                + "    except Exception:\n"
                + "        resp = json.dumps({'ok': False, 'output': traceback.format_exc()})\n"
                + "    try:\n"
                + "        conn.sendall((resp + '\\n').encode('utf-8'))\n"
                + "    finally:\n"
                + "        conn.close()\n";
        try (Writer w = new OutputStreamWriter(new FileOutputStream(script), StandardCharsets.UTF_8)) {
            w.write(code);
        }
        String id = onMain(() -> AppServices.require(PythonExec.class).runScript(script.getAbsolutePath(), false));
        long deadline = System.currentTimeMillis() + 8000;
        while (System.currentTimeMillis() < deadline) {
            if (ready.isFile() && ready.length() > 0) {
                Thread.sleep(50);
                // 冒烟一次，确认能连通
                sendOnce(candidate, "{\"code\": \"pass\\n\"}\n", 3000);
                scriptId = id;
                return candidate;
            }
            Thread.sleep(20);
        }
        final String timeoutId = id;
        try {
            onMain(() -> {
                AppServices.require(PythonExec.class).stopScript(timeoutId);
                return null;
            });
        } catch (Exception ignored) {
        }
        throw new IllegalStateException("等待会话就绪超时");
    }

    /** 每个请求单独建连接（服务端一次请求一条连接）。 */
    private static JSONObject sendOnce(int targetPort, String payload, long timeoutMs) throws Exception {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", targetPort), 3000);
            s.setSoTimeout((int) Math.max(1000, timeoutMs));
            java.io.OutputStream out = s.getOutputStream();
            out.write(payload.getBytes(StandardCharsets.UTF_8));
            out.flush();
            java.io.BufferedReader in = new java.io.BufferedReader(
                    new java.io.InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String line = in.readLine();
            if (line == null) throw new IllegalStateException("会话已断开");
            return new JSONObject(line);
        }
    }

    private static boolean ping() throws Exception {
        JSONObject r = request("pass\n", 3000);
        return r.optBoolean("ok", false);
    }

    /** 在会话里执行代码；返回 {ok, output}。 */
    public static synchronized JSONObject exec(String code, long timeoutMs) throws Exception {
        return request(code, timeoutMs);
    }

    private static JSONObject request(String code, long timeoutMs) throws Exception {
        if (port <= 0) throw new IllegalStateException("会话未启动");
        JSONObject req = new JSONObject();
        req.put("code", code);
        return sendOnce(port, req + "\n", timeoutMs);
    }

    public static synchronized void stop(Context context) {
        try {
            if (port > 0) sendOnce(port, "{\"cmd\": \"exit\"}\n", 2000);
        } catch (Exception ignored) {
        }
        port = -1;
        if (scriptId != null) {
            final String stopId = scriptId;
            try {
                onMain(() -> {
                    AppServices.require(PythonExec.class).stopScript(stopId);
                    return null;
                });
            } catch (Exception ignored) {
            }
            scriptId = null;
        }
    }

    public static synchronized JSONObject status() {
        JSONObject o = new JSONObject();
        try {
            o.put("running", isRunning());
            o.put("port", port);
        } catch (Exception ignored) {
        }
        return o;
    }

    private static String pyStr(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
