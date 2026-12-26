package com.wumin.automation.tool;

import com.wumin.host.core.util.NativeExec;
import com.wumin.host.core.util.ProcessCompat;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.wumin.automation.tool.AgentTools.*;

/**
 * 作业与终端运行期：后台 shell 作业、交互式终端会话，以及它们共用的
 * 进程生命周期管理（启动、读输出、清理、超时终止）。
 *
 * 从 AgentTools 整体搬出（含 Job / TermSession 两个内部类与
 * EXEC / JOBS / TERMS / TERM_IDLE_MS 四个字段）。
 *
 * 为什么连状态一起搬：这些方法是同一个状态机的操作，
 * 字段与方法的生命周期必须一致，拆开会让「谁能改 JOBS」变得含糊。
 */


final class AgentShellRuntime {

    private AgentShellRuntime() {
    }

    static final ExecutorService EXEC = Executors.newCachedThreadPool();
    static final Map<String, Job> JOBS = new ConcurrentHashMap<>();
    static final Map<String, TermSession> TERMS = new ConcurrentHashMap<>();
    static final long TERM_IDLE_MS = 15 * 60 * 1000L;

    static final class Job {
        final String id;
        final String name;
        final StringBuilder output = new StringBuilder();
        volatile String stage = "running";
        volatile int rc = -1;
        volatile long startedAt = System.currentTimeMillis();
        volatile long endedAt = 0;
        volatile Process process;
        volatile boolean cancelled;

        Job(String id, String name) {
            this.id = id;
            this.name = name;
        }

        boolean running() {
            return endedAt == 0;
        }
    }

    private static final class TermSession {
        final String id;
        final Process process;
        final java.io.BufferedWriter stdin;
        final StringBuilder output = new StringBuilder();
        volatile long readOffset = 0;
        volatile long lastUsed = System.currentTimeMillis();
        volatile boolean eof;

        TermSession(String id, Process process, java.io.BufferedWriter stdin) {
            this.id = id;
            this.process = process;
            this.stdin = stdin;
        }

        boolean running() {
            return ProcessCompat.isAlive(process);
        }
    }

    static JSONObject shellExec(Context context, JSONObject a) throws Exception {
        String cmd = requireString(a, "cmd");
        if (a.optBoolean("async", false)) {
            JSONObject job = jobStart(context, cmd, "", a.optLong("timeout_ms", 0));
            job.put("async", true);
            return job;
        }
        long timeout = Math.max(1000, Math.min(MAX_SYNC_SHELL_MS, a.optLong("timeout_ms", 20000)));
        String cwd = a.optString("cwd", "");
        if (cwd.isEmpty()) {
            cwd = new File(context.getFilesDir(), "home").getAbsolutePath();
        }
        // 子进程继承的工作目录可能失效，先显式 cd 一次
        String effectiveCmd = "cd " + shellQuote(cwd) + " 2>/dev/null; " + cmd;
        JSONObject r = runProcess(context, new String[]{
                new File(new File(context.getFilesDir(), "usr"), "bin/bash").getAbsolutePath(),
                "--noprofile", "--norc", "-c", effectiveCmd}, timeout, cwd, a.optJSONObject("env"));
        if (a.optBoolean("clean", true)) {
            r.put("output", cleanBanner(r.optString("output", "")));
        }
        r.put("ok", r.optBoolean("rc") == Boolean.TRUE ? Boolean.TRUE
                : r.optInt("rc", -1) == 0);
        return r;
    }

    static JSONObject runProcess(Context context, String[] command, long timeoutMs)
            throws Exception {
        return runProcess(context, command, timeoutMs, "", null);
    }

