package com.wumin.automation.tool;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.wumin.logger.AppLog;

import com.wumin.core.AppServices;
import com.wumin.python.api.PythonExec;
import com.wumin.python.runtime.PythonRuntimeManager;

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
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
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
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // 已在主线程：直接执行，不能再 post 后等自己（会等 15s 超时）
            return task.call();
        }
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

    private static volatile int port = -1;
    private static volatile String scriptId;
    /** 服务端边执行边写的部分输出文件；超时时读它取已输出的内容。 */
    private static File partialFile;

    private InlinePythonSession() {
    }

    /**
     * 会话保留槽位（:script_6）当前是否空闲。拿不到状态时返回 true，
     * 由随后的 runSessionScript 自己给出拒绝原因。
     */
    private static boolean sessionSlotIdle() {
        try {
            android.os.Bundle b = com.wumin.python.ScriptProcessPool.status();
            String detail = b == null ? null : b.getString("slots_detail");
            if (detail == null || detail.isEmpty()) return true;
            org.json.JSONArray arr = new org.json.JSONArray(detail);
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject s = arr.getJSONObject(i);
                if (s.optBoolean("reserved", false)) {
                    return "IDLE".equals(s.optString("state", ""));
                }
            }
            return true;
        } catch (Throwable t) {
            return true;
        }
    }

    public static boolean isRunning() {
        return port() > 0;
    }

    public static int port() {
        int current = port;
        return current > 0 && PythonRuntimeManager.getInstance().isSessionRunning(scriptId)
                ? current : -1;
    }

    /** 确保会话已启动；启动脚本服务并等待 ready 文件。 */
    public static synchronized void ensureStarted(Context context) throws Exception {
        if (isRunning()) {
            try {
                // 探活只读状态，避免每次执行前额外创建线程、编译代码并清空输出文件。
                JSONObject r = sendOnce(port, "{\"cmd\":\"status\"}\n", 3000);
                if (r.optBoolean("ok", false)) return;
            } catch (Exception ignored) {
            }
            stop(context);
        }
        port = -1;
        scriptId = null;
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
        File partial = new File(ready.getParentFile(), "session_out.txt");
        //noinspection ResultOfMethodCallIgnored
        partial.delete();
        String code = "import socket, json, io, contextlib, traceback, sys, threading, ctypes, time\n"
                + "\n"
                + "PORT = " + candidate + "\n"
                + "IDLE = " + IDLE_TIMEOUT_SEC + "\n"
                + "READY = " + pyStr(ready.getAbsolutePath()) + "\n"
                + "OUT = " + pyStr(partial.getAbsolutePath()) + "\n"
                + "\n"
                + "srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)\n"
                + "srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)\n"
                + "srv.bind(('127.0.0.1', PORT))\n"
                + "srv.listen(8)\n"
                + "srv.settimeout(1.0)\n"
                + "open(READY, 'w').write(str(PORT))\n"
                + "\n"
                + "globs = {'__name__': '__main__'}\n"
                + "state = {'worker': None, 'last': time.time()}\n"
                + "\n"
                + "def _interrupt(tid):\n"
                + "    try:\n"
                + "        ctypes.pythonapi.PyThreadState_SetAsyncExc.argtypes = [ctypes.c_ulong, ctypes.py_object]\n"
                + "        ctypes.pythonapi.PyThreadState_SetAsyncExc.restype = ctypes.c_int\n"
                + "        return ctypes.pythonapi.PyThreadState_SetAsyncExc(ctypes.c_ulong(tid), ctypes.py_object(KeyboardInterrupt))\n"
                + "    except Exception:\n"
                + "        return 0\n"
                + "\n"
                + "class _Tee(io.StringIO):\n"
                + "    def __init__(self, path):\n"
                + "        super().__init__()\n"
                + "        self._f = open(path, 'w', buffering=1, encoding='utf-8')\n"
                + "    def write(self, s):\n"
                + "        n = super().write(s)\n"
                + "        try:\n"
                + "            self._f.write(s)\n"
                + "        except Exception:\n"
                + "            pass\n"
                + "        return n\n"
                + "    def flush(self):\n"
                + "        try:\n"
                + "            super().flush()\n"
                + "        except Exception:\n"
                + "            pass\n"
                + "        try:\n"
                + "            self._f.flush()\n"
                + "        except Exception:\n"
                + "            pass\n"
                + "\n"
                + "def _run(code, conn):\n"
                + "    me = threading.current_thread()\n"
                + "    try:\n"
                + "        try:\n"
                + "            buf = _Tee(OUT)\n"
                + "            with buf._f:\n"
                + "                ok = True\n"
                + "                try:\n"
                + "                    with contextlib.redirect_stdout(buf), contextlib.redirect_stderr(buf):\n"
                + "                        exec(compile(code, '<session>', 'exec'), globs)\n"
                + "                except BaseException:\n"
                + "                    ok = False\n"
                + "                    buf.write(traceback.format_exc())\n"
                + "            result = {'ok': ok, 'output': buf.getvalue()}\n"
                + "        except BaseException:\n"
                + "            result = {'ok': False, 'output': traceback.format_exc()}\n"
                + "        # 先释放执行权再回包，避免下一次请求误报忙碌。\n"
                + "        if state['worker'] is me:\n"
                + "            state['worker'] = None\n"
                + "        _send(conn, result)\n"
                + "    finally:\n"
                + "        if state['worker'] is me:\n"
                + "            state['worker'] = None\n"
                + "        conn.close()\n"
                + "\n"
                + "def _send(conn, obj):\n"
                + "    try:\n"
                + "        conn.sendall((json.dumps(obj, ensure_ascii=False) + '\\n').encode('utf-8'))\n"
                + "    except Exception:\n"
                + "        pass\n"
                + "\n"
                + "def _serve(conn):\n"
                + "    # 请求字节和源码只在处理当前连接时持有，会话空闲时仅保留用户全局变量。\n"
                + "    handed_off = False\n"
                + "    try:\n"
                + "        conn.settimeout(5)\n"
                + "        with conn.makefile('rb') as reader:\n"
                + "            line = reader.readline()\n"
                + "        if not line:\n"
                + "            return\n"
                + "        req = json.loads(line)\n"
                + "        cmd = req.get('cmd')\n"
                + "        w = state['worker']\n"
                + "        if cmd == 'exit':\n"
                + "            _send(conn, {'ok': True, 'output': ''})\n"
                + "            return True\n"
                + "        if cmd == 'interrupt':\n"
                + "            n = _interrupt(w.ident) if w is not None and w.is_alive() else 0\n"
                + "            _send(conn, {'ok': True, 'interrupted': int(n)})\n"
                + "        elif cmd == 'status':\n"
                + "            _send(conn, {'ok': True, 'busy': w is not None,\n"
                + "                         'worker': w is not None and w.is_alive()})\n"
                + "        elif w is not None:\n"
                + "            _send(conn, {'ok': False, 'busy': True, 'output': ''})\n"
                + "        else:\n"
                + "            w = threading.Thread(target=_run, args=(req.get('code', ''), conn), daemon=True)\n"
                + "            state['worker'] = w\n"
                + "            try:\n"
                + "                w.start()\n"
                + "                handed_off = True\n"
                + "            finally:\n"
                + "                if not handed_off and state['worker'] is w:\n"
                + "                    state['worker'] = None\n"
                + "    except Exception:\n"
                + "        _send(conn, {'ok': False, 'output': traceback.format_exc()})\n"
                + "    finally:\n"
                + "        if not handed_off:\n"
                + "            conn.close()\n"
                + "\n"
                + "while True:\n"
                + "    try:\n"
                + "        conn, _ = srv.accept()\n"
                + "    except (socket.timeout, TimeoutError):\n"
                + "        if state['worker'] is None and time.time() - state['last'] > IDLE:\n"
                + "            break\n"
                + "        continue\n"
                + "    state['last'] = time.time()\n"
                + "    if _serve(conn):\n"
                + "        break\n";
        try (Writer w = new OutputStreamWriter(new FileOutputStream(script), StandardCharsets.UTF_8)) {
            w.write(code);
        }
        // 上一个会话被判定作废（超时/异常）后，进程可能还在收尾（协作停止 + 强杀兜底），
        // 先等保留槽位回到 IDLE 再拉起新会话，避免 runSessionScript 被 BUSY 拒绝导致回退。
        long slotDeadline = System.currentTimeMillis() + 8000;
        while (!sessionSlotIdle() && System.currentTimeMillis() < slotDeadline) {
            Thread.sleep(100);
        }
        if (!sessionSlotIdle()) {
            throw new IllegalStateException("会话保留槽位（:script_6）尚未释放（等待超时）");
        }
        String id = onMain(() -> AppServices.require(PythonExec.class)
                .runSessionScript(script.getAbsolutePath(), false));
        if (id == null) {
            throw new IllegalStateException("会话保留槽位（:script_6）不可用，会话启动被拒绝");
        }
        long deadline = android.os.SystemClock.elapsedRealtime() + 8000;
        try {
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                if (ready.isFile() && ready.length() > 0
                        && PythonRuntimeManager.getInstance().isSessionRunning(id)) {
                    JSONObject status = sendOnce(candidate, "{\"cmd\":\"status\"}\n", 3000);
                    if (!status.optBoolean("ok")) throw new IllegalStateException("会话探测失败");
                    scriptId = id;
                    partialFile = partial;
                    return candidate;
                }
                if (!PythonRuntimeManager.getInstance().isTrackedActive(id)) break;
                Thread.sleep(20);
            }
            throw new IllegalStateException("会话启动超时或已退出");
        } finally {
            if (!id.equals(scriptId)) PythonRuntimeManager.getInstance().requestStop(id);
        }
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

    /** 在会话里执行代码；返回 {ok, output}。超时先尝试协作中断，成功则保留会话。 */
    public static synchronized JSONObject exec(String code, long timeoutMs) throws Exception {
        if (!isRunning()) throw new IllegalStateException("会话未启动");
        try {
            return request(code, timeoutMs);
        } catch (java.net.SocketTimeoutException timeout) {
            String partial = readPartialOutput();
            boolean kept = tryInterruptAndWait();
            JSONObject r = new JSONObject();
            r.put("ok", false);
            r.put("timeout", true);
            String tail = partial;
            if (!tail.isEmpty() && !tail.endsWith("\n")) tail += "\n";
            if (kept) {
                r.put("sessionReset", false);
                r.put("interrupted", true);
                r.put("output", tail + "常驻 Python 会话执行超时（" + timeoutMs
                        + "ms），已中断当前代码，会话保留");
                AppLog.w(TAG, "会话执行超时，已协作中断并保留会话（" + timeoutMs + "ms）");
                return r;
            }
            // 阻塞在 C 调用（time.sleep / 原生库）里时异步异常打不断，会话状态不可信：
            // 作废并让宿主停掉会话进程，下次 ensureStarted 重建。
            invalidateLocked("执行超时且中断失败（" + timeoutMs + "ms）");
            r.put("sessionReset", true);
            r.put("interrupted", false);
            r.put("output", tail + "常驻 Python 会话执行超时（" + timeoutMs + "ms），会话已作废重置");
            return r;
        } catch (Exception e) {
            invalidateLocked("会话连接异常: " + e.getMessage());
            throw e;
        }
    }

    /** 读超时那一刻会话已输出的部分内容（服务端边执行边写这个文件）。 */
    private static String readPartialOutput() {
        try {
            File f = partialFile;
            if (f == null || !f.isFile()) return "";
            byte[] all;
            if (f.length() > 256 * 1024) {
                // 大文件只读尾部，避免把整份输出拉进内存
                byte[] tail = new byte[128 * 1024];
                try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
                    long skip = f.length() - tail.length;
                    raf.seek(skip);
                    raf.readFully(tail);
                }
                all = tail;
            } else {
                ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.max(16, f.length()));
                try (FileInputStream in = new FileInputStream(f)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                }
                all = bos.toByteArray();
            }
            String s = new String(all, StandardCharsets.UTF_8);
            if (s.length() > 64 * 1024) s = s.substring(s.length() - 64 * 1024);
            return s;
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * 超时后先让会话自己中断当前代码（PyThreadState_SetAsyncExc 注入 KeyboardInterrupt）。
     * 返回 true 表示确认会话已回到空闲，可以继续用；false 表示打不断，需作废重建。
     * 纯 Python 死循环能立刻打断；阻塞在 time.sleep / 原生调用里的代码打不断，
     * 会在这里等满宽限期后返回 false。
     */
    private static boolean tryInterruptAndWait() {
        long deadline = System.currentTimeMillis() + 2000;
        while (System.currentTimeMillis() < deadline) {
            try {
                JSONObject r = sendOnce(port, "{\"cmd\": \"interrupt\"}\n", 1000);
                if (r.optInt("interrupted", 0) >= 1) {
                    return waitIdle(1200);
                }
                if (idleNow()) return true;   // 刚好已结束或还没开始
            } catch (Exception e) {
                return false;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException ignored) {
            }
        }
        return false;
    }

    private static boolean idleNow() {
        try {
            JSONObject st = sendOnce(port, "{\"cmd\": \"status\"}\n", 800);
            return !st.optBoolean("busy", true);
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean waitIdle(long spinMs) {
        long spin = System.currentTimeMillis() + spinMs;
        while (System.currentTimeMillis() < spin) {
            if (idleNow()) return true;
            try {
                Thread.sleep(40);
            } catch (InterruptedException ignored) {
            }
        }
        return idleNow();
    }

    /** 作废当前会话：丢弃端口/脚本号，并请求宿主停掉旧会话进程（不在这里阻塞等待）。 */
    private static void invalidateLocked(String reason) {
        int deadPort = port;
        String deadId = scriptId;
        port = -1;
        scriptId = null;
        AppLog.w(TAG, "常驻会话作废: " + reason + (deadPort > 0 ? "（port " + deadPort + "）" : ""));
        if (deadId != null) {
            try {
                onMain(() -> {
                    AppServices.require(PythonExec.class).stopScript(deadId);
                    return null;
                });
            } catch (Exception ignored) {
            }
        }
    }

    private static JSONObject request(String code, long timeoutMs) throws Exception {
        if (port <= 0) throw new IllegalStateException("会话未启动");
        JSONObject req = new JSONObject();
        req.put("code", code);
        return sendOnce(port, req + "\n", timeoutMs);
    }

    public static synchronized void stop(Context context) {
        try {
            if (isRunning()) sendOnce(port, "{\"cmd\": \"exit\"}\n", 2000);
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

    /** 状态快照：不拿类锁，避免与 ensureStarted/exec 的等待互相阻塞（监控页每 2s 调用）。 */
    public static JSONObject status() {
        JSONObject o = new JSONObject();
        try {
            int p = port();
            o.put("running", p > 0);
            o.put("port", p);
        } catch (Exception ignored) {
        }
        return o;
    }

    private static String pyStr(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
