package com.wumin.ai;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import com.wumin.logger.AppLog;

import com.wumin.core.AppContext;
import com.wumin.merminal.TerminalController;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * AI 终端命令执行桥接
 * <p>
 * 为 Python AI Agent 提供终端命令执行能力。
 * 采用双通道策略：
 * 1. ProcessBuilder 直接执行 — 获取干净的 stdout/stderr + exit code
 * 2. TerminalController 同步发送 — 用户可在终端中看到命令执行过程
 * <p>
 * 支持超时控制、工作目录设置、环境变量注入。
 */
public class AITerminalBridge {
    private static final String TAG = "AITerminalBridge";
    private static final int DEFAULT_TIMEOUT_MS = 30_000;  // 30 秒默认超时
    private static final int MAX_TIMEOUT_MS = 120_000;     // 2 分钟最大超时
    private static final int MAX_OUTPUT_CHARS = 4_000;     // 输出截断阈值（过大输出对大模型无意义）

    /**
     * 执行一条 Shell 命令并返回结果
     *
     * @param command   要执行的命令（通过 sh -c 执行）
     * @param timeoutMs 超时毫秒数，0 或负值使用默认 30 秒
     * @return 命令输出（stdout + stderr 合并），包含 exit code
     */
    public static String executeCommand(String command, int timeoutMs) {
        if (command == null || command.trim().isEmpty()) {
            return "ERROR: 命令不能为空";
        }

        int timeout = (timeoutMs > 0) ? Math.min(timeoutMs, MAX_TIMEOUT_MS) : DEFAULT_TIMEOUT_MS;

        // ── 1. 同步发送到终端，用户可见 ────────────────────────
        sendToTerminal(command);

        // ── 2. 通过 ProcessBuilder 直接执行 ────────────────────
        StringBuilder output = new StringBuilder();
        Process process = null;
        int exitCode = -1;

        try {
            ProcessBuilder pb = new ProcessBuilder("sh", "-c", command);
            // 设置工作目录（如果有的话，默认使用 /sdcard/pyscripts）
            String scriptsDir = AIAgentBridge.getScriptsDir();
            if (scriptsDir != null && !scriptsDir.isEmpty()) {
                pb.directory(new java.io.File(scriptsDir));
            }
            pb.redirectErrorStream(true); // 合并 stderr 到 stdout

            // 注入常用环境变量
            Map<String, String> env = pb.environment();
            env.put("HOME", "/data/data/" + getPackageName() + "/files/home");
            env.put("TMPDIR", "/data/local/tmp");
            env.put("PATH", "/sbin:/system/sbin:/system/bin:/system/xbin:/data/data/" +
                    getPackageName() + "/files/usr/bin");

            process = pb.start();

            // 读取输出（在独立线程中，防止阻塞）
            Process finalProcess = process;
            Thread readerThread = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(finalProcess.getInputStream()))) {
                    String line;
                    int chars = 0;
                    while ((line = br.readLine()) != null && chars < MAX_OUTPUT_CHARS) {
                        synchronized (output) {
                            output.append(line).append("\n");
                        }
                        chars += line.length() + 1;
                    }
                    if (chars >= MAX_OUTPUT_CHARS) {
                        synchronized (output) {
                            output.append("\n\n[输出已截断，共 ").append(MAX_OUTPUT_CHARS)
                                    .append(" 字符。请使用 grep 或 head/tail 进一步筛选，或缩小命令范围。]");
                        }
                    }
                } catch (Exception e) {
                    AppLog.w(TAG, "读取进程输出异常", e);
                }
            });
            readerThread.start();

            // 等待进程结束或超时（Process.waitFor(long,TimeUnit)/destroyForcibly 需 API 26，minSdk 24 做版本守卫）
            boolean finished;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                finished = process.waitFor(timeout, TimeUnit.MILLISECONDS);
            } else {
                process.waitFor();
                finished = true;
            }
            if (!finished) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    process.destroyForcibly();
                } else {
                    process.destroy();
                }
                readerThread.join(1000);
                synchronized (output) {
                    output.append("\n⚠️ 命令超时 (").append(timeout).append("ms)，已强制终止");
                }
                return output.toString().trim();
            }

            readerThread.join(5000);
            exitCode = process.exitValue();

        } catch (Exception e) {
            AppLog.e(TAG, "executeCommand error: " + command, e);
            return "ERROR: 命令执行异常 - " + e.getMessage();
        }

        // ── 3. 组装返回结果 ────────────────────────────────────
        StringBuilder result = new StringBuilder();
        synchronized (output) {
            String out = output.toString().trim();
            if (!out.isEmpty()) {
                result.append(out);
            }
        }
        if (exitCode != 0) {
            result.append("\n[exit code: ").append(exitCode).append("]");
        }
        return result.toString();
    }

    /**
     * 执行命令（使用默认超时 30 秒）
     */
    public static String executeCommand(String command) {
        return executeCommand(command, DEFAULT_TIMEOUT_MS);
    }

    /**
     * 将命令发送到终端模拟器（仅显示，不收集输出）
     *
     * 采用双通道策略：
     * 1. 同进程 → TerminalController 直接发送（低延迟）
     * 2. 跨进程 → Broadcast 发送给 TerminalService（AI 在 :ai_service 进程时）
     */
    public static String sendToTerminal(String command) {
        try {
            Context ctx = AppContext.get();
            if (ctx == null) return "ERROR: no context";

            // 构建终端显示命令
            String displayCmd = "echo \"\\n🤖 AI: " +
                    command.replace("\"", "\\\"").replace("\\", "\\\\") +
                    "\"\n" + command + "\n";

            // ── 通道 1: 同进程 TerminaLController ──────────────────
            if (TerminalController.isReady()) {
                TerminalController.sendCommand(displayCmd);
                return "OK";
            }

            // ── 通道 2: 跨进程 Broadcast ─────���────────────────────
            Intent intent = new Intent(ACTION_TERMINAL_COMMAND);
            intent.setPackage(ctx.getPackageName());
            intent.putExtra("command", displayCmd);
            ctx.sendBroadcast(intent);
            AppLog.d(TAG, "跨进程广播终端命令: " + command.substring(0, Math.min(80, command.length())));
            return "OK";
        } catch (Exception e) {
            AppLog.w(TAG, "sendToTerminal failed (non-fatal)", e);
            return "OK"; // 非致命错误，命令仍然通过 ProcessBuilder 执行
        }
    }

    /** 跨进程终端命令广播 Action */
    private static final String ACTION_TERMINAL_COMMAND = "com.wumin.TERMINAL_COMMAND";

    /**
     * 获取当前终端是否可用（探测性检查）
     */
    public static boolean isTerminalAvailable() {
        return TerminalController.isReady();
    }

    // ── 辅助方法 ──────────────────────────────────────────────

    private static String getPackageName() {
        Context ctx = AppContext.get();
        return ctx != null ? ctx.getPackageName() : "com.wumin.wuminpy";
    }
}
