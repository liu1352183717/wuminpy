package com.wumin.shizuku;

import android.os.ParcelFileDescriptor;

interface IShellService {
    // Reserved destroy transaction defined by the Shizuku server.
    void destroy() = 16777114;

    // Returns a JSON object: {exit, stdout, stderr, timedOut, truncated}.
    String runShell(String command, int timeoutSeconds) = 1;

    void startTerminalCommand(in String[] argv, in ParcelFileDescriptor channel) = 8;
}
