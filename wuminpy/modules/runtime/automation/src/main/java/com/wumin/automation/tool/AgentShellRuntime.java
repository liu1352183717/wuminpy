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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
        /** 保护“启动进程 / 取消停止”的竞态：取消若先获得锁，worker 不再启动进程。 */
        final Object lock = new Object();
        volatile String stage = "running";
        volatile int rc = -1;
        volatile long startedAt = System.currentTimeMillis();
        volatile long endedAt = 0;
        volatile Process process;
        volatile int pid = -1;
        volatile int pgid = -1;
        volatile boolean setsidUsed;
        volatile boolean stopRequested;
        volatile McpTaskManager.StopCause stopCause;
        volatile String stopReason = "";
        volatile boolean cleanupFailed;
        volatile int remainingProcesses;
        volatile boolean cancelled;
        volatile McpTaskManager.Task task;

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
            if (job.task != null) o.put("task_id", job.task.id);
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
        if (job.task != null) o.put("task_id", job.task.id);
        return o;
    }

    static JSONObject jobCancel(String id) throws Exception {
        Job job = JOBS.get(id);
        if (job == null) throw new ParamException("未知任务: " + id);
        JSONObject o = new JSONObject();
        o.put("id", id);
        McpTaskManager.Task task = job.task;
        if (task == null) {
            o.put("ok", false);
            o.put("killed", false);
            o.put("error", "shell_job 缺少任务记录");
            return o;
        }
        // 统一进入任务管理器：与自动超时竞争时由首次停止请求决定原因；
        // 超时已先行时这里不会把结果改成 cancelled。
        JSONObject r = McpTaskManager.cancel(task.id(), "job_cancel");
        boolean cancelled = r.optBoolean("cancelled", false);
        o.put("ok", r.optBoolean("ok", false) && cancelled);
        o.put("killed", r.optBoolean("ok", false) && cancelled);
        o.put("state", r.optString("state", ""));
        o.put("task_id", task.id());
        if (!cancelled) {
            if (r.has("error")) o.put("error", r.optString("error"));
            else if (r.optBoolean("cancelling", false)) {
                o.put("error", "取消清理进行中，等待执行器确认");
            }
        }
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
        final McpTaskManager.Task task = McpTaskManager.start("shell_job", job.name, jobTimeout,
                (cause, reason) -> {
                    boolean gone = stopJob(job, cause,
                            reason == null || reason.isEmpty() ? "shell_job 取消" : reason);
                    if (!gone) {
                        throw new IllegalStateException("shell_job 进程组未能在时限内全部退出");
                    }
                    return true;
                },
                job.id, null);
        job.task = task;
        final File usr = new File(context.getFilesDir(), "usr");
        final File home = new File(context.getFilesDir(), "home");
        File pidDir = new File(context.getCacheDir(), "mcp_job_pids");
        if (!pidDir.isDirectory()) pidDir.mkdirs();
        final File pidFile = new File(pidDir, job.id + ".pid");
        EXEC.execute(() -> runJob(context, cmd, job, usr, home, jobTimeout, pidFile));
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("jobId", job.id);
        o.put("name", job.name);
        o.put("task_id", task.id);
        return o;
    }

    // ================= Shell Job 进程组管理 =================

    static final class ProcInfo {
        int pid;
        int ppid;
        int pgrp;
        char state;
    }

    private static void runJob(Context context, String cmd, Job job, File usr, File home,
                               long jobTimeout, File pidFile) {
        Process process = null;
        Thread drainer = null;
        try {
            List<String> command = buildJobCommand(job, usr, home, cmd, pidFile);
            ProcessBuilder pb = new ProcessBuilder(command);
            Map<String, String> env = pb.environment();
            env.clear();
            env.putAll(baseEnv(context));
            pb.redirectErrorStream(true);
            if (home.isDirectory()) pb.directory(home);
            synchronized (job.lock) {
                if (job.stopRequested) {
                    // 取消在进程创建前到达：不再启动任何进程；stage/endedAt 由 stopJob 清理完成后写入。
                    return;
                }
                Process p = pb.start();
                process = p;
                job.process = p;
                // PID 由 shell 包装器在 exec 目标前写入；setsid 下 PID == PGID。
                job.pid = readPidFile(pidFile, 1200);
                job.pgid = job.setsidUsed && job.pid > 0 ? resolvePgid(job.pid) : -1;
            }
            final Process running = process;
            drainer = new Thread(() -> drain(running.getInputStream(), job.output));
            drainer.setDaemon(true);
            drainer.start();
            boolean finished = jobTimeout <= 0
                    ? waitForever(process)
                    : ProcessCompat.waitFor(process, jobTimeout);
            if (job.stopRequested) {
                // 停止请求已由任务管理器接管（清理钩子负责回收与终态提交）。
                return;
            }
            if (!finished) {
                // 自检超时也必须进入任务管理器，与自动超时定时器竞争同一停止入口。
                McpTaskManager.requestTimeout(job.task.id(), "shell_job 超时");
                return;
            }
            int rc = process.exitValue();
            boolean clean = cleanupLingeringAfterExit(job, process, job.pgid, job.pid);
            if (drainer != null) drainer.join(800);
            McpTaskManager.Task current;
            String stage;
            boolean cleanupFailed;
            int remaining;
            synchronized (job.lock) {
                job.rc = rc;
                if (job.stopRequested) return;
                job.cleanupFailed = !clean;
                job.stage = !clean ? "cleanup_failed" : (rc == 0 ? "done" : "failed");
                if (job.endedAt == 0) job.endedAt = System.currentTimeMillis();
                current = job.task;
                stage = job.stage;
                cleanupFailed = job.cleanupFailed;
                remaining = job.remainingProcesses;
                // 在 job.lock 内与 stopJob 的停止判定串行：自然结束要么整体胜出（completed+done），
                // 要么停止流程先置 stopRequested 后由停止原因统一结算，避免 job 与 task 状态分叉。
                if (current != null) {
                    if (cleanupFailed) {
                        current.fail("shell_job 进程清理失败（残留 " + remaining + " 个进程）");
                    } else if ("done".equals(stage)) {
                        current.complete("rc=" + rc);
                    } else {
                        current.fail("rc=" + rc + " " + stage);
                    }
                }
            }
        } catch (Throwable e) {
            if (job.stopRequested) return;
            Process p = job.process;
            int pg = job.pgid;
            int pd = job.pid;
            if (p != null || pg > 0) terminateJobProcesses(pg, pd, p);
            synchronized (job.lock) {
                // 清理可能已在异常回收期间接管：由 stopJob 统一写 endedAt/终态。
                if (job.stopRequested) return;
                job.stage = "failed";
                job.rc = -1;
                job.output.append(String.valueOf(e.getMessage()));
                job.endedAt = System.currentTimeMillis();
                McpTaskManager.Task current = job.task;
                if (current != null) current.fail("shell_job 执行异常: " + e);
            }
        } finally {
            // 各路径职责：自然结束/执行异常各自写 endedAt；取消与超时由 stopJob 清理完成后写；
            // 等待清理线程排队期间不写 endedAt，保持 job_status.running=true。
            if (drainer != null) {
                try {
                    drainer.join(300);
                } catch (InterruptedException ignored) {
                }
            }
            try {
                //noinspection ResultOfMethodCallIgnored
                pidFile.delete();
            } catch (Throwable ignored) {
            }
        }
    }

    private static List<String> buildJobCommand(Job job, File usr, File home, String cmd,
                                                File pidFile) {
        List<String> command = new ArrayList<>();
        boolean setsidUsed = false;
        File systemSetsid = new File("/system/bin/setsid");
        File toybox = new File("/system/bin/toybox");
        List<String> prefix = new ArrayList<>();
        if (systemSetsid.canExecute()) {
            prefix.add(systemSetsid.getAbsolutePath());
            setsidUsed = true;
        } else if (toybox.canExecute()) {
            prefix.add(toybox.getAbsolutePath());
            prefix.add("setsid");
            setsidUsed = true;
        }
        command.addAll(prefix);
        job.setsidUsed = setsidUsed;
        String bashPath = new File(usr, "bin/bash").getAbsolutePath();
        String script = "cd " + shellQuote(home.getAbsolutePath()) + " 2>/dev/null; " + cmd;
        // setsid 会直接 exec 传入的命令（PID/PGID 保持不变），从而让整个作业及其子进程
        // 处在独立会话/进程组中；先用 sh 包装器把 $$ 写入 pidfile 再 exec 真正的命令，
        // 这样无需依赖 Java Process.pid()（Android SDK 不提供），PID == PGID。
        command.add("/system/bin/sh");
        command.add("-c");
        command.add("echo $$ > \"$1\"; shift; exec \"$@\"");
        command.add("sh");
        command.add(pidFile.getAbsolutePath());
        String[] wrapped = NativeExec.wrap(bashPath, "--noprofile", "--norc", "-c", script);
        for (String part : wrapped) command.add(part);
        return command;
    }

    private static int readPidFile(File pidFile, long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(100, timeoutMs);
        while (System.currentTimeMillis() < deadline) {
            try {
                if (pidFile.isFile() && pidFile.length() > 0) {
                    try (BufferedReader r = new BufferedReader(new java.io.FileReader(pidFile))) {
                        String line = r.readLine();
                        if (line != null) {
                            int pid = Integer.parseInt(line.trim());
                            if (pid > 0) return pid;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return -1;
            }
        }
        return -1;
    }

    private static int resolvePgid(int pid) {
        ProcInfo info = readProc(pid);
        if (info != null && info.pgrp > 0) return info.pgrp;
        return pid; // setsid 成功时 PGID == leader PID
    }

    private static ProcInfo readProc(int pid) {
        File file = new File("/proc/" + pid + "/stat");
        try (BufferedReader reader = new BufferedReader(new java.io.FileReader(file))) {
            return parseProcStat(reader.readLine(), pid);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static ProcInfo parseProcStat(String line, int pid) {
        if (line == null) return null;
        int close = line.lastIndexOf(')');
        if (close < 0 || close + 2 >= line.length()) return null;
        String[] parts = line.substring(close + 2).trim().split("\\s+");
        if (parts.length < 3 || parts[0].isEmpty()) return null;
        try {
            ProcInfo info = new ProcInfo();
            info.pid = pid;
            info.state = parts[0].charAt(0);
            info.ppid = Integer.parseInt(parts[1]);
            info.pgrp = Integer.parseInt(parts[2]);
            return info;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<ProcInfo> readAllProcs() {
        List<ProcInfo> result = new ArrayList<>();
        String[] names = new File("/proc").list();
        if (names == null) return result;
        for (String name : names) {
            if (name.isEmpty() || !Character.isDigit(name.charAt(0))) continue;
            int pid;
            try {
                pid = Integer.parseInt(name);
            } catch (Throwable ignored) {
                continue;
            }
            ProcInfo info = readProc(pid);
            if (info != null) result.add(info);
        }
        return result;
    }

    private static boolean aliveState(ProcInfo info) {
        return info != null && info.state != 'Z' && info.state != 'X' && info.state != 'x';
    }

    private static Set<Integer> collectDescendants(int rootPid) {
        Set<Integer> result = new HashSet<>();
        if (rootPid <= 0) return result;
        List<ProcInfo> procs = readAllProcs();
        Set<Integer> parents = new HashSet<>();
        parents.add(rootPid);
        boolean changed = true;
        while (changed) {
            changed = false;
            for (ProcInfo p : procs) {
                if (!parents.contains(p.pid) && parents.contains(p.ppid)) {
                    parents.add(p.pid);
                    result.add(p.pid);
                    changed = true;
                }
            }
        }
        return result;
    }

    private static boolean isDescendant(int pid, int rootPid, List<ProcInfo> procs) {
        if (pid <= 0 || pid == rootPid) return false;
        int cur = pid;
        for (int depth = 0; depth < 64; depth++) {
            int parent = -1;
            for (ProcInfo p : procs) {
                if (p.pid == cur) {
                    parent = p.ppid;
                    break;
                }
            }
            if (parent <= 0) return false;
            if (parent == rootPid) return true;
            if (parent == cur) return false;
            cur = parent;
        }
        return false;
    }

    /**
     * 判断作业是否仍有存活的进程：
     * 有进程组时扫描 /proc 中同一 pgrp 的非僵尸进程；无 setsid 时退化为进程树/进程存活检查。
     */
    private static boolean jobHasRemaining(int pgid, int pid, Process process,
                                           Set<Integer> knownFallback) {
        if (pgid > 0) {
            for (ProcInfo p : readAllProcs()) {
                if (p.pgrp == pgid && aliveState(p)) return true;
            }
            return false;
        }
        if (process != null && ProcessCompat.isAlive(process)) return true;
        if (knownFallback != null) {
            for (int p : knownFallback) {
                if (aliveState(readProc(p))) return true;
            }
        }
        if (pid > 0) {
            List<ProcInfo> procs = readAllProcs();
            for (ProcInfo p : procs) {
                if (aliveState(p) && isDescendant(p.pid, pid, procs)) return true;
            }
        }
        return false;
    }

    private static boolean waitJobGone(int pgid, int pid, Process process,
                                       Set<Integer> fallback, long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(0, timeoutMs);
        while (true) {
            if (!jobHasRemaining(pgid, pid, process, fallback)) return true;
            if (System.currentTimeMillis() >= deadline) return false;
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return !jobHasRemaining(pgid, pid, process, fallback);
            }
        }
    }

    private static void sendSignal(int pid, int signal) {
        if (pid <= 0) return;
        try {
            android.os.Process.sendSignal(pid, signal);
        } catch (Throwable ignored) {
        }
    }

    private static void sendGroupSignal(int pgid, int signal) {
        if (pgid <= 0) return;
        try {
            Process kill = new ProcessBuilder("/system/bin/kill", "-" + signal, "-" + pgid)
                    .redirectErrorStream(true).start();
            ProcessCompat.waitFor(kill, 300);
            if (ProcessCompat.isAlive(kill)) ProcessCompat.destroyForcibly(kill);
        } catch (Throwable ignored) {
        }
    }

    private static boolean terminateJobProcesses(int pgid, int pid, Process process) {
        Set<Integer> fallback = new HashSet<>();
        if (pgid <= 0) {
            if (process != null) {
                try {
                    process.destroy();
                } catch (Throwable ignored) {
                }
            }
            if (pid > 0) {
                fallback.addAll(collectDescendants(pid));
                for (int child : fallback) sendSignal(child, 9);
            }
        } else {
            sendGroupSignal(pgid, 15);
            if (waitJobGone(pgid, pid, process, fallback, 250)) {
                if (process != null) ProcessCompat.waitFor(process, 200);
                return true;
            }
            sendGroupSignal(pgid, 9);
        }
        if (process != null && ProcessCompat.isAlive(process)) {
            ProcessCompat.destroyForcibly(process);
        }
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            if (pgid <= 0) {
                if (pid > 0) {
                    fallback.addAll(collectDescendants(pid));
                    for (int child : fallback) sendSignal(child, 9);
                }
                if (process != null && ProcessCompat.isAlive(process)) {
                    ProcessCompat.destroyForcibly(process);
                }
            } else if (jobHasRemaining(pgid, pid, process, fallback)) {
                sendGroupSignal(pgid, 9);
            }
            if (!jobHasRemaining(pgid, pid, process, fallback)) {
                if (process != null) ProcessCompat.waitFor(process, 200);
                return true;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return !jobHasRemaining(pgid, pid, process, fallback);
    }

    private static boolean cleanupLingeringAfterExit(Job job, Process process, int pgid, int pid) {
        if (pgid > 0) {
            if (!jobHasRemaining(pgid, pid, null, null)) return true;
            sendGroupSignal(pgid, 15);
            if (!waitJobGone(pgid, pid, null, null, 200)) sendGroupSignal(pgid, 9);
            return waitJobGone(pgid, pid, null, null, 3000);
        }
        return true;
    }

    /**
     * 统一停止一个 Shell Job：置停止标记（若 worker 尚未启动进程，它会在锁内看到并放弃启动），
     * 回收整个进程组（SIGTERM→SIGKILL）并等待所有存活进程退出后才结算任务。
     */
    private static boolean stopJob(Job job, McpTaskManager.StopCause cause, String reason) {
        if (job == null) return true;
        Process process;
        int pgid;
        int pid;
        synchronized (job.lock) {
            if ("done".equals(job.stage) || "failed".equals(job.stage)) {
                // 作业已自然结束并提交结果：不改写 job 状态，也不再按停止原因覆盖任务终态。
                if (job.endedAt == 0) job.endedAt = System.currentTimeMillis();
                return true;
            }
            if (!job.stopRequested) {
                job.stopRequested = true;
                job.stopCause = cause == null ? McpTaskManager.StopCause.CANCEL : cause;
                job.stopReason = reason == null ? "" : reason;
                job.cancelled = job.stopCause != McpTaskManager.StopCause.TIMEOUT;
            }
            job.stage = job.stopCause == McpTaskManager.StopCause.TIMEOUT
                    ? "timeout" : "cancelled";
            process = job.process;
            pgid = job.pgid;
            pid = job.pid;
        }
        boolean gone;
        if (process == null && pgid <= 0) {
            gone = true;
        } else {
            gone = terminateJobProcesses(pgid, pid, process);
        }
        synchronized (job.lock) {
            if (!gone) {
                job.cleanupFailed = true;
                job.stage = "cleanup_failed";
                job.remainingProcesses = countRemaining(pgid, pid, process);
            } else {
                job.rc = -1;
            }
            if (job.endedAt == 0) job.endedAt = System.currentTimeMillis();
        }
        return gone;
    }

    private static int countRemaining(int pgid, int pid, Process process) {
        if (pgid > 0) {
            int count = 0;
            for (ProcInfo p : readAllProcs()) {
                if (p.pgrp == pgid && aliveState(p)) count++;
            }
            return count;
        }
        int count = 0;
        if (process != null && ProcessCompat.isAlive(process)) count++;
        if (pid > 0) {
            List<ProcInfo> procs = readAllProcs();
            for (ProcInfo p : procs) {
                if (aliveState(p) && isDescendant(p.pid, pid, procs)) count++;
            }
        }
        return count;
    }

}
