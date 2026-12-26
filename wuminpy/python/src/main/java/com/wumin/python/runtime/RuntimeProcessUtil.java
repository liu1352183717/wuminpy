package com.wumin.python.runtime;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.util.Log;

import com.wumin.python.PythonRunner;

import java.util.List;

/** 运行时进程/广播工具：本地结束广播、安全解绑、按进程名强杀。 */
final class RuntimeProcessUtil {
    private static final String TAG = "PythonRuntimeManager";

    private RuntimeProcessUtil() {
    }

    static void sendLocalFinished(Context ctx, String id, long gen, String error) {
        if (ctx == null || id == null) return;
        try {
            Intent intent = new Intent(PythonRunner.ACTION_SCRIPT_FINISHED);
            intent.setPackage(ctx.getPackageName());
            intent.putExtra(PythonRunner.EXTRA_SCRIPT_ID, id);
            if (gen >= 0) intent.putExtra(PythonRunner.EXTRA_RUN_GENERATION, gen);
            if (error != null) intent.putExtra(PythonRunner.EXTRA_ERROR, error);
            ctx.sendBroadcast(intent);
        } catch (Exception ignored) {
        }
    }

    static void unbindQuietly(Context ctx, ServiceConnection conn) {
        if (conn == null) return;
        Context target = ctx != null ? ctx : PythonRunner.getAppContext();
        if (target == null) return;
        try {
            target.unbindService(conn);
        } catch (Exception ignored) {
        }
    }

    static boolean killProcessByName(Context ctx, String slotName) {
        try {
            if (ctx == null || slotName == null) return false;
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return false;
            String target = ctx.getPackageName() + slotName;
            List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
            if (procs == null) return false;
            for (ActivityManager.RunningAppProcessInfo p : procs) {
                if (target.equals(p.processName)) {
                    Log.w(TAG, "强杀脚本进程 " + p.processName + " pid=" + p.pid);
                    android.os.Process.killProcess(p.pid);
                    return true;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "killProcessByName failed: " + slotName, t);
        }
        return false;
    }
}
