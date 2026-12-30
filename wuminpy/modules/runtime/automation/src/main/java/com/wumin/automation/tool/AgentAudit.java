package com.wumin.automation.tool;

import java.util.ArrayDeque;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.logger.AppLog;
import com.wumin.logger.LogManager;
import com.wumin.logger.LogSource;

/**
 * MCP 特权操作审计环：记录 shizuku_exec / logcat_tail / app_action 等敏感调用。
 * 同时写入 AppLog（tag=McpAudit），可通过 logs_read tag=McpAudit 或 app_state.mcp.audit 查看。
 */
public final class AgentAudit {
    private static final int MAX_ENTRIES = 200;
    private static final int MAX_DETAIL_CHARS = 300;
    private static final ArrayDeque<Entry> ENTRIES = new ArrayDeque<>();

    private AgentAudit() {
    }

    private static final class Entry {
        final long ts;
        final String tool;
        final String detail;

        Entry(long ts, String tool, String detail) {
            this.ts = ts;
            this.tool = tool;
            this.detail = detail;
        }
    }

    public static synchronized void record(String tool, String detail) {
        String safeDetail = detail == null ? "" : detail;
        if (safeDetail.length() > MAX_DETAIL_CHARS) {
            safeDetail = safeDetail.substring(0, MAX_DETAIL_CHARS) + "…";
        }
        ENTRIES.addLast(new Entry(System.currentTimeMillis(),
                tool == null ? "" : tool, safeDetail));
        while (ENTRIES.size() > MAX_ENTRIES) ENTRIES.removeFirst();
        try {
            AppLog.i("McpAudit", tool + ": " + safeDetail);
        } catch (Throwable ignored) {
        }
        try {
            LogManager.setThreadTag("McpAudit");
            LogManager.getInstance().addLog(
                    "[McpAudit] " + tool + ": " + safeDetail, false, LogSource.SYSTEM);
        } catch (Throwable ignored) {
        } finally {
            try {
                LogManager.clearThreadTag();
            } catch (Throwable ignored) {
            }
        }
    }

    public static synchronized JSONArray recent(int limit) {
        JSONArray out = new JSONArray();
        int max = Math.max(1, Math.min(MAX_ENTRIES, limit));
        int skip = Math.max(0, ENTRIES.size() - max);
        int i = 0;
        for (Entry entry : ENTRIES) {
            if (i++ < skip) continue;
            try {
                JSONObject o = new JSONObject();
                o.put("ts", entry.ts);
                o.put("tool", entry.tool);
                o.put("detail", entry.detail);
                out.put(o);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }
}
