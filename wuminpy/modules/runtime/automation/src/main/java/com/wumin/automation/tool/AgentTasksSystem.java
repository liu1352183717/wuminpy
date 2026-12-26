package com.wumin.automation.tool;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Map;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.automation.AutoRuntime;
import com.wumin.automation.AccessibilityBridge;
import com.wumin.automation.AccessibilityBridges;
import com.wumin.automation.ScreenCapture;
import com.wumin.core.plugin.IPluginManager;
import com.wumin.core.plugin.PluginDescriptor;
import com.wumin.core.ServiceRegistry;
import com.wumin.logger.LogEntry;
import com.wumin.logger.LogManager;
import com.wumin.wuminpy.components.ComponentManager;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import com.wumin.logger.AppLog;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * App 工具集（MCP）。
 *
 * 设计要点：
 * - 所有工具返回 JSON；长任务走 job_* 异步接口，避免请求线程被卡住；
 * - 同步工具有硬超时上限；参数校验失败返回 -32602，内部错误 -32603；
 * - 统一通过 {@link #call} 分发，旧 REST 端点也复用同一实现，避免两套逻辑。
 */

import static com.wumin.automation.tool.AgentTools.*;

/**
 * 系统信息工具：已装应用列表、事件状态。
 *
 * 从 AgentTools 拆出。本族不触碰 JOBS / TERMS / EXEC 等运行状态，
 * 依赖的都是无状态辅助方法（经 import static 引入，调用处无需改写）。
 */
final class AgentTasksSystem {

    private AgentTasksSystem() {
    }

    static JSONObject appsList(Context context, JSONObject a) throws Exception {
        String query = a.optString("query", "").toLowerCase(Locale.ROOT);
        int limit = Math.min(300, Math.max(1, a.optInt("limit", 100)));
        PackageManager pm = context.getPackageManager();
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(intent, 0);
        List<String[]> rows = new ArrayList<>();
        for (ResolveInfo ri : resolved) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            CharSequence labelCs = ri.loadLabel(pm);
            String label = labelCs == null ? pkg : labelCs.toString();
            if (!query.isEmpty()
                    && !label.toLowerCase(Locale.ROOT).contains(query)
                    && !pkg.toLowerCase(Locale.ROOT).contains(query)) {
                continue;
            }
            rows.add(new String[]{label, pkg});
        }
        rows.sort((x, y) -> x[0].compareToIgnoreCase(y[0]));
        JSONArray arr = new JSONArray();
        for (int i = 0; i < rows.size() && i < limit; i++) {
            JSONObject item = new JSONObject();
            item.put("label", rows.get(i)[0]);
            item.put("package", rows.get(i)[1]);
            arr.put(item);
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("total", rows.size());
        o.put("apps", arr);
        return o;
    }

    static JSONObject eventsStatus(Context context) throws Exception {
        JSONArray triggers = com.wumin.automation.scheduler.TriggerStore.load(context);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("notification_listener",
                com.wumin.automation.events.NotificationWatcher.isEnabled(context));
        o.put("triggers", triggers.length());
        o.put("enabled", com.wumin.automation.scheduler.TriggerStore.enabledCount(triggers));
        o.put("event_seq", com.wumin.automation.EventCenter.currentSeq());
        return o;
    }
}
