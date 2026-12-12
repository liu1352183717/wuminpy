package com.wumin.wuminpy;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.util.TypedValue;
import android.widget.TextView;
import android.widget.Toast;
import android.view.inputmethod.EditorInfo;
import android.text.Editable;
import android.text.TextWatcher;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.wumin.core.AppConfig;
import com.wumin.automation.tool.AgentServer;

public class MoreActivity extends com.wumin.core.ui.BaseHostActivity {

    private TextInputEditText etPipMirror;
    private MaterialSwitch swLogShowInternal;
    private TextInputEditText etScriptPath;
    private TextInputLayout scriptPathLayout;
    private MaterialSwitch swMcpServer;
    private MaterialSwitch swMcpLan;
    private TextView tvMcpInfo;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageLayout(R.layout.activity_more_setting);

        initViews();
        loadSettings();
        setupListeners();
    }

    private void initViews() {
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        TextInputLayout pipMirrorLayout = findViewById(R.id.pip_mirror);
        etPipMirror = (TextInputEditText) pipMirrorLayout.getEditText();

        swLogShowInternal = findViewById(R.id.log_show_all);

        scriptPathLayout = findViewById(R.id.script_path);
        etScriptPath = (TextInputEditText) scriptPathLayout.getEditText();

        swMcpServer = findViewById(R.id.sw_mcp_server);
        swMcpLan = findViewById(R.id.sw_mcp_lan);
        tvMcpInfo = findViewById(R.id.tv_mcp_info);
    }

    private void loadSettings() {
        etPipMirror.setText(AppConfig.INSTANCE.getPipMirror());
        swLogShowInternal.setChecked(AppConfig.INSTANCE.getLogShowInternal());
        etScriptPath.setText(AppConfig.INSTANCE.getScriptPath());

        swMcpServer.setChecked(AgentServer.isRunning());
        swMcpLan.setChecked(AgentServer.isLanEnabled(this));
        updateMcpViews();
    }

    private void setupListeners() {
        etPipMirror.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                AppConfig.INSTANCE.setPipMirror(s.toString());
            }
        });

        swLogShowInternal.setOnCheckedChangeListener((buttonView, isChecked) ->
                AppConfig.INSTANCE.setLogShowInternal(isChecked));

        findViewById(R.id.btn_apply_script_path).setOnClickListener(v -> commitScriptPath());
        etScriptPath.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                commitScriptPath();
                return true;
            }
            return false;
        });

        swMcpServer.setOnCheckedChangeListener((buttonView, isChecked) -> {
            AgentServer.setEnabled(this, isChecked);
            if (isChecked) {
                AgentServer.start(this);
                com.wumin.automation.tool.McpKeepAliveService.start(this);
            } else {
                AgentServer.stopServer();
                com.wumin.automation.tool.McpKeepAliveService.stop(this);
            }
            updateMcpViews();
        });

        swMcpLan.setOnCheckedChangeListener((buttonView, isChecked) -> {
            AgentServer.setLan(this, isChecked);
            updateMcpViews();
        });

        findViewById(R.id.btn_mcp_token).setOnClickListener(v -> copyToken());

        findViewById(R.id.about_developer).setOnClickListener(v -> {
            Intent intent = new Intent(this, InfoPageActivity.class);
            intent.putExtra(InfoPageActivity.EXTRA_TITLE, getString(R.string.developer_info_title));
            intent.putExtra(InfoPageActivity.EXTRA_CONTENT, getString(R.string.developer_info_content));
            startActivity(intent);
        });

        findViewById(R.id.crash_log_entry).setOnClickListener(v ->
                startActivity(new Intent(this, com.wumin.codeeditor.CrashLogActivity.class)));
    }

    private void updateMcpViews() {
        boolean running = AgentServer.isRunning();
        boolean lan = AgentServer.isLanEnabled(this);
        swMcpServer.setChecked(running);
        swMcpLan.setEnabled(running);
        swMcpLan.setChecked(running && lan);
        if (!running) {
            tvMcpInfo.setText("服务未启动");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("本机: http://127.0.0.1:8099/mcp");
        if (lan) {
            for (String ip : com.wumin.automation.tool.AgentServer.localIpsPublic()) {
                sb.append("\n局域网: http://").append(ip).append(":8099/mcp");
            }
            if (sb.indexOf("局域网") < 0) {
                sb.append("\n局域网: 未获取到 IP");
            }
        } else {
            sb.append("\n局域网: 未开启");
        }
        sb.append("\nToken: ").append(AgentServer.currentToken());
        tvMcpInfo.setText(sb.toString());
    }

    private void copyToken() {
        String token = AgentServer.currentToken();
        if (token == null || token.isEmpty()) {
            Toast.makeText(this, "服务未启动", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("mcp-token", token));
        Toast.makeText(this, "Token 已复制", Toast.LENGTH_SHORT).show();
    }

    private void commitScriptPath() {
        if (etScriptPath == null) return;
        String normalized = AppConfig.normalizeScriptPath(String.valueOf(etScriptPath.getText()));
        if (!normalized.equals(AppConfig.INSTANCE.getScriptPath())) {
            AppConfig.INSTANCE.setScriptPath(normalized);
        }
        if (!normalized.equals(String.valueOf(etScriptPath.getText()))) {
            etScriptPath.setText(normalized);
        }
        etScriptPath.setSelection(normalized.length());

        java.io.File dir = AppConfig.ensureScriptDir();
        if (!dir.exists() || !dir.isDirectory()) {
            scriptPathLayout.setError("目录创建失败，请检查存储权限或路径");
            return;
        }
        scriptPathLayout.setError(null);
    }

    private abstract static class SimpleTextWatcher implements TextWatcher {
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {}
    }
}
