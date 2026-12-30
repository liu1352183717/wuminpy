package com.wumin.automation.tool;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class McpTaskManagerTest {

    @Test
    public void cancelHandlerConfirmsAndInvokesOnce() throws Exception {
        AtomicBoolean hookCalled = new AtomicBoolean(false);
        McpTaskManager.Task task = McpTaskManager.start("test_cancel", "cancel me", 0L,
                (cause, reason) -> {
                    hookCalled.set(true);
                    return true;
                });
        assertTrue(task.isActive());
        JSONObject result = McpTaskManager.cancel(task.id, "user cancel");
        assertTrue(result.getBoolean("ok"));
        assertTrue(result.getBoolean("cancelled"));
        assertFalse(result.getBoolean("cancelling"));
        assertTrue(hookCalled.get());
        assertEquals("cancelled", task.state);

        JSONObject again = McpTaskManager.cancel(task.id, "again");
        assertFalse(again.getBoolean("ok"));
        assertTrue(again.getString("error").contains("任务已结束"));
    }

    @Test
    public void cancelWaitsForExecutorConfirmation() throws Exception {
        AtomicBoolean hookCalled = new AtomicBoolean(false);
        McpTaskManager.Task task = McpTaskManager.start("test_cancelling", "slow cancel", 0L,
                (cause, reason) -> {
                    hookCalled.set(true);
                    return false;
                });
        JSONObject result = McpTaskManager.cancel(task.id, "stop please");
        assertTrue(result.getBoolean("ok"));
        assertTrue(result.getBoolean("cancelling"));
        assertFalse(result.getBoolean("cancelled"));
        assertTrue(hookCalled.get());
        assertEquals("cancelling", task.state);
        assertTrue(task.isActive());
        assertTrue(task.isCancelRequested());

        // 底层执行器确认退出后才进入最终取消状态
        task.cancelled("已停止");
        assertEquals("cancelled", task.state);
        assertEquals("已停止", task.error);
        assertFalse(task.isActive());
    }

    @Test
    public void cancelHandlerExceptionMarksFailed() throws Exception {
        McpTaskManager.Task task = McpTaskManager.start("test_hook_fail", "bad hook", 0L,
                (cause, reason) -> {
                    throw new IllegalStateException("hook exploded");
                });
        JSONObject result = McpTaskManager.cancel(task.id, "cancel");
        assertFalse(result.getBoolean("ok"));
        assertTrue(result.getString("error").contains("hook exploded"));
        assertEquals("failed", task.state);
        assertTrue(result.getJSONObject("task").getString("error").contains("取消失败"));
    }

    @Test
    public void cancelAfterCompleteDoesNotRewriteState() throws Exception {
        McpTaskManager.Task task = McpTaskManager.start("test_done", "already done", 0L,
                (cause, reason) -> true);
        task.complete("ok");
        JSONObject result = McpTaskManager.cancel(task.id, "too late");
        assertFalse(result.getBoolean("ok"));
        assertFalse(result.getBoolean("cancelled"));
        assertEquals("completed", task.state);
    }

    @Test
    public void timeoutMarksTimedOutAndRunsHandler() throws Exception {
        final CountDownLatch hook = new CountDownLatch(1);
        final AtomicReference<String> hookThread = new AtomicReference<>("");
        McpTaskManager.Task task = McpTaskManager.start("test_timeout", "slow", 30L,
                (cause, reason) -> {
                    hookThread.set(Thread.currentThread().getName());
                    hook.countDown();
                    return false;
                });
        assertTrue(hook.await(2, TimeUnit.SECONDS));
        // 两阶段：执行器尚未确认回收时只进入 timing_out，不能提前宣布结束
        assertEquals("timing_out", task.state);
        assertTrue(task.isActive());
        assertTrue(task.isTimingOut());
        assertTrue(hookThread.get().startsWith("mcp-task-cleanup-"));
        // 执行器确认资源回收后才提交终态
        task.timeout("stopped");
        assertEquals("timed_out", task.state);
        assertFalse(task.isActive());
        assertTrue(task.isCancelRequested());
    }

    @Test
    public void timeoutHandlerConfirmationCommitsTimedOut() throws Exception {
        McpTaskManager.Task task = McpTaskManager.start("test_timeout_confirm", "slow", 30L,
                (cause, reason) -> true);
        assertTrue(waitTerminal(task, 2000));
        assertEquals("timed_out", task.state);
        assertFalse(task.isActive());
    }

    @Test
    public void timeoutCleanupDoesNotBlockOtherTasks() throws Exception {
        final CountDownLatch enteredA = new CountDownLatch(1);
        final CountDownLatch releaseA = new CountDownLatch(1);
        McpTaskManager.Task a = McpTaskManager.start("test_sched_a", "blocked cleanup", 20L,
                (cause, reason) -> {
                    enteredA.countDown();
                    releaseA.await(5, TimeUnit.SECONDS);
                    return true;
                });
        McpTaskManager.Task b = McpTaskManager.start("test_sched_b", "quick timeout", 60L,
                (cause, reason) -> true);
        assertTrue(enteredA.await(2, TimeUnit.SECONDS));
        // A 的清理仍阻塞在 cleanup 线程时，B 的超时必须被调度线程正常处理
        assertTrue(waitTerminal(b, 1500));
        assertEquals("timed_out", b.state);
        assertEquals("timing_out", a.state);
        releaseA.countDown();
        assertTrue(waitTerminal(a, 2000));
        assertEquals("timed_out", a.state);
    }

    @Test
    public void timeoutFirstThenLateCancelSharesTimingOut() throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        McpTaskManager.Task task = McpTaskManager.start("test_timeout_race", "race", 30L,
                (cause, reason) -> {
                    entered.countDown();
                    release.await(5, TimeUnit.SECONDS);
                    return true;
                });
        assertTrue(entered.await(2, TimeUnit.SECONDS));
        assertEquals("timing_out", task.state);
        JSONObject late = McpTaskManager.cancel(task.id, "late cancel");
        assertFalse(late.getBoolean("ok"));
        assertTrue(late.getBoolean("timing_out"));
        assertFalse(late.getBoolean("cancelled"));
        assertEquals("timing_out", task.state);
        release.countDown();
        assertTrue(waitTerminal(task, 2000));
        assertEquals("timed_out", task.state);
    }

    @Test
    public void cancelFirstThenTimeoutKeepsCancelled() throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        McpTaskManager.Task task = McpTaskManager.start("test_cancel_race", "race", 80L,
                (cause, reason) -> {
                    entered.countDown();
                    release.await(5, TimeUnit.SECONDS);
                    return true;
                });
        Thread canceller = new Thread(() -> {
            try {
                McpTaskManager.cancel(task.id, "manual");
            } catch (Exception ignored) {
            }
        });
        canceller.start();
        assertTrue(entered.await(2, TimeUnit.SECONDS));
        assertEquals("cancelling", task.state);
        // 已越过原超时时间，超时定时器不得覆盖首个停止原因
        Thread.sleep(220);
        assertEquals("cancelling", task.state);
        McpTaskManager.requestTimeout(task.id, "late timeout");
        assertEquals("cancelling", task.state);
        release.countDown();
        canceller.join(2000);
        assertEquals("cancelled", task.state);
        assertFalse(task.isActive());
    }

    @Test
    public void naturalCompletionDuringCancellingSettlesCompletedImmediately() throws Exception {
        long oldConfirm = McpTaskManager.confirmTimeoutMs;
        McpTaskManager.confirmTimeoutMs = 120L;
        try {
            // 复现：取消进入 cancelling 后，Python 运行时权威上报 FINISHED
            McpTaskManager.Task task = McpTaskManager.start("test_py_race", "python natural",
                    0L, (cause, reason) -> false);
            JSONObject result = McpTaskManager.cancel(task.id, "user cancel");
            assertTrue(result.getBoolean("ok"));
            assertTrue(result.getBoolean("cancelling"));
            assertFalse(result.getBoolean("cancelled"));
            assertEquals("cancelling", task.state);
            task.applyOutcome(McpTaskManager.Outcome.completed("FINISHED"));
            assertEquals("completed", task.state);
            assertEquals("", task.error);
            assertFalse(task.isActive());
            // 超过确认超时时间后仍保持 completed，不会被翻成 failed
            Thread.sleep(260);
            assertEquals("completed", task.state);
            JSONObject status = McpTaskManager.status(task.id).getJSONObject("task");
            assertEquals("completed", status.getString("state"));
            assertEquals("", status.optString("error", ""));
            assertEquals("cancel", status.getString("stop_cause"));
        } finally {
            McpTaskManager.confirmTimeoutMs = oldConfirm;
        }
    }

    @Test
    public void naturalCompletionDuringTimingOutSettlesCompletedImmediately() throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        McpTaskManager.Task task = McpTaskManager.start("test_natural_timeout", "python natural",
                25L, (cause, reason) -> {
                    entered.countDown();
                    release.await(5, TimeUnit.SECONDS);
                    return true;
                });
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            assertEquals("timing_out", task.state);
            // 清理尚未确认时执行器权威确认自然结束
            task.complete("FINISHED");
            assertEquals("completed", task.state);
            assertEquals("", task.error);
        } finally {
            release.countDown();
        }
        Thread.sleep(120);
        assertEquals("completed", task.state);
        assertEquals("timeout", McpTaskManager.status(task.id)
                .getJSONObject("task").getString("stop_cause"));
    }

    @Test
    public void stopCauseEnumPassedToHandlerAndReported() throws Exception {
        final AtomicReference<McpTaskManager.StopCause> cancelSeen = new AtomicReference<>();
        McpTaskManager.Task cancelTask = McpTaskManager.start("test_cause_cancel", "c", 0L,
                (cause, reason) -> {
                    cancelSeen.set(cause);
                    return true;
                });
        JSONObject cancelResult = McpTaskManager.cancel(cancelTask.id, "manual");
        assertEquals(McpTaskManager.StopCause.CANCEL, cancelSeen.get());
        assertEquals("cancel", cancelResult.getJSONObject("task").getString("stop_cause"));

        final AtomicReference<McpTaskManager.StopCause> timeoutSeen = new AtomicReference<>();
        McpTaskManager.Task timeoutTask = McpTaskManager.start("test_cause_timeout", "t", 20L,
                (cause, reason) -> {
                    timeoutSeen.set(cause);
                    return true;
                });
        assertTrue(waitTerminal(timeoutTask, 2000));
        assertEquals(McpTaskManager.StopCause.TIMEOUT, timeoutSeen.get());
        assertEquals("timeout", McpTaskManager.status(timeoutTask.id)
                .getJSONObject("task").getString("stop_cause"));

        final AtomicReference<McpTaskManager.StopCause> shutdownSeen = new AtomicReference<>();
        McpTaskManager.Task shutdownTask = McpTaskManager.start("test_cause_shutdown", "s", 0L,
                (cause, reason) -> {
                    shutdownSeen.set(cause);
                    return true;
                });
        JSONObject shutdownResult = McpTaskManager.cancelByType("test_cause_shutdown",
                McpTaskManager.StopCause.SHUTDOWN, "debug off");
        assertEquals(1, shutdownResult.getInt("requested"));
        assertEquals(McpTaskManager.StopCause.SHUTDOWN, shutdownSeen.get());
        assertEquals("shutdown", McpTaskManager.status(shutdownTask.id)
                .getJSONObject("task").getString("stop_cause"));
        assertEquals("cancelled", shutdownTask.state);
    }

    @Test
    public void unconfirmedCancelFailsAfterConfirmTimeout() throws Exception {
        long oldConfirm = McpTaskManager.confirmTimeoutMs;
        McpTaskManager.confirmTimeoutMs = 80L;
        try {
            McpTaskManager.Task task = McpTaskManager.start("test_confirm_expire", "stuck", 0L,
                    (cause, reason) -> false);
            JSONObject result = McpTaskManager.cancel(task.id, "stop");
            assertTrue(result.getBoolean("cancelling"));
            assertTrue(waitTerminal(task, 2000));
            assertEquals("failed", task.state);
            assertTrue(task.error.contains("取消失败：底层执行器未在"));
        } finally {
            McpTaskManager.confirmTimeoutMs = oldConfirm;
        }
    }

    @Test
    public void cleanupPoolConcurrencyIsBounded() throws Exception {
        final AtomicInteger active = new AtomicInteger();
        final AtomicInteger maxActive = new AtomicInteger();
        final CountDownLatch release = new CountDownLatch(1);
        List<McpTaskManager.Task> tasks = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            tasks.add(McpTaskManager.start("test_pool", "pool " + i, 20L,
                    (cause, reason) -> {
                        int now = active.incrementAndGet();
                        maxActive.accumulateAndGet(now, Math::max);
                        try {
                            release.await(5, TimeUnit.SECONDS);
                        } finally {
                            active.decrementAndGet();
                        }
                        return true;
                    }));
        }
        try {
            long deadline = System.currentTimeMillis() + 3000;
            while (active.get() < 4 && System.currentTimeMillis() < deadline) Thread.sleep(10);
            assertEquals(4, active.get());
            // 让其余任务进入队列/重试路径
            Thread.sleep(220);
            assertTrue(maxActive.get() <= 4);
        } finally {
            release.countDown();
        }
        for (McpTaskManager.Task task : tasks) {
            assertTrue("task did not finish: " + task.state, waitTerminal(task, 8000));
            assertEquals("timed_out", task.state);
        }
        assertTrue(maxActive.get() <= 4);
    }

    @Test
    public void queueWaitDoesNotConsumeConfirmTimeoutAndWarns() throws Exception {
        long oldConfirm = McpTaskManager.confirmTimeoutMs;
        long oldWarn = McpTaskManager.queueWarnMs;
        McpTaskManager.confirmTimeoutMs = 150L;
        McpTaskManager.queueWarnMs = 80L;
        final CountDownLatch blockersActive = new CountDownLatch(4);
        final CountDownLatch releaseBlockers = new CountDownLatch(1);
        List<McpTaskManager.Task> blockers = new ArrayList<>();
        try {
            for (int i = 0; i < 4; i++) {
                blockers.add(McpTaskManager.start("test_queue_blocker", "blocker " + i, 20L,
                        (cause, reason) -> {
                            blockersActive.countDown();
                            releaseBlockers.await(5, TimeUnit.SECONDS);
                            return true;
                        }));
            }
            assertTrue(blockersActive.await(2, TimeUnit.SECONDS));
            final AtomicBoolean queuedHandlerCalled = new AtomicBoolean(false);
            McpTaskManager.Task queued = McpTaskManager.start("test_queue_wait", "queued", 20L,
                    (cause, reason) -> {
                        queuedHandlerCalled.set(true);
                        return true;
                    });
            // 排队时间远超 confirmTimeoutMs，但清理尚未开始：不得 failed，只能告警并保持 timing_out
            Thread.sleep(420);
            assertEquals("timing_out", queued.state);
            assertTrue(queued.isActive());
            assertFalse(queuedHandlerCalled.get());
            assertTrue(queued.queueWarned);
            JSONObject json = McpTaskManager.status(queued.id).getJSONObject("task");
            assertTrue(json.getBoolean("queue_warned"));
            assertTrue(json.getString("queue_warning").contains("排队"));
            assertFalse(json.has("cleanup_started_at"));
            assertTrue(json.getLong("queue_wait_ms") >= 250L);
            // 释放清理线程后真正开始执行：确认计时从执行开始算，任务正常 timed_out
            releaseBlockers.countDown();
            assertTrue(waitTerminal(queued, 3000));
            assertEquals("timed_out", queued.state);
            assertTrue(queuedHandlerCalled.get());
            JSONObject done = McpTaskManager.status(queued.id).getJSONObject("task");
            assertTrue(done.has("cleanup_started_at"));
            assertTrue(done.getLong("queue_wait_ms") >= 250L);
        } finally {
            releaseBlockers.countDown();
            McpTaskManager.confirmTimeoutMs = oldConfirm;
            McpTaskManager.queueWarnMs = oldWarn;
        }
    }

    @Test
    public void queuedCleanupRunsEvenIfTaskAlreadyTerminal() throws Exception {
        final CountDownLatch blockersActive = new CountDownLatch(4);
        final CountDownLatch releaseBlockers = new CountDownLatch(1);
        List<McpTaskManager.Task> blockers = new ArrayList<>();
        try {
            for (int i = 0; i < 4; i++) {
                blockers.add(McpTaskManager.start("test_drop_blocker", "blocker " + i, 20L,
                        (cause, reason) -> {
                            blockersActive.countDown();
                            releaseBlockers.await(5, TimeUnit.SECONDS);
                            return true;
                        }));
            }
            assertTrue(blockersActive.await(2, TimeUnit.SECONDS));
            final CountDownLatch cleanupRan = new CountDownLatch(1);
            McpTaskManager.Task queued = McpTaskManager.start("test_drop_queued", "queued", 20L,
                    (cause, reason) -> {
                        cleanupRan.countDown();
                        return true;
                    });
            Thread.sleep(120);
            assertEquals("timing_out", queued.state);
            // 任务因执行器上报先进入终态，但已排队的资源回收不得被丢弃
            queued.fail("executor reported failure");
            assertEquals("failed", queued.state);
            releaseBlockers.countDown();
            assertTrue("queued cleanup was dropped", cleanupRan.await(3, TimeUnit.SECONDS));
            Thread.sleep(80);
            // 清理执行完成，但不得改写任务已提交的终态
            assertEquals("failed", queued.state);
            assertEquals("executor reported failure", queued.error);
        } finally {
            releaseBlockers.countDown();
        }
        for (McpTaskManager.Task blocker : blockers) {
            assertTrue(waitTerminal(blocker, 3000));
            assertEquals("timed_out", blocker.state);
        }
    }

    private static boolean waitTerminal(McpTaskManager.Task task, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (task.isActive() && System.currentTimeMillis() < deadline) Thread.sleep(10);
        return !task.isActive();
    }

    @Test
    public void eventOutcomeUpdatesWithoutQueryAndProbeIsFallback() throws Exception {
        AtomicInteger probeCalls = new AtomicInteger();
        final AtomicBoolean active = new AtomicBoolean(true);
        McpTaskManager.Task task = McpTaskManager.start("test_event", "external", 0L,
                (cause, reason) -> false, "ext-1",
                () -> {
                    probeCalls.incrementAndGet();
                    return active.get() ? null : McpTaskManager.Outcome.completed("done");
                });
        // 事件驱动：外部执行器主动推送终态，不需要任何查询
        task.applyOutcome(McpTaskManager.Outcome.failed("ValueError: boom"));
        assertEquals("failed", task.state);
        assertEquals("ValueError: boom", task.error);
        assertFalse(task.isActive());

        AtomicBoolean probeActive = new AtomicBoolean(true);
        McpTaskManager.Task probeTask = McpTaskManager.start("test_probe", "external2", 0L,
                (cause, reason) -> false, "ext-2",
                () -> probeActive.get() ? null
                        : McpTaskManager.Outcome.cancelled("runtime cancelled"));
        assertEquals("running", McpTaskManager.status(probeTask.id)
                .getJSONObject("task").getString("state"));
        probeActive.set(false);
        JSONObject done = McpTaskManager.status(probeTask.id);
        assertEquals("cancelled", done.getJSONObject("task").getString("state"));
        assertEquals("runtime cancelled", done.getJSONObject("task").getString("error"));
        assertEquals("ext-2", done.getJSONObject("task").getString("ref_id"));
    }

    @Test
    public void listFiltersByTypeAndStateAndCancelByType() throws Exception {
        McpTaskManager.Task a = McpTaskManager.start("test_list_a", "a", 0L, (cause, reason) -> true);
        McpTaskManager.Task b = McpTaskManager.start("test_list_b", "b", 0L, (cause, reason) -> true);
        JSONObject listed = McpTaskManager.list("test_list_a", "running", 10);
        assertEquals(1, listed.getInt("count"));
        assertEquals(a.id, listed.getJSONArray("tasks").getJSONObject(0).getString("id"));

        McpTaskManager.Task cancelA = McpTaskManager.start("test_cancel_type", "ca", 0L,
                (cause, reason) -> true);
        McpTaskManager.Task cancelB = McpTaskManager.start("test_cancel_type", "cb", 0L,
                (cause, reason) -> false);
        JSONObject cancelled = McpTaskManager.cancelByType("test_cancel_type", "shutdown");
        assertEquals(2, cancelled.getInt("requested"));
        assertEquals(1, cancelled.getInt("cancelled"));
        assertEquals(1, cancelled.getInt("cancelling"));
        assertEquals("cancelled", cancelA.state);
        assertEquals("cancelling", cancelB.state);
        cancelB.cancelled("stopped");
        assertEquals("cancelled", cancelB.state);
        assertTrue(a.isActive());
        assertTrue(b.isActive());
        a.complete("ok");
        b.fail("bad");
        assertEquals("completed", McpTaskManager.status(a.id).getJSONObject("task").getString("state"));
        assertEquals("failed", McpTaskManager.status(b.id).getJSONObject("task").getString("state"));
    }
}
