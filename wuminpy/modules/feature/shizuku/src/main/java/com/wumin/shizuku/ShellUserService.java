package com.wumin.shizuku;

import android.content.Context;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Shizuku UserService：在 shell（或 root，取决于 Shizuku 启动方式）身份的用户服务进程里
 * 执行命令。类名由客户端通过 ComponentName 指定，无需在 manifest 中声明。
 */
public class ShellUserService extends IShellService.Stub {
    private static final String TAG = "WuminShizukuShell";
    private static final int MAX_OUTPUT_BYTES = 256 * 1024;
    private static final long POLL_MS = 40;
    public ShellUserService() {
    }

    /** Shizuku v13+ 支持带 Context 的构造器。 */
    public ShellUserService(Context context) {
    }

    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public void startTerminalCommand(String[] argv, ParcelFileDescriptor channel) {
        TerminalCommand.start(argv, channel, 2000);
    }

    @Override
    public String runShell(String command, int timeoutSeconds) {
        JSONObject result = new JSONObject();
        Process process = null;
        Collector stdout = null;
        Collector stderr = null;
        try {
            ProcessBuilder builder = new ProcessBuilder("/system/bin/sh", "-c", command);
            builder.redirectErrorStream(false);
            String path = builder.environment().get("PATH");
            if (path == null || path.isEmpty()) {
                builder.environment().put("PATH",
                        "/product/bin:/apex/com.android.runtime/bin:/apex/com.android.art/bin:"
                                + "/system_ext/bin:/system/bin:/system/xbin:/odm/bin:"
                                + "/vendor/bin:/vendor/xbin");
            }
            process = builder.start();
            stdout = new Collector(process.getInputStream());
            stderr = new Collector(process.getErrorStream());
            stdout.start();
            stderr.start();

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
            boolean finished = false;
            while (true) {
                try {
                    process.exitValue();
                    finished = true;
                    break;
                } catch (IllegalThreadStateException running) {
                    if (System.nanoTime() >= deadline) break;
                    Thread.sleep(POLL_MS);
                }
            }
            boolean timedOut = !finished;
            if (timedOut) {
                stopProcess(process);
            }
            stdout.join(400);
            stderr.join(400);

            int exit = timedOut ? -1 : process.exitValue();
            result.put("exit", exit);
            result.put("stdout", stdout.text());
            result.put("stderr", stderr.text());
            result.put("timedOut", timedOut);
            result.put("truncated", stdout.truncated || stderr.truncated);
            return result.toString();
        } catch (Throwable t) {
            try {
                result.put("exit", -1);
                result.put("stdout", "");
                result.put("stderr", t.getMessage() == null ? t.toString() : t.getMessage());
                result.put("timedOut", false);
                result.put("truncated", false);
                return result.toString();
            } catch (Throwable ignored) {
                return "{\"exit\":-1,\"stdout\":\"\",\"stderr\":\"shell service failure\","
                        + "\"timedOut\":false,\"truncated\":false}";
            }
        } finally {
            stopProcess(process);
        }
    }

    /** 先 destroy，等待 500ms 仍未退出则强制结束。 */
    static void stopProcess(Process process) {
        if (process == null || !isProcessAlive(process)) return;
        try {
            process.destroy();
            process.waitFor(500, TimeUnit.MILLISECONDS);
            if (process.isAlive()) process.destroyForcibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable ignored) {
            Log.w(TAG, "stopProcess failed", ignored);
        }
    }

    private static boolean isProcessAlive(Process process) {
        try {
            process.exitValue();
            return false;
        } catch (IllegalThreadStateException e) {
            return true;
        }
    }

    private static final class Collector extends Thread {
        private final InputStream input;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        volatile boolean truncated;

        Collector(InputStream input) {
            this.input = input;
            setDaemon(true);
        }

        @Override
        public void run() {
            byte[] chunk = new byte[4096];
            try {
                int n;
                while ((n = input.read(chunk)) != -1) {
                    int remain = MAX_OUTPUT_BYTES - buffer.size();
                    if (remain <= 0) {
                        truncated = true;
                        continue;
                    }
                    buffer.write(chunk, 0, Math.min(n, remain));
                    if (n > remain) truncated = true;
                }
            } catch (Throwable ignored) {
                Log.w(TAG, "collector stream closed", ignored);
            }
        }

        String text() {
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
