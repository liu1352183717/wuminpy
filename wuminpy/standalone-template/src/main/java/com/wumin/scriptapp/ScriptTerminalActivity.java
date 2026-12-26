package com.wumin.scriptapp;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;

import com.wumin.scriptapp.R;

import java.io.File;

public class ScriptTerminalActivity extends AppCompatActivity {
    private TextView outputView;
    private TextView statusView;
    private ProgressBar progressRunning;
    private ScrollView scrollView;
    private Handler mainHandler;
    private final SpannableStringBuilder outputBuffer = new SpannableStringBuilder();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_terminal);
        StandaloneInsets.applySystemBarPadding(findViewById(R.id.terminal_root));
        StandalonePermissions.requestNotificationPermission(this);
        mainHandler = new Handler(Looper.getMainLooper());

        outputView = findViewById(R.id.output_text);
        statusView = findViewById(R.id.script_status);
        progressRunning = findViewById(R.id.progress_running);
        scrollView = findViewById(R.id.output_scroll);
        Button crashBtn = findViewById(R.id.btn_crash_log);

        com.wumin.logger.LogManager.getInstance().setForwarder(new com.wumin.logger.LogForwarder() {
            @Override
            public void sendLog(com.wumin.logger.LogEntry entry) {
                appendOutput(entry.getText() + "\n",
                        entry.isError() ? color(R.color.script_error) : color(R.color.script_log_text));
            }

            @Override
            public void sendCrashLog(com.wumin.logger.LogEntry entry) {
                appendOutput(entry.getText() + "\n", color(R.color.script_error));
            }
        }, true);

        crashBtn.setOnClickListener(v -> startActivity(new Intent(this, CrashLogActivity.class)));

        if (CrashHandler.wasCrashed(this) || CrashHandler.hasCrashLog(this)) {
            startActivity(new Intent(this, CrashLogActivity.class));
        }
        CrashHandler.markRunning(this);

        new Thread(this::runScript).start();
    }

    @Override
    protected void onDestroy() {
        CrashHandler.markCleanExit(this);
        super.onDestroy();
    }

    private void runScript() {
        try {
            setStatus(getString(R.string.script_terminal_status_running),
                    color(R.color.script_primary), true);
            appendOutput(">>> 正在启动 Python ...\n", color(R.color.script_log_muted));
            com.wumin.logger.LogManager.setThreadSource(com.wumin.logger.LogSource.SCRIPT);
            PythonEnv.ensureInitialized(this);

            File scriptFile = new File(getFilesDir(), "script/main.py");
            if (!scriptFile.exists()) {
                appendOutput("!!! 未找到脚本文件\n", color(R.color.script_error));
                setStatus(getString(R.string.script_terminal_status_error),
                        color(R.color.script_error), false);
                return;
            }

            appendOutput(">>> 运行 " + scriptFile.getName() + "\n",
                    color(R.color.script_log_muted));
            int ret = PythonEnv.runFile(this, scriptFile.getAbsolutePath());
            CrashHandler.markCleanExit(this);

            if (ret == 0) {
                appendOutput(">>> 脚本运行完成\n", color(R.color.script_success));
                setStatus(getString(R.string.script_terminal_status_done),
                        color(R.color.script_success), false);
            } else {
                appendOutput("!!! 脚本退出码: " + ret + "\n", color(R.color.script_error));
                setStatus(getString(R.string.script_terminal_status_error),
                        color(R.color.script_error), false);
            }
        } catch (Exception e) {
            appendOutput("!!! " + e.getMessage() + "\n", color(R.color.script_error));
            setStatus(getString(R.string.script_terminal_status_error),
                    color(R.color.script_error), false);
            e.printStackTrace();
        } finally {
            com.wumin.logger.LogManager.clearThreadSource();
        }
    }

    private void appendOutput(String text, int color) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(() -> appendOutput(text, color));
            return;
        }
        int start = outputBuffer.length();
        outputBuffer.append(text);
        outputBuffer.setSpan(new ForegroundColorSpan(color), start, outputBuffer.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (outputBuffer.length() > 20000) {
            outputBuffer.delete(0, outputBuffer.length() / 3);
        }
        outputView.setText(outputBuffer);
        scrollView.postDelayed(() -> scrollView.fullScroll(View.FOCUS_DOWN), 50);
    }

    private void setStatus(String text, int color, boolean showProgress) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(() -> setStatus(text, color, showProgress));
            return;
        }
        statusView.setText(text);
        statusView.setTextColor(color);
        progressRunning.setVisibility(showProgress ? View.VISIBLE : View.GONE);
    }

    private int color(int resId) {
        return getColor(resId);
    }
}
