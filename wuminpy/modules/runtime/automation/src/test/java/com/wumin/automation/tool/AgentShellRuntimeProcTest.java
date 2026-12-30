package com.wumin.automation.tool;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class AgentShellRuntimeProcTest {

    @Test
    public void parsesProcStatFieldsForProcessGroupTracking() {
        AgentShellRuntime.ProcInfo info = AgentShellRuntime.parseProcStat(
                "1234 (bash) S 1000 1234 1234 0 -1 4194560 0 0 0 0", 1234);
        assertNotNull(info);
        assertEquals(1234, info.pid);
        assertEquals('S', info.state);
        assertEquals(1000, info.ppid);
        assertEquals(1234, info.pgrp);
    }

    @Test
    public void parsesCommContainingSpacesAndParentheses() {
        AgentShellRuntime.ProcInfo info = AgentShellRuntime.parseProcStat(
                "99 (my (odd) proc) R 50 99 77 0", 99);
        assertNotNull(info);
        assertEquals('R', info.state);
        assertEquals(50, info.ppid);
        assertEquals(99, info.pgrp);
    }

    @Test
    public void rejectsMalformedStatLines() {
        assertNull(AgentShellRuntime.parseProcStat(null, 1));
        assertNull(AgentShellRuntime.parseProcStat("garbage", 1));
        assertNull(AgentShellRuntime.parseProcStat("1 (x) S", 1));
    }
}
