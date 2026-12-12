package com.wumin.automation.scheduler;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.wumin.automation.EventCenter;
import com.wumin.automation.events.NotificationWatcher;
import com.wumin.automation.R;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 定时任务与事件面板：可视化增删触发器、启停、立即执行、查看最近事件。
 * 布局见 res-runtime/layout/activity_triggers.xml 与 item_trigger.xml，颜色全部走主题属性。
 */
public class TriggersActivity extends com.wumin.core.ui.BaseHostActivity {

    private LinearLayout list;
    private TextView status;
    private TextView eventsView;
    private final SimpleDateFormat timeFormat =
            new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault());
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageLayout(R.layout.activity_triggers);
        MaterialToolbar bar = findViewById(R.id.toolbar);
        bar.setNavigationOnClickListener(v -> finish());
        status = findViewById(R.id.status);
        list = findViewById(R.id.list);
        eventsView = findViewById(R.id.events);
        findViewById(R.id.btn_add).setOnClickListener(v -> showAddDialog());
        findViewById(R.id.btn_clear).setOnClickListener(v -> confirmClear());
        findViewById(R.id.btn_refresh).setOnClickListener(v -> refresh());
        refresh();
    }

    private void refresh() {
        try {
            JSONArray triggers = TriggerStore.load(this);
            list.removeAllViews();
            boolean notif = NotificationWatcher.isEnabled(this);
            status.setText("已启用 " + TriggerStore.enabledCount(triggers)
                    + " / 共 " + triggers.length() + " 个触发器"
                    + " · 通知监听：" + (notif ? "已授权" : "未授权")
                    + "\n配置文件：" + TriggerStore.file().getAbsolutePath());
            if (triggers.length() == 0) {
                list.addView(inflateEmpty("还没有触发器，点「新增触发器」创建"));
            }
            for (int i = 0; i < triggers.length(); i++) {
                JSONObject t = triggers.optJSONObject(i);
                if (t != null) list.addView(buildRow(t));
            }
            renderEvents();
        } catch (Exception e) {
            Toast.makeText(this, "读取失败: " + e, Toast.LENGTH_LONG).show();
        }
    }

    private View buildRow(JSONObject t) {
        View card = getLayoutInflater().inflate(R.layout.item_trigger, list, false);
        ((TextView) card.findViewById(R.id.name))
                .setText(t.optString("id") + " · " + describe(t));
        ((TextView) card.findViewById(R.id.script)).setText(t.optString("script"));
        ((TextView) card.findViewById(R.id.times)).setText("上次 "
                + formatTime(t.optLong("last_run", 0))
                + " · 下次 " + formatTime(t.optLong("next_run", 0)));
        MaterialSwitch enable = card.findViewById(R.id.enable);
        enable.setChecked(t.optBoolean("enabled", true));
        enable.setOnCheckedChangeListener((btn, checked) -> toggle(t.optString("id"), checked));
        MaterialButton run = card.findViewById(R.id.btn_run);
        run.setOnClickListener(v -> runNow(t.optString("id")));
        MaterialButton delete = card.findViewById(R.id.btn_delete);
        delete.setOnClickListener(v -> confirmRemove(t.optString("id")));
        return card;
    }

    private View inflateEmpty(String text) {
        View row = getLayoutInflater().inflate(R.layout.item_record, list, false);
        ((TextView) row.findViewById(R.id.title)).setText(text);
        return row;
    }

    private void renderEvents() {
        JSONArray events = EventCenter.recent(null, 20);
        StringBuilder sb = new StringBuilder();
        for (int i = events.length() - 1; i >= 0; i--) {
            JSONObject e = events.optJSONObject(i);
            if (e == null) continue;
            sb.append(timeFormat.format(new Date(e.optLong("ts"))))
                    .append("  ").append(e.optString("type"));
            JSONObject data = e.optJSONObject("data");
            if (data != null && data.length() > 0) {
                String s = data.toString();
                sb.append("  ").append(s.length() > 80 ? s.substring(0, 80) + "…" : s);
            }
            sb.append('\n');
        }
        eventsView.setText(sb.length() == 0 ? "暂无事件" : sb.toString());
    }

    private void toggle(String id, boolean enabled) {
        try {
            JSONArray triggers = TriggerStore.load(this);
            JSONObject t = TriggerStore.find(triggers, id);
            if (t == null) return;
            t.put("enabled", enabled);
            if (enabled && !"event".equals(t.optString("type"))) {
                t.put("next_run", TriggerScheduler.computeNext(t, System.currentTimeMillis()));
            }
            TriggerStore.save(this, triggers);
            TriggerScheduler.reload(this);
        } catch (Exception e) {
            Toast.makeText(this, "保存失败: " + e, Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    private void runNow(String id) {
        new Thread(() -> {
            try {
                TriggerScheduler.runNow(this, id);
                handler.post(() -> {
                    Toast.makeText(this, "已启动", Toast.LENGTH_SHORT).show();
                    refresh();
                });
            } catch (Exception e) {
                handler.post(() -> Toast.makeText(this,
                        "执行失败: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }, "trigger-run").start();
    }

    private void confirmRemove(String id) {
        new AlertDialog.Builder(this)
                .setTitle("删除触发器")
                .setMessage(id)
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> {
                    TriggerStore.remove(this, id);
                    TriggerScheduler.reload(this);
                    refresh();
                })
                .show();
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle("清空所有触发器？")
                .setMessage("该操作会删除 " + TriggerStore.file().getAbsolutePath())
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (d, w) -> {
                    TriggerStore.clear(this);
                    TriggerScheduler.reload(this);
                    refresh();
                })
                .show();
    }

    private void showAddDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, 0);

        EditText script = new EditText(this);
        script.setHint("/sdcard/PYScripts/脚本.py");
        script.setText("/sdcard/PYScripts/");
        script.setInputType(InputType.TYPE_CLASS_TEXT);
        box.addView(label("脚本路径"));
        box.addView(script);

        Spinner type = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                new String[]{"interval（每隔 N 秒）", "daily（每天 HH:MM）", "event（事件触发）"});
        type.setAdapter(adapter);
        box.addView(label("类型"));
        box.addView(type);

        EditText value = new EditText(this);
        value.setHint("3600 / 08:00,18:30 / charging");
        box.addView(label("参数"));
        box.addView(value);

        EditText id = new EditText(this);
        id.setHint("可留空");
        box.addView(label("ID（可选）"));
        box.addView(id);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("新增触发器")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", null)
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String typeValue = new String[]{"interval", "daily", "event"}[type.getSelectedItemPosition()];
            try {
                JSONObject t = new JSONObject();
                String realId = id.getText().toString().trim();
                t.put("id", realId.isEmpty() ? "t" + System.currentTimeMillis() : realId);
                t.put("script", script.getText().toString().trim());
                t.put("type", typeValue);
                t.put("value", value.getText().toString().trim());
                t.put("enabled", true);
                t.put("event_filter", "");
                t.put("last_run", 0);
                t.put("next_run", "event".equals(typeValue) ? 0
                        : TriggerScheduler.computeNext(t, System.currentTimeMillis()));
                if (t.optString("script").isEmpty()) {
                    Toast.makeText(this, "脚本路径不能为空", Toast.LENGTH_SHORT).show();
                    return;
                }
                TriggerStore.upsert(this, t);
                TriggerScheduler.reload(this);
                dialog.dismiss();
                refresh();
            } catch (Exception e) {
                Toast.makeText(this, "保存失败: " + e, Toast.LENGTH_LONG).show();
            }
        });
    }

    private String describe(JSONObject t) {
        String type = t.optString("type");
        String value = t.optString("value");
        if ("interval".equals(type)) return "每 " + value + " 秒";
        if ("daily".equals(type)) return "每天 " + value;
        return "事件 " + value;
    }

    private String formatTime(long ts) {
        if (ts <= 0) return "—";
        return timeFormat.format(new Date(ts));
    }

    private TextView label(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        tv.setPadding(0, dp(10), 0, 0);
        return tv;
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }
}
