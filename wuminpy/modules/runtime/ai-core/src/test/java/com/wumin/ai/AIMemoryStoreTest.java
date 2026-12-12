package com.wumin.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 记忆存储里的两个纯格式化函数。
 *
 * truncate 决定记忆摘要的长度与换行处理（摘要会被拼进 prompt，
 * 长度失控会撑爆上下文）；formatTimestamp 决定时间戳的展示格式，
 * 解析失败时必须原样返回而不是抛异常。
 */
public class AIMemoryStoreTest {

    // ---------- truncate ----------

    @Test
    public void truncateHandlesNull() {
        assertEquals("", AIMemoryStore.truncate(null, 10));
    }

    @Test
    public void truncateKeepsShortText() {
        assertEquals("hello", AIMemoryStore.truncate("hello", 10));
    }

    @Test
    public void truncateAddsEllipsisWhenTooLong() {
        String r = AIMemoryStore.truncate("abcdefghijklmno", 10);
        assertEquals("abcdefghij...", r);
        assertTrue("结果应带省略号", r.endsWith("..."));
    }

    @Test
    public void truncateCollapsesNewlines() {
        // 摘要要单行，否则拼进 prompt 时会破坏结构
        String r = AIMemoryStore.truncate("line1\nline2\r\nline3", 100);
        assertTrue("不应残留换行", !r.contains("\n") && !r.contains("\r"));
        assertTrue("应保留全部内容", r.contains("line1") && r.contains("line3"));
    }

    @Test
    public void truncateTrimsSurroundingSpace() {
        assertEquals("abc", AIMemoryStore.truncate("   abc   ", 10));
    }

    @Test
    public void truncateExactLengthNotTruncated() {
        // 恰好等于上限时不应加省略号
        assertEquals("abcdefghij", AIMemoryStore.truncate("abcdefghij", 10));
    }

    // ---------- formatTimestamp ----------

    @Test
    public void formatTimestampProducesMonthDayHourMinute() {
        // 固定时间戳："MM-dd HH:mm"，只断言形状与时区无关的部分
        String r = AIMemoryStore.formatTimestamp("1700000000000");
        assertTrue("格式应为 MM-dd HH:mm，实际: " + r,
                r.matches("\\d{2}-\\d{2} \\d{2}:\\d{2}"));
    }

    @Test
    public void formatTimestampReturnsInputOnGarbage() {
        // 解析失败必须原样返回，不能抛异常打断记忆读取
        assertEquals("not-a-number", AIMemoryStore.formatTimestamp("not-a-number"));
        assertEquals("", AIMemoryStore.formatTimestamp(""));
    }
}
