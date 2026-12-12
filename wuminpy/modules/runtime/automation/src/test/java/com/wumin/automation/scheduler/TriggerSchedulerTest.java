package com.wumin.automation.scheduler;

import java.util.TimeZone;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * 触发器下次执行时间计算。
 *
 * computeNext 是纯函数（只依赖传入的 now 与触发器 JSON），是整个
 * 定时体系最容易算错的地方：interval 的首次/累加语义、每日时间点
 * 是否滚到明天、非法配置如何降级。全部用固定 now 断言，不依赖当前时钟。
 *
 * daily 分支依赖 JVM 默认时区（Calendar.getInstance()），所以本测试把
 * 默认时区固定为 Asia/Shanghai，避免出题机器的时区让断言时松时紧。
 * 固定事实：NOW = 1_700_000_000_000L = 2023-11-14T22:13:20Z，在
 * Asia/Shanghai 下就是 2023-11-15 06:13:20。
 */
public class TriggerSchedulerTest {

    private static final long NOW = 1_700_000_000_000L;   // 固定基准时刻
    private static final long MIN_INTERVAL_MS = 5_000;     // 代码里的下限 5 秒

    // 默认钉在 Asia/Shanghai。可用 -Dtest.timezone=UTC 覆盖：覆盖后三个 daily
    // 用例应当失败，这是「断言确实钉死了时区与精确毫秒值」的反证入口。
    private static final String TEST_TIMEZONE =
            System.getProperty("test.timezone", "Asia/Shanghai");

    private TimeZone originalZone;

    @Before
    public void pinTimeZone() {
        originalZone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone(TEST_TIMEZONE));
    }

    @After
    public void restoreTimeZone() {
        TimeZone.setDefault(originalZone);
    }

    private JSONObject trigger(String type, String value) throws Exception {
        JSONObject t = new JSONObject();
        t.put("id", "t1");
        t.put("type", type);
        t.put("value", value);
        return t;
    }

    // ---------- interval ----------

    @Test
    public void intervalFirstRunCountsFromNow() throws Exception {
        JSONObject t = trigger("interval", "60");
        assertEquals(NOW + 60_000, TriggerScheduler.computeNext(t, NOW));
    }

    @Test
    public void intervalClampsToFiveSeconds() throws Exception {
        // value=1 应被抬到 5 秒下限，避免配置成高频轮询
        JSONObject t = trigger("interval", "1");
        assertEquals(NOW + MIN_INTERVAL_MS, TriggerScheduler.computeNext(t, NOW));
    }

    @Test
    public void intervalAccumulatesFromLastRun() throws Exception {
        JSONObject t = trigger("interval", "60");
        t.put("last_run", NOW - 10_000);          // 10 秒前跑过，间隔 60 秒
        assertEquals(NOW + 50_000, TriggerScheduler.computeNext(t, NOW));
    }

    @Test
    public void intervalNeverSchedulesInThePast() throws Exception {
        JSONObject t = trigger("interval", "60");
        t.put("last_run", NOW - 600_000);         // 10 分钟前跑过，早已超期
        assertEquals("超期时应立即到期（=now）", NOW, TriggerScheduler.computeNext(t, NOW));
    }

    // ---------- daily ----------

    @Test
    public void dailyReturnsFutureTime() throws Exception {
        JSONObject t = trigger("daily", "09:30");
        long next = TriggerScheduler.computeNext(t, NOW);
        // 本地 06:13:20，今天 09:30 还没到 -> 今天 09:30，距 now 3h16m40s
        assertEquals(NOW + 11_800_000, next);
    }

    @Test
    public void dailyPicksEarliestOfMultipleTimes() throws Exception {
        JSONObject t = trigger("daily", "23:59,00:01");
        long next = TriggerScheduler.computeNext(t, NOW);
        // 00:01 今天已过 -> 滚到明天（+64_060_000）；23:59 今天未过（+63_940_000）。
        // 取最近的一个，所以是今天的 23:59，而不是明天的 00:01。
        assertEquals(NOW + 63_940_000, next);
    }

    @Test
    public void dailyRollsToTomorrowWhenTimePassed() throws Exception {
        JSONObject t = trigger("daily", "06:00");
        long next = TriggerScheduler.computeNext(t, NOW);
        // 本地 06:13:20 已经过了 06:00 -> 滚到明天 06:00（+23h46m40s）
        assertEquals(NOW + 85_600_000, next);
    }

    @Test
    public void dailyInvalidFormatFallsBackToZero() throws Exception {
        // 非法配置不应抛异常，降级为 0（调用方据此判定「无需调度」）
        assertEquals(0, TriggerScheduler.computeNext(trigger("daily", "not-a-time"), NOW));
        assertEquals(0, TriggerScheduler.computeNext(trigger("daily", ""), NOW));
    }

    // ---------- event / 未知类型 ----------

    @Test
    public void eventTypeNeedsNoSchedule() throws Exception {
        // event 由事件触发，不排定时任务 -> 0
        assertEquals(0, TriggerScheduler.computeNext(trigger("event", ""), NOW));
    }

    @Test
    public void unknownTypeFallsBackToZero() throws Exception {
        assertEquals(0, TriggerScheduler.computeNext(trigger("whatever", "1"), NOW));
    }
}
