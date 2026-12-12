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
 * 触发器工具：列出/新增/删除/清空/立即执行。
 *
 * 从 AgentTools 拆出。这族只依赖 :automation 模块内的
 * TriggerStore / TriggerScheduler，不碰 JOBS / TERMS 等运行状态，
 * 是最先搬出的一族。
 */
final class AgentTasksTrigger {

    private AgentTasksTrigger() {
    }

    static JSONObject triggerList(Context context) throws Exception {
        JSONArray triggers = com.wumin.automation.scheduler.TriggerStore.load(context);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("count", triggers.length());
        o.put("triggers", triggers);
        return o;
    }

    static JSONObject triggerAdd(Context context, JSONObject a) throws Exception {
        String script = requireString(a, "script");
        String type = requireString(a, "type");
        if (!"interval".equals(type) && !"daily".equals(type) && !"event".equals(type)) {
            throw new ParamException("type 只能是 interval / daily / event");
        }
        JSONObject t = new JSONObject();
        String id = a.optString("id", "");
        if (id.isEmpty()) id = "t" + System.currentTimeMillis();
        t.put("id", id);
        t.put("script", script);
        t.put("type", type);
        t.put("value", a.optString("value", ""));
        t.put("enabled", a.optBoolean("enabled", true));
        t.put("event_filter", a.optString("event_filter", ""));
        t.put("last_run", 0);
        t.put("next_run", "event".equals(type) ? 0
                : com.wumin.automation.scheduler.TriggerScheduler.computeNext(t, System.currentTimeMillis()));
        com.wumin.automation.scheduler.TriggerStore.upsert(context, t);
        com.wumin.automation.scheduler.TriggerScheduler.reload(context);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("trigger", t);
        return o;
    }

    static JSONObject triggerRemove(Context context, String id) throws Exception {
        com.wumin.automation.scheduler.TriggerStore.remove(context, id);
        com.wumin.automation.scheduler.TriggerScheduler.reload(context);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("removed", id);
        return o;
    }

    static JSONObject triggerClear(Context context) throws Exception {
        com.wumin.automation.scheduler.TriggerStore.clear(context);
        com.wumin.automation.scheduler.TriggerScheduler.reload(context);
        return ok("triggers-cleared");
    }

    static JSONObject triggerRun(Context context, String id) throws Exception {
        JSONObject result = com.wumin.automation.scheduler.TriggerScheduler.runNow(context, id);
        result.put("ok", result.optBoolean("ok", true));
        return result;
    }
}
