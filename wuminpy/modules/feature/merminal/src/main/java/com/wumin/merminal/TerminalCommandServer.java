package com.wumin.merminal;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import com.wumin.core.ShizukuApi;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.Semaphore;

/** One private endpoint per UI Bash. The terminal text and shell syntax never cross Binder. */
final class TerminalCommandServer implements Closeable {
    private static final String TAG = "TerminalCommands";
    private final LocalServerSocket listener;
    private final Semaphore slots = new Semaphore(8);
    private volatile boolean closed;
    final String name = "wumin.term." + UUID.randomUUID();

    static TerminalCommandServer open() {
        try {
            return new TerminalCommandServer();
        } catch (IOException e) {
            Log.w(TAG, "Using local Bash without command delegation", e);
            return null;
        }
    }

    private TerminalCommandServer() throws IOException {
        listener = new LocalServerSocket(name);
        new Thread(this::accept, "terminal-commands").start();
    }

    private void accept() {
        while (!closed) {
            try {
                LocalSocket connection = listener.accept();
                if (!slots.tryAcquire()) {
                    connection.close();
                    continue;
                }
                boolean handedOff = false;
                try {
                    new Thread(() -> dispatch(connection), "terminal-command").start();
                    handedOff = true;
                } finally {
                    if (!handedOff) {
                        slots.release();
                        try { connection.close(); } catch (IOException ignored) {}
                    }
                }
            } catch (IOException e) {
                if (!closed) Log.w(TAG, "Command listener stopped", e);
                return;
            }
        }
    }

    private void dispatch(LocalSocket socket) {
        try (LocalSocket client = socket) {
            if (client.getPeerCredentials().getUid() != Process.myUid()) return;
            client.setSoTimeout(3000);
            DataInputStream input = new DataInputStream(client.getInputStream());
            int length = input.readInt();
            if (length < 1 || length > 65536) return;
            byte[] data = new byte[length];
            input.readFully(data);
            client.setSoTimeout(0);
            String[] argv = new String(data, StandardCharsets.UTF_8).split("\0", -1);
            if (closed || argv.length > 1024) return;
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.dup(client.getFileDescriptor())) {
                if (!ShizukuApi.startTerminalCommand(argv, fd)) client.getOutputStream().write('L');
            }
        } catch (IOException | IllegalStateException | SecurityException e) {
            Log.w(TAG, "Command handoff failed", e);
        } finally {
            slots.release();
        }
    }

    @Override public void close() {
        closed = true;
        // Wake a blocking accept, then release the listener.
        try {
            Os.shutdown(listener.getFileDescriptor(), OsConstants.SHUT_RDWR);
        } catch (ErrnoException ignored) {}
        try {
            listener.close();
        } catch (IOException ignored) {}
    }
}
