package com.wumin.core;

/**
 * 进程身份判断。
 *
 * 这个 App 是多进程的：主进程跑 UI/MCP，每个脚本跑在一次性进程里
 * （{@code :script_1..5}、{@code :ui_script}）。
 * 有些行为必须按进程分流 —— 最典型的是「Python 回调抛异常」：
 * 脚本进程里让进程崩掉是**正确**的（隔离、失败可见、不留假结果），
 * 主进程里则绝不能让 App 跟着死。
 */
public final class ProcessInfo {

    private static String sName;
    private static Boolean sScript;

    private ProcessInfo() {
    }

    /** 当前进程名；读不到时返回空串（调用方按“非脚本进程”处理）。 */
    public static synchronized String processName() {
        if (sName == null) {
            sName = readCmdline();
        }
        return sName;
    }

    /** 是否处在一次性脚本进程里。读不到进程名时返回 false（保守：绝不误杀主进程）。 */
    public static synchronized boolean isScriptProcess() {
        if (sScript == null) {
            String n = processName();
            sScript = n.contains(":script_")
                    || n.endsWith(":script_service")
                    || n.endsWith(":ui_script");
        }
        return sScript;
    }

    /** 是否跑在独立的 MCP 守护进程（manifest 中 android:process=":mcp_guard"）。 */
    public static boolean isMcpGuardProcess() {
        return processName().endsWith(":mcp_guard");
    }

    private static String readCmdline() {
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream("/proc/self/cmdline");
            byte[] buf = new byte[512];
            int n = in.read(buf);
            if (n <= 0) return "";
            int end = 0;
            while (end < n && buf[end] != 0) end++;
            return new String(buf, 0, end, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
        }
    }
}
