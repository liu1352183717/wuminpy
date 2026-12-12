package com.wumin.wuminpy.ui.aitools;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.wumin.core.ScriptRuntime;
import com.wumin.core.ServiceRegistry;
import com.wumin.wuminpy.R;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

class ToolTestDialog {

    private final Context ctx;
    private final AIToolItem tool;
    private final List<ParamField> fields = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView tvResult;
    private Button btnExec;

    ToolTestDialog(Context ctx, AIToolItem tool) {
        this.ctx = ctx;
        this.tool = tool;
    }

    void show() {
        ScrollView scroll = new ScrollView(ctx);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 20, 32, 16);

        TextView tvName = new TextView(ctx);
        tvName.setText(tool.name);
        tvName.setTextSize(18f);
        tvName.setTypeface(null, android.graphics.Typeface.BOLD);
        tvName.setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurface));
        root.addView(tvName);

        TextView tvDesc = new TextView(ctx);
        tvDesc.setText(tool.description);
        tvDesc.setTextSize(13f);
        tvDesc.setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant));
        tvDesc.setPadding(0, 4, 0, 8);
        root.addView(tvDesc);

        TextView tvCall = new TextView(ctx);
        tvCall.setTextSize(12f);
        tvCall.setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant));
        if ("python".equals(tool.executorType)) {
            tvCall.setText(tool.functionName + ".run(**kwargs)");
        } else {
            tvCall.setText(tool.executorType + " → " + tool.executorMethod);
        }
        tvCall.setPadding(0, 0, 0, 4);
        root.addView(tvCall);

        // 参数
        if (tool.parametersSchema != null) {
            JSONObject props = tool.parametersSchema.optJSONObject("properties");
            if (props != null && props.length() > 0) {
                Iterator<String> kit = props.keys();
                while (kit.hasNext()) {
                    String key = kit.next();
                    JSONObject prop = props.optJSONObject(key);
                    if (prop == null) continue;
                    String type = prop.optString("type", "string");
                    String pDesc = prop.optString("description", "");
                    String defVal = prop.optString("default", "");

                    TextView label = new TextView(ctx);
                    label.setText(key + " (" + type + ")" + (pDesc.isEmpty() ? "" : ": " + pDesc));
                    label.setTextSize(12f);
                    label.setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant));
                    label.setPadding(0, 6, 0, 2);
                    root.addView(label);

                    EditText et = new TextInputEditText(ctx);
                    et.setText(defVal);
                    et.setTextSize(14f);
                    et.setPadding(10, 8, 10, 8);
                    et.setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurface));
                    et.setHintTextColor(themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant));
                    et.setBackgroundColor(themeColor(com.google.android.material.R.attr.colorSurfaceVariant));
                    et.setMaxLines(1);
                    root.addView(et);
                    fields.add(new ParamField(key, type, et));
                }
            }
        }

        // 执行按钮
        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, 12, 0, 8);

        btnExec = new MaterialButton(ctx);
        btnExec.setText("▶ 执行");
        btnExec.setOnClickListener(v -> doExecute());
        btnRow.addView(btnExec);

        root.addView(btnRow);

        // 结果区
        tvResult = new TextView(ctx);
        tvResult.setText("点击「执行」运行工具");
        tvResult.setTextSize(12f);
        tvResult.setTypeface(android.graphics.Typeface.MONOSPACE);
        tvResult.setPadding(12, 12, 12, 12);
        tvResult.setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurface));
        tvResult.setBackgroundColor(themeColor(com.google.android.material.R.attr.colorSurfaceVariant));
        tvResult.setTextIsSelectable(true);
        root.addView(tvResult);

        scroll.addView(root);

        new AlertDialog.Builder(ctx)
                .setTitle("🧪 " + tool.name)
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .show();
    }

    private void doExecute() {
        if (!"python".equals(tool.executorType)) {
            tvResult.setText("⚠️ 仅支持 Python 工具直接执行\n请到 AI 对话中测试 " + tool.executorType + " 类型工具");
            return;
        }

        btnExec.setEnabled(false);
        btnExec.setText("执行中...");
        tvResult.setText("⏳ 正在执行...");

        new Thread(() -> {
            String result = runPythonTool();
            handler.post(() -> {
                tvResult.setText(result != null ? result : "(无返回)");
                btnExec.setEnabled(true);
                btnExec.setText("▶ 执行");
            });
        }).start();
    }

    private String runPythonTool() {
        File resultFile = null;
        try {
            // 构建测试脚本
            StringBuilder code = new StringBuilder();
            code.append("import sys, json, os\n");

            // 确保 tools 目录在 path 中
            File toolsDir = getToolsDir();
            code.append("sys.path.insert(0, '").append(esc(new File(toolsDir, "py").getAbsolutePath())).append("')\n");
            code.append("sys.path.insert(0, '").append(esc(toolsDir.getAbsolutePath())).append("')\n");

            // 导入工具模块
            code.append("mod = __import__('").append(esc(tool.functionName)).append("')\n");
            code.append("func = getattr(mod, 'run', None)\n");
            code.append("if func is None:\n");
            code.append("    for attr in dir(mod):\n");
            code.append("        if callable(getattr(mod, attr)) and not attr.startswith('_'):\n");
            code.append("            func = getattr(mod, attr); break\n");
            code.append("if func is None:\n");
            code.append("    raise Exception('未找到可调用函数')\n");

            // 构建参数
            JSONObject args = new JSONObject();
            for (ParamField f : fields) {
                String val = f.editText.getText().toString().trim();
                if (!TextUtils.isEmpty(val)) {
                    if ("integer".equals(f.type)) args.put(f.name, Integer.parseInt(val));
                    else if ("boolean".equals(f.type)) args.put(f.name, Boolean.parseBoolean(val));
                    else args.put(f.name, val);
                }
            }

            // 结果输出到临时文件
            resultFile = new File(ctx.getCacheDir(), "_tool_test_result.txt");
            code.append("kwargs = json.loads('''").append(args.toString()).append("''')\n");
            code.append("result = str(func(**kwargs))\n");
            code.append("with open('").append(esc(resultFile.getAbsolutePath())).append("', 'w') as f:\n");
            code.append("    f.write(result)\n");

            // 写入临时脚本
            File scriptFile = new File(ctx.getCacheDir(), "_tool_test.py");
            try (FileWriter fw = new FileWriter(scriptFile)) {
                fw.write(code.toString());
                fw.flush();
            }

            // 执行
            ScriptRuntime scriptRuntime = ServiceRegistry.INSTANCE.get(ScriptRuntime.class);
            if (scriptRuntime == null) return "❌ ScriptRuntime 不可用";

            scriptRuntime.runScript(scriptFile.getAbsolutePath(), false);

            // 等待结果文件
            for (int i = 0; i < 30; i++) {
                Thread.sleep(200);
                if (resultFile.exists() && resultFile.length() > 0) break;
            }

            if (resultFile.exists()) {
                return AIToolsFragment.readFile(resultFile);
            }
            return "⏱️ 执行超时（6秒），请检查 AI Agent 是否运行";

        } catch (Exception e) {
            return "❌ " + e.getClass().getSimpleName() + ": " + e.getMessage();
        } finally {
            if (resultFile != null) resultFile.delete();
        }
    }

    private File getToolsDir() {
        File dir = AIToolsFragment.getUserToolsDir();
        if (dir == null) dir = new File(ctx.getFilesDir(), "ai_tools");
        return dir;
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("'", "\\'");
    }

    private int themeColor(int attr) {
        TypedValue value = new TypedValue();
        return ctx.getTheme().resolveAttribute(attr, value, true) ? value.data : 0xFF333333;
    }

    private static class ParamField {
        final String name, type;
        final EditText editText;
        ParamField(String n, String t, EditText e) { name = n; type = t; editText = e; }
    }
}
