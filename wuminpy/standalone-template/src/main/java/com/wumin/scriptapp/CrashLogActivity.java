package com.wumin.scriptapp;

import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;

import com.google.android.material.button.MaterialButton;
import com.wumin.scriptapp.R;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

/**
 * 崩溃日志查看器——读取内部存储的 crash.log。
 * 独立界面，直接显示崩溃信息。
 */
public class CrashLogActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.script_bg));
        root.setPadding(dp(16), dp(16), dp(16), dp(16));

        // ── 标题栏 ──
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, 0, dp(12));

        TextView title = new TextView(this);
        title.setText("崩溃日志");
        title.setTextColor(ContextCompat.getColor(this, R.color.script_text));
        title.setTextSize(18);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        title.setLayoutParams(tp);

        Button clearBtn = createActionButton("清空");
        clearBtn.setText("清空");
        clearBtn.setOnClickListener(v -> {
            File log = CrashHandler.getLogFile(this);
            if (log.exists()) log.delete();
            loadLog();
            Toast.makeText(this, "已清空", Toast.LENGTH_SHORT).show();
        });

        Button backBtn = createActionButton("关闭");
        backBtn.setText("关闭");
        backBtn.setOnClickListener(v -> finish());

        bar.addView(title);
        bar.addView(clearBtn);
        bar.addView(backBtn);
        root.addView(bar);

        // ── 日志内容 ──
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundResource(R.drawable.bg_script_terminal);
        sv.setPadding(dp(12), dp(12), dp(12), dp(12));
        TextView tv = new TextView(this);
        tv.setId(android.R.id.text1);
        tv.setTextColor(ContextCompat.getColor(this, R.color.script_log_text));
        tv.setTextSize(11);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        sv.addView(tv);

        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
        sv.setLayoutParams(sp);
        root.addView(sv);

        // ── 底部提示 ──
        TextView hint = new TextView(this);
        hint.setText("崩溃日志存储在应用内部目录，无需存储权限");
        hint.setTextColor(ContextCompat.getColor(this, R.color.script_text_secondary));
        hint.setTextSize(10);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(10), 0, 0);
        root.addView(hint);

        setContentView(root);
        StandaloneInsets.applySystemBarPadding(root);
        loadLog();
    }

    private void loadLog() {
        TextView tv = findViewById(android.R.id.text1);
        File log = CrashHandler.getLogFile(this);
        File trace = new File(getFilesDir().getParent(), "startup_trace.txt");

        StringBuilder sb = new StringBuilder();

        // 先显示启动追踪
        sb.append("═══ 启动追踪 ═══\n");
        if (trace.exists()) {
            try (BufferedReader br = new BufferedReader(new FileReader(trace))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            } catch (Exception e) {
                sb.append("读取失败: ").append(e.getMessage()).append('\n');
            }
        } else {
            sb.append("(无启动记录 — APP 未能启动到 Application)\n");
        }
        sb.append('\n');

        // 再显示崩溃日志
        sb.append("═══ 崩溃日志 ═══\n");
        if (log.exists() && log.length() > 0) {
            try (BufferedReader br = new BufferedReader(new FileReader(log))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            } catch (Exception e) {
                sb.append("读取失败: ").append(e.getMessage()).append('\n');
            }
        } else {
            sb.append("(无崩溃日志)\n");
        }

        tv.setText(sb.toString());
    }

    private Button createActionButton(String text) {
        MaterialButton button = new MaterialButton(this);
        button.setText(text);
        button.setTextSize(12);
        button.setMinHeight(dp(40));
        button.setMinimumHeight(dp(40));
        button.setMinWidth(dp(72));
        button.setCornerRadius(dp(8));
        button.setTextColor(ContextCompat.getColor(this, R.color.script_primary));
        button.setBackgroundColor(ContextCompat.getColor(this, R.color.script_surface));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(40));
        lp.setMargins(dp(8), 0, 0, 0);
        button.setLayoutParams(lp);
        return button;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics());
    }
}
