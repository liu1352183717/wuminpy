package com.wumin.wuminpy.components;


import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.wumin.wuminpy.R;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 组件管理界面：列出可下载组件，支持安装/删除、远程清单。
 */
public class ComponentsActivity extends com.wumin.core.ui.BaseHostActivity {

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LinearLayout container;
    private ProgressBar progress;
    private TextView status;
    private EditText manifestUrl;
    private volatile boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_components);

        findViewById(R.id.toolbar).setOnClickListener(null);
        ((com.google.android.material.appbar.MaterialToolbar) findViewById(R.id.toolbar))
                .setNavigationOnClickListener(v -> finish());
        container = findViewById(R.id.listContainer);
        progress = findViewById(R.id.progress);
        status = findViewById(R.id.txtStatus);
        manifestUrl = findViewById(R.id.editManifestUrl);
        manifestUrl.setText(ComponentManager.getRemoteManifest(this));

        findViewById(R.id.btnSaveManifest).setOnClickListener(v -> {
            ComponentManager.setRemoteManifest(this, manifestUrl.getText().toString().trim());
            Toast.makeText(this, "已保存，正在刷新清单", Toast.LENGTH_SHORT).show();
            refresh();
        });
        findViewById(R.id.btnRefresh).setOnClickListener(v -> refresh());

        refresh();
    }

    private void refresh() {
        container.removeAllViews();
        setStatus("加载清单中…");
        executor.execute(() -> {
            List<ComponentManager.Component> list = ComponentManager.load(this);
            handler.post(() -> {
                container.removeAllViews();
                if (list.isEmpty()) {
                    setStatus("清单为空");
                    return;
                }
                setStatus("");
                for (ComponentManager.Component c : list) addRow(c);
            });
        });
    }

    private void addRow(ComponentManager.Component c) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(0, 18, 0, 18);

        TextView title = new TextView(this);
        title.setText(c.name + "  ·  " + ComponentManager.humanSize(c.size));
        title.setTextSize(16);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        card.addView(title);

        TextView desc = new TextView(this);
        String detail = c.description;
        if (TextUtils.isEmpty(detail)) detail = c.url;
        desc.setText(detail);
        desc.setTextSize(12);
        card.addView(desc);

        boolean installed = ComponentManager.isInstalled(this, c);
        TextView state = new TextView(this);
        state.setText(installed ? "已安装：" + ComponentManager.installDir(this, c).getAbsolutePath() : "未安装");
        state.setTextSize(12);
        card.addView(state);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        boolean removable = !installed || ComponentManager.canRemove(this, c);
        com.google.android.material.button.MaterialButton action =
                new com.google.android.material.button.MaterialButton(this);
        action.setText(installed ? (removable ? "删除" : "已安装（共享目录）") : "下载安装");
        action.setEnabled(!installed || removable);
        action.setOnClickListener(v -> {
            if (busy) {
                Toast.makeText(this, "正在处理其他任务", Toast.LENGTH_SHORT).show();
                return;
            }
            if (installed) {
                executor.execute(() -> {
                    try {
                        ComponentManager.remove(this, c);
                    } catch (Exception e) {
                        handler.post(() -> Toast.makeText(this, "删除失败: " + e.getMessage(), Toast.LENGTH_LONG).show());
                        return;
                    }
                    handler.post(() -> {
                        Toast.makeText(this, "已删除 " + c.name, Toast.LENGTH_SHORT).show();
                        refresh();
                    });
                });
            } else {
                startInstall(c);
            }
        });
        actions.addView(action);
        card.addView(actions);

        View divider = new View(this);
        divider.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1));
        card.addView(divider);

        container.addView(card);
    }

    private void startInstall(ComponentManager.Component c) {
        busy = true;
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(0);
        setStatus("准备下载 " + c.name);
        executor.execute(() -> ComponentManager.install(this, c, new ComponentManager.Listener() {
            @Override
            public void onProgress(String stage, long done, long total) {
                handler.post(() -> {
                    setStatus(stage + (total > 0
                            ? String.format(java.util.Locale.US, " %d%% (%s/%s)",
                            (int) (done * 100 / total),
                            ComponentManager.humanSize(done),
                            ComponentManager.humanSize(total))
                            : "…"));
                    if (total > 0) progress.setProgress((int) (done * 100 / total));
                });
            }

            @Override
            public void onDone(String message) {
                busy = false;
                handler.post(() -> {
                    progress.setVisibility(View.GONE);
                    setStatus(message);
                    Toast.makeText(ComponentsActivity.this, message, Toast.LENGTH_LONG).show();
                    refresh();
                });
            }

            @Override
            public void onError(String message) {
                busy = false;
                handler.post(() -> {
                    progress.setVisibility(View.GONE);
                    setStatus("失败: " + message);
                    Toast.makeText(ComponentsActivity.this, "失败: " + message, Toast.LENGTH_LONG).show();
                });
            }
        }));
    }

    private void setStatus(String text) {
        status.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
        status.setText(text);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
