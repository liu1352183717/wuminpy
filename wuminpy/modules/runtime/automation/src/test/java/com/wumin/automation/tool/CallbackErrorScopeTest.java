package com.wumin.automation.tool;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class CallbackErrorScopeTest {

    @Test
    public void startupFailureUsesFallbackAndAttachesResult() throws Exception {
        AtomicInteger executionCount = new AtomicInteger();
        AtomicInteger fallbackCount = new AtomicInteger();
        AtomicReference<Exception> reportedStartupFailure = new AtomicReference<>();

        JSONObject result = CallbackErrorScope.executeWithStartupFallback(
                () -> { throw new IOException("startup failed"); },
                () -> {
                    executionCount.incrementAndGet();
                    return new JSONObject();
                },
                () -> {
                    fallbackCount.incrementAndGet();
                    return new JSONObject();
                },
                value -> value.put("attached", true),
                reportedStartupFailure::set);

        assertEquals(0, executionCount.get());
        assertEquals(1, fallbackCount.get());
        assertEquals("startup failed", reportedStartupFailure.get().getMessage());
        assertTrue(result.getBoolean("attached"));
    }

    @Test
    public void executionFailureDoesNotRetryThroughFallback() throws Exception {
        AtomicInteger fallbackCount = new AtomicInteger();
        IOException expected = new IOException("execution timed out");

        try {
            CallbackErrorScope.executeWithStartupFallback(
                    () -> null,
                    () -> { throw expected; },
                    () -> {
                        fallbackCount.incrementAndGet();
                        return new JSONObject();
                    },
                    result -> { },
                    error -> fail("startup failure handler must not run"));
            fail("execution failure must propagate");
        } catch (IOException actual) {
            assertSame(expected, actual);
        }

        assertEquals(0, fallbackCount.get());
    }

    @Test
    public void concurrentExecutionsKeepCallbackErrorsWithTheirResult() throws Exception {
        ArrayDeque<String> pendingErrors = new ArrayDeque<>();
        CountDownLatch firstExecutionStarted = new CountDownLatch(1);
        CountDownLatch finishFirstExecution = new CountDownLatch(1);
        CountDownLatch secondCallReady = new CountDownLatch(1);
        CountDownLatch startSecondCall = new CountDownLatch(1);
        CountDownLatch secondExecutionStarted = new CountDownLatch(1);
        AtomicReference<JSONObject> firstResult = new AtomicReference<>();
        AtomicReference<JSONObject> secondResult = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();

        Thread first = new Thread(() -> {
            try {
                firstResult.set(CallbackErrorScope.execute(() -> {
                    synchronized (pendingErrors) {
                        pendingErrors.addLast("first callback error");
                    }
                    firstExecutionStarted.countDown();
                    if (!finishFirstExecution.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("first execution was not released");
                    }
                    return new JSONObject();
                }, result -> attachErrors(result, pendingErrors)));
            } catch (Throwable error) {
                failure.compareAndSet(null, error);
            }
        });

        Thread second = new Thread(() -> {
            try {
                secondCallReady.countDown();
                if (!startSecondCall.await(5, TimeUnit.SECONDS)) {
                    throw new AssertionError("second execution was not released");
                }
                secondResult.set(CallbackErrorScope.execute(() -> {
                    secondExecutionStarted.countDown();
                    synchronized (pendingErrors) {
                        pendingErrors.addLast("second callback error");
                    }
                    return new JSONObject();
                }, result -> attachErrors(result, pendingErrors)));
            } catch (Throwable error) {
                failure.compareAndSet(null, error);
            }
        });

        first.start();
        assertTrue(firstExecutionStarted.await(5, TimeUnit.SECONDS));
        second.start();
        assertTrue(secondCallReady.await(5, TimeUnit.SECONDS));
        startSecondCall.countDown();
        assertFalse(secondExecutionStarted.await(100, TimeUnit.MILLISECONDS));
        finishFirstExecution.countDown();
        first.join(5000);
        second.join(5000);

        assertFalse(first.isAlive());
        assertFalse(second.isAlive());
        if (failure.get() != null) throw new AssertionError(failure.get());
        assertEquals("first callback error", onlyError(firstResult.get()));
        assertEquals("second callback error", onlyError(secondResult.get()));
    }

    private static void attachErrors(JSONObject result, ArrayDeque<String> pendingErrors)
            throws Exception {
        JSONArray errors = new JSONArray();
        synchronized (pendingErrors) {
            while (!pendingErrors.isEmpty()) errors.put(pendingErrors.removeFirst());
        }
        result.put("callback_errors", errors);
    }

    private static String onlyError(JSONObject result) {
        JSONArray errors = result.optJSONArray("callback_errors");
        return errors == null || errors.length() != 1 ? null : errors.optString(0);
    }
}
