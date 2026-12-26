package com.wumin.core;

import android.content.Context;
import android.content.Intent;

/** A task publishes its own loopback DAP endpoint, only to this application. */
public final class DebugEndpoint {
    public static final String ACTION = "com.wumin.DEBUG_ENDPOINT";
    public static final String TASK = "script_id";
    public static final String PORT = "port";

    private DebugEndpoint() {}

    // Called from wumin._debugger after listen succeeds, before waiting for attach.
    public static void publish(String taskId, int port) {
        if (taskId == null || port <= 0 || port > 65535) {
            throw new IllegalArgumentException("invalid debug endpoint");
        }
        Context app = AppContext.get();
        app.sendBroadcast(new Intent(ACTION).setPackage(app.getPackageName())
                .putExtra(TASK, taskId).putExtra(PORT, port));
    }
}