    static Map<String, String> baseEnv(Context context) {
        File files = context.getFilesDir();
        File usr = new File(files, "usr");
        File home = new File(files, "home");
        String nativeLib = context.getApplicationInfo().nativeLibraryDir;
        Map<String, String> env = new java.util.HashMap<>();
        env.put("PATH", new File(usr, "bin").getAbsolutePath() + ":" + nativeLib
                + ":" + System.getenv("PATH"));
        env.put("PREFIX", files.getAbsolutePath());
        env.put("HOME", home.getAbsolutePath());
        env.put("PWD", home.getAbsolutePath());
        env.put("TMPDIR", new File(usr, "tmp").getAbsolutePath());
        env.put("LANG", "C.UTF-8");
        env.put("LC_ALL", "C.UTF-8");
        env.put("TERM", "xterm-256color");
        env.put("PYTHONIOENCODING", "utf-8");
        env.put("PYTHONPATH", new File(usr, "lib/python3.14").getAbsolutePath()
                + ":" + new File(usr, "lib/python3.14/site-packages").getAbsolutePath());
        String torchLib = new File(usr, "lib/python3.14/site-packages/torch/lib").getAbsolutePath();
        String onnxLibs = new File(usr, "lib/onnxlibs").getAbsolutePath();
        env.put("LD_LIBRARY_PATH", new File(usr, "lib").getAbsolutePath() + ":" + onnxLibs + ":"
                + torchLib + ":" + nativeLib
                + ":" + new File(usr, "lib/python3.14/lib-dynload").getAbsolutePath());
        File libPython = new File(nativeLib, "libpython3.14.so");
        if (libPython.isFile()) {
            // onnx 的 C++ 扩展需要 Python 符号；预加载 libpython 即可解析
            env.put("LD_PRELOAD", libPython.getAbsolutePath());
        }
        File interceptor = new File(usr, "bin/exec_interceptor");
        if (interceptor.isFile()) {
            String preload = env.get("LD_PRELOAD");
            env.put("LD_PRELOAD", preload == null || preload.isEmpty()
                    ? interceptor.getAbsolutePath()
                    : interceptor.getAbsolutePath() + ":" + preload);
        }
        env.put("PIP_INDEX_URL", "https://pypi.tuna.tsinghua.edu.cn/simple");
        env.put("PIP_TRUSTED_HOST", "pypi.tuna.tsinghua.edu.cn");
        // NDK 工具链（存在则自动配置）
        File ndkDir = new File(home, "ndk");
        File[] ndks = ndkDir.listFiles();
        if (ndks != null) {
            for (File ndk : ndks) {
                File toolchain = new File(ndk, "toolchains/llvm/prebuilt/linux-arm64");
                File clang = new File(toolchain, "bin/clang");
                if (!clang.isFile()) continue;
                env.put("CC", clang.getAbsolutePath());
                env.put("CXX", new File(toolchain, "bin/clang++").getAbsolutePath());
                env.put("AR", new File(toolchain, "bin/llvm-ar").getAbsolutePath());
                env.put("RANLIB", new File(toolchain, "bin/llvm-ranlib").getAbsolutePath());
                env.put("STRIP", new File(toolchain, "bin/llvm-strip").getAbsolutePath());
                File sysroot = new File(toolchain, "sysroot");
                env.put("SYSROOT", sysroot.getAbsolutePath());
                env.put("CPATH", new File(sysroot, "usr/include").getAbsolutePath());
                env.put("LIBRARY_PATH", new File(sysroot, "usr/lib/aarch64-linux-android/24")
                        .getAbsolutePath());
                env.put("PATH", new File(toolchain, "bin").getAbsolutePath() + ":" + env.get("PATH"));
                break;
            }
        }
        return env;
    }

