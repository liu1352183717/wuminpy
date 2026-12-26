package com.wumin.shizuku;

import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.Semaphore;

/** Android commands only. No shell -c, app environment, private working directory or root. */
final class TerminalCommand {
    private static final String TAG = "WuminTerminalCommand";
    private static final Semaphore SLOTS = new Semaphore(8);
    private static final int BUFFER_SIZE = 16384;

    static String executable(String name) {
        switch (name) {
            case "pm":
            case "am":
            case "input":
            case "dumpsys":
                return "/system/bin/" + name;
            default:
                throw new SecurityException("Unsupported terminal command");
        }
    }

    static void start(String[] argv, ParcelFileDescriptor channel, int expectedUid) {
        boolean started = false;
        boolean acquired = false;
        try {
            if (expectedUid == 0 || android.os.Process.myUid() != expectedUid) {
                throw new SecurityException("Unexpected command UID");
            }
            if (argv == null || argv.length == 0 || argv[0] == null) {
                throw new IllegalArgumentException("Missing executable");
            }
            argv[0] = executable(argv[0]);
            if (!SLOTS.tryAcquire()) throw new IllegalStateException("Too many active commands");
            acquired = true;
            new Thread(() -> {
                try {
                    run(argv, channel);
                } finally {
                    SLOTS.release();
                }
            }, "terminal-android").start();
            acquired = false; // the worker thread now owns the slot
            started = true;
        } finally {
            if (acquired) SLOTS.release();
            if (!started) {
                try { channel.close(); } catch (IOException ignored) {}
            }
        }
    }

    private static void run(String[] argv, ParcelFileDescriptor channel) {
        Process child = null;
        try {
            DataOutputStream output = new DataOutputStream(new FileOutputStream(channel.getFileDescriptor()));
            DataInputStream input = new DataInputStream(new FileInputStream(channel.getFileDescriptor()));
            ProcessBuilder builder = new ProcessBuilder(argv);
            builder.environment().put("PATH", "/system/bin:/system/xbin:/product/bin:/vendor/bin");
            builder.environment().remove("LD_PRELOAD");
            builder.environment().remove("LD_LIBRARY_PATH");
            Process process = builder.start();
            child = process;
            output.writeByte('R');
            Thread reader = new Thread(() -> forwardInput(input, process), "terminal-stdin");
            Thread errors = new Thread(() -> pump(process.getErrorStream(), output, 2, process), "terminal-stderr");
            reader.start();
            errors.start();
            pump(process.getInputStream(), output, 1, process);
            int exit = process.waitFor();
            errors.join();
            output.writeByte(0);
            output.writeInt(exit);
        } catch (IOException e) {
            Log.w(TAG, "Command channel disconnected", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            ShellUserService.stopProcess(child);
            try {
                Os.shutdown(channel.getFileDescriptor(), OsConstants.SHUT_RDWR);
            } catch (ErrnoException ignored) {}
            try { channel.close(); } catch (IOException ignored) {}
        }
    }

    // Zero length ends stdin only. A disconnected client (Ctrl+C or closed pipe) cancels the child.
    private static void forwardInput(DataInputStream source, Process process) {
        try {
            OutputStream stdin = process.getOutputStream();
            byte[] data = new byte[BUFFER_SIZE];
            int size;
            while ((size = source.readInt()) != 0) {
                if (size < 0 || size > data.length) throw new IOException("Invalid stdin frame");
                source.readFully(data, 0, size);
                if (stdin != null) {
                    try {
                        stdin.write(data, 0, size);
                        stdin.flush();
                    } catch (IOException closed) {
                        // Some commands close stdin before the producer finishes writing.
                        stdin = null;
                    }
                }
            }
            if (stdin != null) stdin.close();
            source.read();
        } catch (IOException ignored) {
        } finally {
            ShellUserService.stopProcess(process);
        }
    }

    private static void pump(InputStream stream, DataOutputStream out, int kind, Process process) {
        try (InputStream input = stream) {
            byte[] data = new byte[BUFFER_SIZE];
            int size;
            while ((size = input.read(data)) != -1) {
                synchronized (out) {
                    out.writeByte(kind);
                    out.writeInt(size);
                    out.write(data, 0, size);
                }
            }
        } catch (IOException disconnected) {
            ShellUserService.stopProcess(process);
        }
    }
}
