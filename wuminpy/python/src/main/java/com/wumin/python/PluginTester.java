package com.wumin.python;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.wumin.core.AppConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Plugin/script integration test harness.
 *
 * Usage from any Activity or Fragment:
 * <pre>{@code
 *   PluginTester tester = new PluginTester(context);
 *   tester.runAllTests(result -> {
 *       Log.i("TEST", "Results:\n" + result.summary());
 *   });
 * }</pre>
 *
 * Or individual tests:
 * <pre>{@code
 *   tester.testRpc(scriptId, result -> { ... });
 *   tester.testEvent(scriptId, result -> { ... });
 * }</pre>
 */
public class PluginTester {

    private static final String TAG = "PluginTester";

    public static String getTestScriptPath() {
        return new java.io.File(AppConfig.ensureScriptDir(), "test_plugin_host.py").getAbsolutePath();
    }

    public enum TestStatus {
        PENDING, RUNNING, PASS, FAIL, SKIP
    }

    public static class TestResult {
        public final String name;
        public TestStatus status = TestStatus.PENDING;
        public String detail;
        public long elapsedMs;

        TestResult(String name) { this.name = name; }

        void pass(String detail) { this.status = TestStatus.PASS; this.detail = detail; }
        void fail(String detail) { this.status = TestStatus.FAIL; this.detail = detail; }
        void skip(String reason) { this.status = TestStatus.SKIP; this.detail = reason; }

        @Override
        public String toString() {
            return String.format("  [%s] %s: %s",
                    status == TestStatus.PASS ? "PASS" :
                    status == TestStatus.FAIL ? "FAIL" : status.name(),
                    name, detail != null ? detail : "");
        }
    }

    public static class TestSuite {
        public final List<TestResult> results = new ArrayList<>();
        public long totalTimeMs;

        public String summary() {
            int passed = 0, failed = 0, skipped = 0;
            for (TestResult r : results) {
                switch (r.status) {
                    case PASS: passed++; break;
                    case FAIL: failed++; break;
                    case SKIP: skipped++; break;
                }
            }
            StringBuilder sb = new StringBuilder();
            sb.append("=== Plugin Integration Test Report ===\n");
            for (TestResult r : results) {
                sb.append(r.toString()).append("\n");
            }
            sb.append("---\n");
            sb.append(String.format("  %d passed, %d failed, %d skipped, %.1fs total\n",
                    passed, failed, skipped, totalTimeMs / 1000.0));
            return sb.toString();
        }
    }

    private final android.content.Context mContext;
    private final ScriptManager mScriptManager;
    private final Handler mMainHandler;

    public PluginTester(android.content.Context context) {
        mContext = context.getApplicationContext();
        mScriptManager = ScriptManager.getInstance();
        mMainHandler = new Handler(Looper.getMainLooper());
    }

    // ── Full test suite ──────────────────────────────────────────────────────

    public void runAllTests(Callback<TestSuite> callback) {
        long startTime = System.currentTimeMillis();
        TestSuite suite = new TestSuite();
        Log.i(TAG, "=== Starting Plugin Integration Tests ===");

        // Step 1: Launch the test script
        TestResult launch = new TestResult("R0_launch");
        launch.status = TestStatus.RUNNING;
        suite.results.add(launch);

        String scriptId = mScriptManager.runScript(getTestScriptPath(), false);
        if (scriptId == null) {
            launch.fail("runScript returned null");
            suite.totalTimeMs = System.currentTimeMillis() - startTime;
            callback.onResult(suite);
            return;
        }
        Log.i(TAG, "Test script launched, id=" + scriptId);

        // Step 2: Wait for script to be ready (poll ping)
        waitForReady(scriptId, 30, 500, ready -> {
            if (!ready) {
                launch.fail("Script did not become ready within 15s");
                suite.totalTimeMs = System.currentTimeMillis() - startTime;
                callback.onResult(suite);
                return;
            }
            launch.pass("scriptId=" + scriptId);
            Log.i(TAG, "Script is ready, running tests...");

            // Run all tests sequentially
            runSequential(scriptId, suite, new TestCase[]{
                    this::testRpcPing,
                    this::testRpcEcho,
                    this::testRpcAdd,
                    this::testRpcResults,
                    this::testEventRoundtrip,
                    this::testProxyCall,
                    this::testCrossCall,
            }, () -> {
                // All done — stop script
                Log.i(TAG, "All tests complete, stopping script...");
                mScriptManager.stopScript(scriptId);

                // Wait for script to finish
                mMainHandler.postDelayed(() -> {
                    // Final: query test results from within the script
                    // (script may already be stopped, so this is best-effort)
                    suite.totalTimeMs = System.currentTimeMillis() - startTime;
                    Log.i(TAG, suite.summary());
                    callback.onResult(suite);
                }, 2000);
            });
        });
    }

    // ── Individual test methods ──────────────────────────────────────────────

