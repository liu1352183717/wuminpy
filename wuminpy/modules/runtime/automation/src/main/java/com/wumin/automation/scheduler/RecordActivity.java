package com.wumin.automation.scheduler;

import java.io.File;
import java.util.Arrays;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.wumin.automation.R;
import com.wumin.automation.Recorder;

import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 操作录制页面：开始/停止录制，列出已生成的脚本。
 * 布局见 res-runtime/layout/activity_record.xml，颜色全部走主题属性，玻璃模式下由外壳透出模糊背景。
 */
public class RecordActivity extends com.wumin.core.ui.BaseHostActivity {

    private TextView status;
    private TextInputEditText nameInput;
    private LinearLayout list;
    private MaterialButton startBtn;
    private MaterialButton stopBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageLayout(R.layout.activity_record);
        ((TextView) findViewById(com.wumin.core.ui.R.id.tv_page_title)).setText("操作录制");
        ((TextView) findViewById(com.wumin.core.ui.R.id.tv_page_subtitle))
                .setText("录制触控操作并生成 Python 脚本");
        findViewById(com.wumin.core.ui.R.id.btn_page_back).setOnClickListener(v -> finish());
        status = findViewById(R.id.status);
        nameInput = findViewById(R.id.input_name);
        list = findViewById(R.id.list);
        startBtn = findViewById(R.id.btn_start);
        stopBtn = findViewById(R.id.btn_stop);
        startBtn.setOnClickListener(v -> start());
        stopBtn.setOnClickListener(v -> stop());
        findViewById(R.id.btn_floaty).setOnClickListener(v -> toggleFloaty());
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void toggleFloaty() {
        if (!android.provider.Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_LONG).show();
            startActivity(new android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + getPackageName())));
            return;
        }
        if (RecordFloatyService.isRunning()) {
            RecordFloatyService.stop(this);
            Toast.makeText(this, "悬浮按钮已关闭", Toast.LENGTH_SHORT).show();
            return;
        }
        RecordFloatyService.start(this);
        Toast.makeText(this, "悬浮按钮已显示：点「录」开始，点「停」结束", Toast.LENGTH_LONG).show();
    }

    private void start() {
        if (Recorder.isRecording()) {
            Toast.makeText(this, "已在录制中，点悬浮按钮或「停止并生成」结束",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String path = Recorder.start(this, nameInput.getText() == null ? "" : nameInput.getText().toString());
        Toast.makeText(this, "开始录制", Toast.LENGTH_SHORT).show();
        status.setText("录制中…\n" + path);
        refreshButtons();
    }

    private void stop() {
        String result = Recorder.stop(this);
        Toast.makeText(this, result.contains("\"ok\":true") ? "已生成脚本" : "停止失败",
                Toast.LENGTH_LONG).show();
        refresh();
    }

    private void refresh() {
        try {
            org.json.JSONObject o = new org.json.JSONObject(Recorder.status());
            boolean recording = o.optBoolean("recording", false);
            StringBuilder sb = new StringBuilder();
            sb.append(recording ? "● 录制中" : "○ 空闲");
            sb.append(" · 已录 ").append(o.optInt("steps", 0)).append(" 步");
            if (recording) sb.append('\n').append("文件：").append(o.optString("path"));
            status.setText(sb.toString());
        } catch (Exception e) {
            status.setText(Recorder.status());
        }
        refreshButtons();
        list.removeAllViews();
        File dir = new File("/sdcard/PYScripts/recordings");
        File[] files = dir.listFiles((d, n) -> n.endsWith(".jsonl"));
        if (files != null) {
            Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (File f : files) {
                TextView item = (TextView) getLayoutInflater()
                        .inflate(R.layout.item_record, list, false);
                String base = f.getName().replace(".jsonl", "");
                File script = new File("/sdcard/PYScripts", base + ".py");
                item.setText("• " + base + (script.isFile() ? "  ✓ 已生成脚本" : "  （未生成）"));
                list.addView(item);
            }
        }
        if (list.getChildCount() == 0) {
            TextView empty = (TextView) getLayoutInflater()
                    .inflate(R.layout.item_record, list, false);
            empty.setText("还没有录制记录");
            list.addView(empty);
        }
    }

    private void refreshButtons() {
        boolean recording = Recorder.isRecording();
        startBtn.setEnabled(!recording);
        stopBtn.setEnabled(recording);
    }
}
