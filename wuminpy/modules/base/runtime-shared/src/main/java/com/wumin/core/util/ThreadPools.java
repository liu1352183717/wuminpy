package com.wumin.core.util;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shared thread pools for the app. Avoids the overhead and unbounded growth
 * of {@code new Thread().start()} for one-off background tasks.
 *
 * Usage:
 * <pre>{@code
 *   ThreadPools.IO.execute(() -> { doBackgroundWork(); });
 *   ThreadPools.COMPUTE.execute(() -> { doCpuWork(); });
 * }</pre>
 */
public final class ThreadPools {

    private ThreadPools() {}

    /** Cached pool for I/O-bound tasks: file ops, RPC calls, network requests. */
    public static final ExecutorService IO =
            Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "Wumin-IO");
                t.setDaemon(true);
                return t;
            });

    /** Fixed pool for CPU-bound tasks: parsing, encoding, image processing. */
    public static final ExecutorService COMPUTE =
            Executors.newFixedThreadPool(
                    Math.max(2, Runtime.getRuntime().availableProcessors() - 1),
                    r -> {
                        Thread t = new Thread(r, "Wumin-CPU");
                        t.setDaemon(true);
                        return t;
                    });
}
