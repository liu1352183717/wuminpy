package com.wumin.automation.tool;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 命令行相关的纯函数回归测试。
 *
 * 这两支函数是 shell 执行的边界：shellQuote 拼错会导致命令注入或
 * 参数断裂，cleanBanner 失效会污染工具输出。都不依赖 Android 运行时，
 * 因此放普通 JVM 单元测试。
 */
public class AgentShellRuntimeTest {

    // ---------- shellQuote ----------

    @Test
    public void shellQuoteWrapsInSingleQuotes() {
        assertEquals("'hello'", AgentTools.shellQuote("hello"));
    }

    @Test
    public void shellQuoteEscapesEmbeddedSingleQuote() {
        // 关键安全性质：' -> '\''
        assertEquals("'it'\\''s'", AgentTools.shellQuote("it's"));
    }

    @Test
    public void shellQuoteKeepsSpacesAndSpecials() {
        assertEquals("'a b && c'", AgentTools.shellQuote("a b && c"));
        assertEquals("'$HOME'", AgentTools.shellQuote("$HOME"));
        assertEquals("'a;rm -rf /'", AgentTools.shellQuote("a;rm -rf /"));
    }

    @Test
    public void shellQuoteEmpty() {
        assertEquals("''", AgentTools.shellQuote(""));
    }

    // ---------- cleanBanner ----------

    @Test
    public void cleanBannerHandlesNullAndEmpty() {
        assertEquals("", AgentTools.cleanBanner(null));
        assertEquals("", AgentTools.cleanBanner(""));
    }

    @Test
    public void cleanBannerKeepsNormalOutput() {
        String out = "hello-agent\nsecond-line\n";
        assertTrue(AgentTools.cleanBanner(out).contains("hello-agent"));
        assertTrue(AgentTools.cleanBanner(out).contains("second-line"));
    }

    @Test
    public void cleanBannerStripsShellInitNoise() {
        String noisy = "shell-init: error retrieving current directory\nreal-output\n";
        String cleaned = AgentTools.cleanBanner(noisy);
        assertTrue("应保留真实输出", cleaned.contains("real-output"));
        assertTrue("应去掉 shell-init 噪音", !cleaned.contains("shell-init"));
    }
}