    static void drain(InputStream in, StringBuilder out) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (out.length() < MAX_OUTPUT_CHARS) out.append(line).append('\n');
            }
        } catch (Exception ignored) {
        }
    }

    private static void killTree(Process process, Context context) {
        try {
            process.destroy();
            ProcessCompat.waitFor(process, 800);
        } catch (Exception ignored) {
        }
        if (ProcessCompat.isAlive(process)) {
            ProcessCompat.destroyForcibly(process);
        }
    }

    private static boolean waitForever(Process process) {
        try {
            process.waitFor();
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    static String newJobId() {
        return "job-" + Long.toString(System.currentTimeMillis(), 36) + "-" + (JOBS.size() + 1);
    }

    static JSONObject jobStart(Context context, String cmd, String name) throws Exception {
        return jobStart(context, cmd, name, 0);
    }

    static JSONObject jobList() throws Exception {
        JSONArray arr = new JSONArray();
        for (Job job : JOBS.values()) {
            JSONObject o = new JSONObject();
            o.put("id", job.id);
            o.put("name", job.name);
            o.put("stage", job.stage);
            o.put("running", job.running());
            o.put("rc", job.rc);
            arr.put(o);
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("count", arr.length());
        o.put("jobs", arr);
        return o;
    }

    static JSONObject jobStatus(String id, int tail) throws Exception {
        Job job = JOBS.get(id);
        if (job == null) throw new ParamException("未知任务: " + id);
        String output = job.output.toString();
        if (tail > 0 && output.length() > tail) output = output.substring(output.length() - tail);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("id", job.id);
        o.put("name", job.name);
        o.put("stage", job.stage);
        o.put("running", job.running());
        o.put("rc", job.rc);
        o.put("elapsedMs", (job.endedAt == 0 ? System.currentTimeMillis() : job.endedAt) - job.startedAt);
        o.put("output", output);
        return o;
    }

    static JSONObject jobCancel(String id) throws Exception {
        Job job = JOBS.get(id);
        if (job == null) throw new ParamException("未知任务: " + id);
        Process process = job.process;
        boolean killed = false;
        if (process != null && job.running()) {
            ProcessCompat.destroyForcibly(process);
            killed = true;
            job.cancelled = true;
            job.stage = "cancelled";
        }
        JSONObject o = new JSONObject();
        o.put("ok", killed);
        o.put("id", id);
        return o;
    }

    private static void cleanupJobs() {
        if (JOBS.size() < 30) return;
        List<String> finished = new ArrayList<>();
        for (Job job : JOBS.values()) {
            if (!job.running()) finished.add(job.id);
        }
        int remove = finished.size() - 20;
        for (int i = 0; i < remove && i < finished.size(); i++) {
            JOBS.remove(finished.get(i));
        }
    }

    private static void closeSession(TermSession session) {
        try {
            session.stdin.write("exit\n");
            session.stdin.flush();
        } catch (Exception ignored) {
        }
        try {
            ProcessCompat.destroyForcibly(session.process);
        } catch (Exception ignored) {
        }
        TERMS.remove(session.id);
    }

    private static void cleanupTerminals() {
        long now = System.currentTimeMillis();
        for (TermSession session : new ArrayList<>(TERMS.values())) {
            if (!session.running() || now - session.lastUsed > TERM_IDLE_MS) {
                closeSession(session);
            }
        }
    }

    static JSONObject termStart(Context context, String cwd) throws Exception {
        cleanupTerminals();
        if (TERMS.size() >= 4) throw new IllegalStateException("会话数已达上限（4），先 term_close");
        File usr = new File(context.getFilesDir(), "usr");
        File home = new File(context.getFilesDir(), "home");
        ProcessBuilder pb = new ProcessBuilder(NativeExec.wrap(
                new File(usr, "bin/bash").getAbsolutePath(), "--noprofile", "--norc",
                "-c", "cd " + shellQuote((cwd == null || cwd.isEmpty()
                        ? home.getAbsolutePath() : cwd)) + " 2>/dev/null; exec bash --noprofile --norc -s"));
        Map<String, String> env = pb.environment();
        env.clear();
        env.putAll(baseEnv(context));
        pb.redirectErrorStream(true);
        File dir = (cwd == null || cwd.isEmpty()) ? home : new File(cwd);
        if (dir.isDirectory()) {
            pb.directory(dir);
            env.put("PWD", dir.getAbsolutePath());
        }
        Process process = pb.start();

        final TermSession session = new TermSession(
                "term-" + Long.toString(System.currentTimeMillis(), 36),
                process,
                new java.io.BufferedWriter(new java.io.OutputStreamWriter(process.getOutputStream())));
        TERMS.put(session.id, session);
        Thread reader = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                char[] buf = new char[4096];
                int n;
                while ((n = r.read(buf)) > 0) {
                    synchronized (session.output) {
                        session.output.append(buf, 0, n);
                        if (session.output.length() > MAX_OUTPUT_CHARS * 2) {
                            int drop = session.output.length() - (int) MAX_OUTPUT_CHARS;
                            session.output.delete(0, drop);
                            session.readOffset = Math.max(0, session.readOffset - drop);
                        }
                        session.output.notifyAll();
                    }
                }
            } catch (Exception ignored) {
            } finally {
                synchronized (session.output) {
                    session.eof = true;
                    session.output.notifyAll();
                }
            }
        });
        reader.setDaemon(true);
        reader.start();

        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("session", session.id);
        o.put("cwd", dir.getAbsolutePath());
        return o;
    }

    static JSONObject termRead(String id, long waitMs, int maxChars) throws Exception {
        TermSession session = TERMS.get(id);
        if (session == null) throw new ParamException("未知会话: " + id);
        long deadline = System.currentTimeMillis() + Math.max(0, Math.min(30_000, waitMs));
        int limit = Math.max(200, Math.min((int) MAX_OUTPUT_CHARS, maxChars));
        String chunk;
        synchronized (session.output) {
            // 有新输出时 reader 线程 notifyAll，避免 100ms 轮询带来的额外延迟。
            while (session.output.length() <= session.readOffset && !session.eof) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) break;
                session.output.wait(remaining);
            }
            int len = session.output.length();
            int from = (int) Math.min(session.readOffset, len);
            chunk = session.output.substring(from);
            session.readOffset = len;
        }
        if (chunk.length() > limit) chunk = chunk.substring(chunk.length() - limit);
        session.lastUsed = System.currentTimeMillis();
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("session", id);
        o.put("running", session.running());
        o.put("output", chunk);
        return o;
    }

    static JSONObject termWrite(String id, String input, boolean newline) throws Exception {
        TermSession session = TERMS.get(id);
        if (session == null) throw new ParamException("未知会话: " + id);
        if (!session.running()) throw new IllegalStateException("会话已退出");
        session.stdin.write(input);
        if (newline) session.stdin.write("\n");
        session.stdin.flush();
        session.lastUsed = System.currentTimeMillis();
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("session", id);
        return o;
    }

    static JSONObject termClose(String id) throws Exception {
        TermSession session = TERMS.get(id);
        if (session == null) throw new ParamException("未知会话: " + id);
        closeSession(session);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("session", id);
        return o;
    }

    static JSONObject termList() throws Exception {
        cleanupTerminals();
        JSONArray arr = new JSONArray();
        for (TermSession session : TERMS.values()) {
            JSONObject o = new JSONObject();
            o.put("session", session.id);
            o.put("running", session.running());
            o.put("idleMs", System.currentTimeMillis() - session.lastUsed);
            arr.put(o);
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("count", arr.length());
        o.put("sessions", arr);
        return o;
    }


    static JSONObject runProcess(Context context, String[] command, long timeoutMs,
                                         String cwd, JSONObject extraEnv) throws Exception {
        File home = new File(context.getFilesDir(), "home");
        ProcessBuilder pb = new ProcessBuilder(NativeExec.wrap(command));
        Map<String, String> env = pb.environment();
        env.clear();
        env.putAll(baseEnv(context));
        if (extraEnv != null) {
            java.util.Iterator<String> keys = extraEnv.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                env.put(key, extraEnv.optString(key, ""));
            }
        }
        pb.redirectErrorStream(true);
        File dir = (cwd == null || cwd.isEmpty()) ? home : new File(cwd);
        if (dir.isDirectory()) {
            pb.directory(dir);
            env.put("PWD", dir.getAbsolutePath());
        }
        Process process = pb.start();
        StringBuilder out = new StringBuilder();
        Thread reader = new Thread(() -> drain(process.getInputStream(), out));
        reader.start();
        boolean finished = ProcessCompat.waitFor(process, Math.max(1000, timeoutMs));
        if (!finished) ProcessCompat.destroyForcibly(process);
        reader.join(800);
        JSONObject o = new JSONObject();
        o.put("ok", finished && process.exitValue() == 0);
        o.put("rc", finished ? process.exitValue() : -1);
        o.put("timeout", !finished);
        o.put("output", out.toString());
        return o;
    }

    static JSONObject jobStart(Context context, String cmd, String name, long timeoutMs)
            throws Exception {
        cleanupJobs();
        final long jobTimeout = Math.max(0, timeoutMs);
        final Job job = new Job(newJobId(), name == null || name.isEmpty() ? cmd : name);
        JOBS.put(job.id, job);
        final File usr = new File(context.getFilesDir(), "usr");
        final File home = new File(context.getFilesDir(), "home");
        EXEC.execute(() -> {
            try {
                File homeDir = new File(context.getFilesDir(), "home");
                ProcessBuilder pb = new ProcessBuilder(NativeExec.wrap(
                        new File(usr, "bin/bash").getAbsolutePath(),
                        "--noprofile", "--norc", "-c",
                        "cd " + shellQuote(homeDir.getAbsolutePath()) + " 2>/dev/null; " + cmd));
                Map<String, String> env = pb.environment();
                env.clear();
                env.putAll(baseEnv(context));
                pb.redirectErrorStream(true);
                if (home.isDirectory()) pb.directory(home);
                Process process = pb.start();
                job.process = process;
                Thread drainer = new Thread(() -> drain(process.getInputStream(), job.output));
                drainer.start();
                boolean finished = jobTimeout <= 0
                        ? waitForever(process)
                        : ProcessCompat.waitFor(process, jobTimeout);
                if (!finished) {
                    killTree(process, context);
                    job.stage = "timeout";
                    job.rc = -1;
                } else {
                    drainer.join(800);
                    job.rc = process.exitValue();
                }
                if (!job.cancelled && !"timeout".equals(job.stage)) {
                    job.stage = job.rc == 0 ? "done" : "failed";
                }
            } catch (Exception e) {
                if (!job.cancelled) job.stage = "failed";
                job.output.append(String.valueOf(e.getMessage()));
            } finally {
                job.endedAt = System.currentTimeMillis();
            }
        });
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("jobId", job.id);
        o.put("name", job.name);
        return o;
    }
}
