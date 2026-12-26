package com.wumin.automation.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.automation.R;
import com.wumin.automation.tool.InlinePythonSession;
import com.wumin.core.ui.BaseHostActivity;
import com.wumin.python.runtime.PythonRuntimeManager;
import com.wumin.python.ScriptProcessPool;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 运行时管理：脚本槽位、任务队列、进程内存的实时视图（2s 自动刷新）。
 * 数据源与 MCP 的 runtime_* 工具一致：PythonRuntimeManager + ActivityManager。
 */
public class RuntimeManagerActivity extends BaseHostActivity {
    private static final long REFRESH_MS = 2000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private volatile boolean refreshing;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    private TextView statusView;
    private LinearLayout slotsList;
    private LinearLayout tasksList;
    private LinearLayout processesList;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageLayout(R.layout.activity_runtime);
        ((TextView) findViewById(com.wumin.core.ui.R.id.tv_page_title)).setText("运行时管理");
        ((TextView) findViewById(com.wumin.core.ui.R.id.tv_page_subtitle))
                .setText("查看脚本槽位、任务队列与进程内存");
        findViewById(com.wumin.core.ui.R.id.btn_page_back).setOnClickListener(v -> finish());
        statusView = findViewById(R.id.status);
        slotsList = findViewById(R.id.slots_list);
        tasksList = findViewById(R.id.tasks_list);
        processesList = findViewById(R.id.processes_list);
        findViewById(R.id.btn_refresh).setOnClickListener(v -> refresh());
        findViewById(R.id.btn_reset).setOnClickListener(v -> confirmReset());
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(ticker);
        io.shutdownNow();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle("强制重置运行时")
                .setMessage("结束全部脚本进程并清空任务队列（卡死恢复用）。")
                .setNegativeButton("取消", null)
                .setPositiveButton("重置", (d, w) -> {
                    final Context app = getApplicationContext();
                    io.execute(() -> {
                        ScriptProcessPool.forceReset(app);
                        handler.post(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(this, "正在重置运行时", Toast.LENGTH_SHORT).show();
                            refresh();
                        });
                    });
                })
                .show();
    }

    /** 数据采集放后台线程：诊断/内存统计/会话状态都不该阻塞主线程。 */
    private void refresh() {
        if (refreshing) return;
        refreshing = true;
        final Context app = getApplicationContext();
        io.execute(() -> {
            Snapshot snap;
            try {
                snap = collect(app);
            } catch (Exception e) {
                snap = Snapshot.error("读取运行时状态失败: " + e);
            }
            final Snapshot s = snap;
            handler.post(() -> {
                refreshing = false;
                if (isFinishing() || isDestroyed()) return;
                render(s);
            });
        });
    }

    private static Snapshot collect(Context context) throws Exception {
        JSONObject diag = new JSONObject(PythonRuntimeManager.getInstance().diagnosticsJson());
        JSONArray slots = diag.optJSONArray("slots");
        JSONArray tasks = diag.optJSONArray("tasks");
        JSONArray queue = diag.optJSONArray("queue");

        Snapshot s = new Snapshot();
        int busy = 0;
        int running = 0;
        for (int i = 0; slots != null && i < slots.length(); i++) {
            JSONObject o = slots.optJSONObject(i);
            if (o == null) continue;
            String state = o.optString("state", "");
            if (!"IDLE".equals(state)) busy++;
            if ("RUNNING".equals(state) || "STARTING".equals(state)) running++;
            s.slotRows.add(slotText(o));
        }
        if (s.slotRows.isEmpty()) s.slotRows.add("没有槽位信息");

        for (int i = 0; tasks != null && i < tasks.length(); i++) {
            JSONObject o = tasks.optJSONObject(i);
            if (o != null) s.taskRows.add(taskText(o));
        }
        if (s.taskRows.isEmpty()) s.taskRows.add("暂无任务");

        JSONObject memory = RuntimeProcesses.snapshot(context, true);
        JSONArray processes = memory.getJSONArray("processes");
        for (int i = 0; i < processes.length(); i++) {
            s.procRows.add(describe(processes.getJSONObject(i)));
        }
        JSONObject system = memory.optJSONObject("systemMemory");
        if (s.procRows.isEmpty()) s.procRows.add("暂无进程信息");

        JSONObject sess = InlinePythonSession.status();
        s.status = "槽位 忙 " + busy + " / " + (slots != null ? slots.length() : 0)
                + " · 运行 " + running
                + " · 队列 " + (queue != null ? queue.length() : 0)
                + " · 会话 " + (sess.optBoolean("running") ? "运行中" : "未运行")
                + " · 总 PSS " + memory.getLong("totalPssKb") + " KB"
                + (system != null && system.optBoolean("lowMemory") ? " · 系统内存不足" : "");
        return s;
    }

    private void render(Snapshot s) {
        statusView.setText(s.status);
        fill(slotsList, s.slotRows);
        fill(tasksList, s.taskRows);
        fill(processesList, s.procRows);
    }

    private void fill(LinearLayout container, List<String> rows) {
        container.removeAllViews();
        for (String text : rows) container.addView(row(text));
    }

    private static final class Snapshot {
        final List<String> slotRows = new ArrayList<>();
        final List<String> taskRows = new ArrayList<>();
        final List<String> procRows = new ArrayList<>();
        String status = "";

        static Snapshot error(String msg) {
            Snapshot s = new Snapshot();
            s.status = msg;
            return s;
        }
    }

    private View row(String text) {
        TextView tv = (TextView) getLayoutInflater()
                .inflate(R.layout.item_record, slotsList, false);
        tv.setText(text);
        return tv;
    }

    private static String slotText(JSONObject s) {
        StringBuilder sb = new StringBuilder();
        sb.append(s.optString("state", "?"));
        if (s.optBoolean("reserved")) sb.append(" · 保留");
        sb.append("  ").append(s.optString("name", "?"))
                .append("  gen=").append(s.optLong("generation", 0));
        if (!s.isNull("taskId")) sb.append("\n  ").append(s.optString("taskId"));
        if (!s.isNull("type")) sb.append(" · ").append(s.optString("type"));
        if (!s.isNull("taskState")) sb.append(" · ").append(s.optString("taskState"));
        if (!s.isNull("filePath")) sb.append("\n  ").append(s.optString("filePath"));
        return sb.toString();
    }

    private static String taskText(JSONObject t) {
        StringBuilder sb = new StringBuilder();
        sb.append("[").append(t.optString("state", "?")).append("] ")
                .append(t.optString("type", "?")).append(" ").append(t.optString("id", "?"));
        if (!t.isNull("slot")) sb.append("  ").append(t.optString("slot"));
        if (!t.isNull("filePath")) sb.append("\n  ").append(t.optString("filePath"));
        if (!t.isNull("error")) sb.append("\n  err: ").append(t.optString("error"));
        return sb.toString();
    }

    private static String describe(JSONObject p) throws Exception {
        String role = p.getString("role");
        StringBuilder text = new StringBuilder(RuntimeProcessRole.label(role))
                .append(p.getBoolean("managed") ? " · 纳管  " : " · 未纳管  ")
                .append(p.getString("process"))
                .append(p.getBoolean("self") ? " (本进程)" : "")
                .append("  pid=").append(p.getInt("pid"))
                .append("  imp=").append(p.getInt("importance"));
        appendMetric(text, p, "threads", "  线程 ", "");
        appendMetric(text, p, "fds", "  FD ", "");
        appendMetric(text, p, "pssKb", "\nPSS ", " KB");
        appendMetric(text, p, "javaHeapKb", "  Java ", " KB");
        appendMetric(text, p, "nativeHeapKb", "  Native ", " KB");
        appendMetric(text, p, "graphicsKb", "  图形 ", " KB");
        return text.toString();
    }

    private static void appendMetric(StringBuilder out, JSONObject p, String key, String label, String unit) {
        int value = p.optInt(key, -1);
        if (value >= 0) out.append(label).append(value).append(unit);
    }
}
