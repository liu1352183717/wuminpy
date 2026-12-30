package com.wumin.automation.tool;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class PythonTaskReporterTest {

    @Test
    public void mapsRuntimeTerminalStatesAndPreservesFailureReason() {
        McpTaskManager.Outcome finished = PythonTaskReporter.outcomeOf("FINISHED", null);
        assertEquals("completed", finished.state);

        McpTaskManager.Outcome failed = PythonTaskReporter.outcomeOf("FAILED", "ValueError: boom");
        assertEquals("failed", failed.state);
        assertEquals("ValueError: boom", failed.error);

        McpTaskManager.Outcome crashed = PythonTaskReporter.outcomeOf("CRASHED", "进程异常退出 (signal 9)");
        assertEquals("failed", crashed.state);
        assertEquals("进程异常退出 (signal 9)", crashed.error);

        McpTaskManager.Outcome cancelled = PythonTaskReporter.outcomeOf("CANCELLED", null);
        assertEquals("cancelled", cancelled.state);
        assertEquals("Python 任务已取消", cancelled.error);
    }

    @Test
    public void activeOrQueuedRuntimeStatesAreNotTerminal() {
        assertNull(PythonTaskReporter.outcomeOf("QUEUED", null));
        assertNull(PythonTaskReporter.outcomeOf("STARTING", null));
        assertNull(PythonTaskReporter.outcomeOf("RUNNING", null));
        assertNull(PythonTaskReporter.outcomeOf("STOPPING", null));
        assertNull(PythonTaskReporter.outcomeOf("", null));
    }
}
