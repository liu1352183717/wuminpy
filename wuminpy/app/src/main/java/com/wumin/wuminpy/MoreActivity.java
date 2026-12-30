package com.wumin.wuminpy;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.hjq.permissions.permission.PermissionLists;
import com.hjq.permissions.XXPermissions;
import com.wumin.automation.assist.VoiceAssistBroker;
import com.wumin.core.AppConfig;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.inputmethod.EditorInfo;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.Nullable;

public class MoreActivity extends com.wumin.core.ui.BaseHostActivity {
    private static final int REQ_ASSISTANT_ROLE = 0x5749;

    private TextInputEditText etPipMirror;
    private MaterialSwitch swLogShowInternal;
    private TextInputEditText etScriptPath;
    private TextInputLayout scriptPathLayout;
    private TextView tvAssistStatus;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageLayout(R.layout.activity_more_setting);

        initViews();
        loadSettings();
        setupListeners();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateAssistStatus();
    }

    private void initViews() {
        ((TextView) findViewById(com.wumin.core.ui.R.id.tv_page_title)).setText("更多设置");
        ((TextView) findViewById(com.wumin.core.ui.R.id.tv_page_subtitle))
                .setText("环境、界面助手、日志与脚本路径");
        findViewById(com.wumin.core.ui.R.id.btn_page_back).setOnClickListener(v -> finish());

        TextInputLayout pipMirrorLayout = findViewById(R.id.pip_mirror);
        etPipMirror = (TextInputEditText) pipMirrorLayout.getEditText();

        swLogShowInternal = findViewById(R.id.log_show_all);

        scriptPathLayout = findViewById(R.id.script_path);
        etScriptPath = (TextInputEditText) scriptPathLayout.getEditText();
        tvAssistStatus = findViewById(R.id.voice_assist_status);
    }

    private void loadSettings() {
        etPipMirror.setText(AppConfig.INSTANCE.getPipMirror());
        swLogShowInternal.setChecked(AppConfig.INSTANCE.getLogShowInternal());
        etScriptPath.setText(AppConfig.INSTANCE.getScriptPath());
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

        findViewById(R.id.about_developer).setOnClickListener(v -> {
            Intent intent = new Intent(this, InfoPageActivity.class);
            intent.putExtra(InfoPageActivity.EXTRA_TITLE, getString(R.string.developer_info_title));
            intent.putExtra(InfoPageActivity.EXTRA_CONTENT, getString(R.string.developer_info_content));
            startActivity(intent);
        });

        findViewById(R.id.about_github).setOnClickListener(v ->
                openExternal("https://github.com/liu1352183717/wuminpy"));
        findViewById(R.id.about_share).setOnClickListener(v -> shareProject());

        findViewById(R.id.crash_log_entry).setOnClickListener(v ->
                startActivity(new Intent(this, com.wumin.codeeditor.CrashLogActivity.class)));

        findViewById(R.id.voice_assist_entry).setOnClickListener(v -> onVoiceAssistClicked());
    }

    private void openExternal(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "无法打开浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareProject() {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "WuminPy");
            send.putExtra(Intent.EXTRA_TEXT,
                    "WuminPy：在 Android 上写 Python 的应用\n"
                            + "https://github.com/liu1352183717/wuminpy");
            startActivity(Intent.createChooser(send, "分享 WuminPy"));
        } catch (Exception e) {
            Toast.makeText(this, "无法调起分享", Toast.LENGTH_SHORT).show();
        }
    }

    private void updateAssistStatus() {
        if (tvAssistStatus == null) return;
        boolean active = VoiceAssistBroker.isActiveAssistant(this);
        boolean ready = VoiceAssistBroker.isServiceReady();
        if (active && ready) {
            tvAssistStatus.setText("已设为默认语音助手 · 可读取 Assist 界面树");
        } else if (active) {
            tvAssistStatus.setText("已选中，等待系统绑定助手服务…");
        } else {
            tvAssistStatus.setText("未设为默认语音助手，点击前往系统设置");
        }
    }

    /**
     * 启用 WuminPy 界面助手。需要先授予 RECORD_AUDIO：系统会在本应用成为默认助手时把语音识别服务
     * 指向本包的 WuminRecognitionService，它需要麦克风权限才能把识别请求透明转发给原来的系统识别服务。
     */
    private void onVoiceAssistClicked() {
        if (VoiceAssistBroker.isActiveAssistant(this)) {
            updateAssistStatus();
            Toast.makeText(this, "已是默认助手；可用 MCP 工具 ui_assist_dump 读取当前界面",
                    Toast.LENGTH_LONG).show();
            return;
        }
        XXPermissions.with(this)
                .permission(PermissionLists.getRecordAudioPermission())
                .request((grantedList, deniedList) -> {
                    if (!deniedList.isEmpty()) {
                        Toast.makeText(MoreActivity.this, "需要麦克风权限来保持系统语音识别可用",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    openAssistantRoleSettings();
                });
    }

    private void openAssistantRoleSettings() {
        try {
            // RoleManager 的角色申请页要求以 for-result 方式启动，系统才能拿到请求包名。
            startActivityForResult(VoiceAssistBroker.createEnableAssistantIntent(this), REQ_ASSISTANT_ROLE);
        } catch (Exception e) {
            try {
                startActivityForResult(new Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS),
                        REQ_ASSISTANT_ROLE);
            } catch (Exception ignored) {
                Toast.makeText(this, "无法打开系统语音助手设置", Toast.LENGTH_SHORT).show();
            }
        }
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
