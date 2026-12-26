package com.wumin.automation.runtime;

import android.content.Context;

/**
 * 运行时观测的进程角色：把 ActivityManager 看到的进程名映射成固定角色。
 * 运行时管理页与 MCP 的 runtime_* 工具共用这一份映射，避免两处各写一遍。
 *
 * 脚本池、常驻会话、UI 页面与 AI 服务都受运行时管理。
 */
public final class RuntimeProcessRole {
    public static final String MAIN = "main";
    public static final String SCRIPT_SLOT = "script_slot";
    public static final String SESSION = "session";
    public static final String UI_SCRIPT = "ui_script";
    public static final String UI_WARMUP = "ui_warmup";
    public static final String AI_SERVICE = "ai_service";
    public static final String OTHER = "other";

    private RuntimeProcessRole() {
    }

    /** 按进程名判定角色。 */
    public static String of(Context context, String processName) {
        if (context == null || processName == null) return OTHER;
        String pkg = context.getPackageName();
        if (pkg.equals(processName)) return MAIN;
        String prefix = pkg + ":";
        if (!processName.startsWith(prefix)) return OTHER;
        String suffix = processName.substring(prefix.length());
        if ("script_6".equals(suffix)) return SESSION;
        if (suffix.length() == 8 && suffix.startsWith("script_")
                && suffix.charAt(7) >= '1' && suffix.charAt(7) <= '5') {
            return SCRIPT_SLOT;
        }
        if ("ui_script".equals(suffix)) return UI_SCRIPT;
        if ("ai_service".equals(suffix)) return AI_SERVICE;
        return OTHER;
    }

    /** 是否在运行时账上（占槽 / 受调度约束）。 */
    public static boolean managed(String role) {
        return SCRIPT_SLOT.equals(role) || SESSION.equals(role)
                || UI_SCRIPT.equals(role) || UI_WARMUP.equals(role) || AI_SERVICE.equals(role);
    }

    /** 给页面 / 日志看的短中文名。 */
    public static String label(String role) {
        if (MAIN.equals(role)) return "主进程";
        if (SCRIPT_SLOT.equals(role)) return "脚本槽";
        if (SESSION.equals(role)) return "会话槽";
        if (UI_SCRIPT.equals(role)) return "UI 脚本";
        if (UI_WARMUP.equals(role)) return "UI 预热";
        if (AI_SERVICE.equals(role)) return "AI 服务";
        return "其他";
    }
}
