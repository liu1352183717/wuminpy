package com.wumin.automation.runtime;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Debug;
import android.os.Process;

/** 运行时页面和 MCP 共用的进程快照。内存采样需要在后台线程执行。 */
public final class RuntimeProcesses {
    private RuntimeProcesses() {}

    public static JSONObject snapshot(Context context, boolean withMemory) throws JSONException {
        String warmup = com.wumin.python.runtime.PythonRuntimeManager.getInstance().uiWarmupState();
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        String pkg = context.getPackageName();
        JSONArray procs = new JSONArray();
        long totalPssKb = 0;
        JSONObject roleCounts = new JSONObject();
        int managedCount = 0;
        int unmanagedCount = 0;

        List<ActivityManager.RunningAppProcessInfo> running =
                am != null ? am.getRunningAppProcesses() : null;
        if (running != null) {
            List<ActivityManager.RunningAppProcessInfo> mine = new ArrayList<>();
            for (ActivityManager.RunningAppProcessInfo p : running) {
                if (p == null || p.processName == null) continue;
                if (pkg.equals(p.processName) || p.processName.startsWith(pkg + ":")) mine.add(p);
            }
            int[] pids = new int[mine.size()];
            for (int i = 0; i < pids.length; i++) pids[i] = mine.get(i).pid;
            Debug.MemoryInfo[] infos = null;
            if (withMemory && pids.length > 0) {
                try {
                    infos = am.getProcessMemoryInfo(pids);
                } catch (RuntimeException ignored) {
                    // 部分系统限制跨进程采样，仍返回进程及可读的计数。
                }
            }
            int selfPid = Process.myPid();
            for (int i = 0; i < mine.size(); i++) {
                ActivityManager.RunningAppProcessInfo p = mine.get(i);
                JSONObject o = new JSONObject();
                o.put("pid", p.pid);
                o.put("process", p.processName);
                o.put("importance", p.importance);
                o.put("self", p.pid == selfPid);
                String role = RuntimeProcessRole.of(context, p.processName);
                if (RuntimeProcessRole.UI_SCRIPT.equals(role)
                        && ("preparing".equals(warmup) || "ready".equals(warmup))) {
                    role = RuntimeProcessRole.UI_WARMUP;
                }
                boolean managed = RuntimeProcessRole.managed(role);
                o.put("role", role);
                o.put("managed", managed);
                roleCounts.put(role, roleCounts.optInt(role, 0) + 1);
                if (managed) managedCount++; else unmanagedCount++;
                if (withMemory) {
                    Debug.MemoryInfo info = infos != null && infos.length == pids.length ? infos[i] : null;
                    int pss = info == null ? -1 : info.getTotalPss();
                    o.put("pssKb", pss);
                    if (pss > 0) totalPssKb += pss;
                    o.put("javaHeapKb", summary(info, "summary.java-heap"));
                    o.put("nativeHeapKb", summary(info, "summary.native-heap"));
                    o.put("graphicsKb", summary(info, "summary.graphics"));
                    o.put("threads", count(p.pid, "task"));
                    o.put("fds", count(p.pid, "fd"));
                }
                procs.put(o);
            }
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("package", pkg);
        o.put("processes", procs);
        o.put("roles", roleCounts);
        o.put("uiWarmup", warmup);
        o.put("managedCount", managedCount);
        o.put("unmanagedCount", unmanagedCount);
        if (withMemory) {
            o.put("totalPssKb", totalPssKb);
            if (am != null) {
                ActivityManager.MemoryInfo sys = new ActivityManager.MemoryInfo();
                try {
                    am.getMemoryInfo(sys);
                    o.put("systemMemory", new JSONObject().put("availableKb", sys.availMem / 1024)
                            .put("thresholdKb", sys.threshold / 1024).put("lowMemory", sys.lowMemory));
                } catch (RuntimeException ignored) {
                }
            }
        }
        return o;
    }

    // 系统内存摘要与分配器的已分配字节数口径不同，不能相加代替 PSS。
    private static int summary(Debug.MemoryInfo info, String key) {
        if (info == null || info.getTotalPss() <= 0) return -1;
        try {
            return Integer.parseInt(info.getMemoryStat(key));
        } catch (RuntimeException ignored) {
            return -1;
        }
    }

    private static int count(int pid, String dir) {
        try {
            String[] entries = new File("/proc/" + pid + "/" + dir).list();
            return entries == null ? -1 : entries.length;
        } catch (SecurityException ignored) {
            return -1;
        }
    }
}