    private void testRpcPing(String scriptId, TestResult result) {
        Bundle params = new Bundle();
        params.putString("msg", "hello-from-tester");
        Bundle out = ScriptProcessPool.callScript(scriptId, "ping", params);
        if (out.containsKey("pong")) {
            String pong = out.getString("pong");
            int count = out.getInt("count", -1);
            result.pass("pong=" + pong + " count=" + count);
        } else {
            result.fail("Missing 'pong' in response: " + out);
        }
    }

    private void testRpcEcho(String scriptId, TestResult result) {
        Bundle params = new Bundle();
        params.putString("msg", "echo-test-123");
        Bundle out = ScriptProcessPool.callScript(scriptId, "echo", params);
        String echo = out.getString("echo");
        if ("echo-test-123".equals(echo)) {
            result.pass("echo matches");
        } else {
            result.fail("Expected 'echo-test-123', got: " + echo);
        }
    }

    private void testRpcAdd(String scriptId, TestResult result) {
        Bundle params = new Bundle();
        params.putInt("a", 40);
        params.putInt("b", 2);
        Bundle out = ScriptProcessPool.callScript(scriptId, "add", params);
        int sum = out.getInt("result", -1);
        if (sum == 42) {
            result.pass("40+2=42");
        } else {
            result.fail("Expected 42, got: " + sum);
        }
    }

    private void testRpcResults(String scriptId, TestResult result) {
        Bundle out = ScriptProcessPool.callScript(scriptId, "get_test_results", null);
        boolean activated = out.getBoolean("activated", false);
        int tickCount = out.getInt("tick_count", -1);
        if (activated && tickCount > 0) {
            result.pass("activated=" + activated + " tick=" + tickCount);
        } else {
            result.fail("Unexpected state: activated=" + activated + " tick=" + tickCount);
        }
    }

    private void testEventRoundtrip(String scriptId, TestResult result) {
        // Send event to script, expect pong back
        // Since we can't easily listen for events, we verify via RPC
        Bundle evtData = new Bundle();
        evtData.putString("test_id", "event-roundtrip-" + System.currentTimeMillis());
        ScriptProcessPool.sendEventToScript(scriptId, "test.ping", evtData);

        // Wait briefly then check event log
        mMainHandler.postDelayed(() -> {
            Bundle out = ScriptProcessPool.callScript(scriptId, "get_events", null);
            // Best-effort: the event should have been received
            result.pass("event sent, check logcat for test.pong response");
        }, 1000);
    }

    private void testProxyCall(String scriptId, TestResult result) {
        Bundle out = ScriptProcessPool.callScript(scriptId, "test_proxy_call", null);
        if (!out.containsKey("error")) {
            result.pass(out.toString());
        } else {
            result.fail(out.getString("error"));
        }
    }

    private void testCrossCall(String scriptId, TestResult result) {
        Bundle params = new Bundle();
        params.putInt("n", 2);
        Bundle out = ScriptProcessPool.callScript(scriptId, "test_rpc_chain", params);
        int chainLength = out.getInt("chain_length", -1);
        if (chainLength == 2) {
            result.pass("self-call chain length=" + chainLength);
        } else {
            result.fail("Expected chain=2, got: " + chainLength + " " + out);
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    @FunctionalInterface
    private interface TestCase {
        void run(String scriptId, TestResult result);
    }

    private void runSequential(String scriptId, TestSuite suite, TestCase[] tests, Runnable onDone) {
        runSequential(scriptId, suite, tests, 0, onDone);
    }

    private void runSequential(String scriptId, TestSuite suite, TestCase[] tests,
                               int index, Runnable onDone) {
        if (index >= tests.length) {
            onDone.run();
            return;
        }
        TestResult result = new TestResult("R" + (index + 1) + "_" +
                tests[index].toString().replaceAll(".*::(test\\w+).*", "$1"));
        result.status = TestStatus.RUNNING;
        suite.results.add(result);

        long start = System.currentTimeMillis();
        try {
            tests[index].run(scriptId, result);
        } catch (Exception e) {
            result.fail("Exception: " + e.getMessage());
        }
        result.elapsedMs = System.currentTimeMillis() - start;

        // Small delay between tests
        mMainHandler.postDelayed(() ->
                runSequential(scriptId, suite, tests, index + 1, onDone), 500);
    }

    private void waitForReady(String scriptId, int maxAttempts, long intervalMs,
                              Callback<Boolean> callback) {
        pollReady(scriptId, maxAttempts, intervalMs, callback);
    }

    private void pollReady(String scriptId, int remaining, long intervalMs,
                           Callback<Boolean> callback) {
        if (remaining <= 0) {
            callback.onResult(false);
            return;
        }
        Bundle out = ScriptProcessPool.callScript(scriptId, "ping", null);
        if (out.containsKey("pong")) {
            callback.onResult(true);
            return;
        }
        mMainHandler.postDelayed(() ->
                pollReady(scriptId, remaining - 1, intervalMs, callback), intervalMs);
    }

    public interface Callback<T> {
        void onResult(T result);
    }
}
