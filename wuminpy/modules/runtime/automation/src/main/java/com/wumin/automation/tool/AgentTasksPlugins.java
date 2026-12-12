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
 * 插件工具：列出插件、启用/停用。
 *
 * 从 AgentTools 拆出。本族不触碰 JOBS / TERMS / EXEC 等运行状态，
 * 依赖的都是无状态辅助方法（经 import static 引入，调用处无需改写）。
 */
final class AgentTasksPlugins {

    private AgentTasksPlugins() {
    }

    static JSONObject plugins() throws Exception {
        IPluginManager pm = ServiceRegistry.INSTANCE.get(IPluginManager.class);
        JSONArray arr = new JSONArray();
        if (pm != null) {
            List<PluginDescriptor> all = pm.getDiscoveredPlugins();
            if (all != null) {
                for (PluginDescriptor d : all) {
                    JSONObject o = new JSONObject();
                    o.put("id", d.pluginId);
                    o.put("name", d.pluginName);
                    o.put("type", d.pluginType);
                    o.put("active", d.isActive);
                    o.put("status", d.statusMessage);
                    arr.put(o);
                }
            }
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("count", arr.length());
        o.put("plugins", arr);
        return o;
    }

    static JSONObject pluginToggle(String id, boolean activate) throws Exception {
        IPluginManager pm = ServiceRegistry.INSTANCE.get(IPluginManager.class);
        if (pm == null) throw new IllegalStateException("PluginManager 未注册");
        if (activate) {
            pm.activatePlugin(id, new Bundle());
        } else {
            pm.deactivatePlugin(id);
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("active", pm.isPluginActive(id));
        return o;
    }
}
