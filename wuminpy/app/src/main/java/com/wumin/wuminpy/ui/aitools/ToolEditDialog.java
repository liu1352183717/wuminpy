package com.wumin.wuminpy.ui.aitools;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.wumin.wuminpy.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

class ToolEditDialog {

    private final Context ctx;
    private final AIToolItem editingTool;
    private final Runnable onSaved;

    private EditText etName, etDescription, etExecMethod, etPythonCode;
    private Spinner spExecType;
    private LinearLayout paramsContainer, layoutExecMethod, layoutPythonCode;
    private TextView tvJavaHint;
    private final List<ParamRow> paramRows = new ArrayList<>();

    ToolEditDialog(Context ctx, AIToolItem editingTool, Runnable onSaved) {
        this.ctx = ctx;
        this.editingTool = editingTool;
        this.onSaved = onSaved;
    }

    void show() {
        View root = LayoutInflater.from(ctx).inflate(R.layout.dialog_tool_edit, null);
        etName = root.findViewById(R.id.et_tool_name);
        etDescription = root.findViewById(R.id.et_tool_desc);
        spExecType = root.findViewById(R.id.sp_exec_type);
        etExecMethod = root.findViewById(R.id.et_exec_method);
        layoutExecMethod = root.findViewById(R.id.layout_exec_method);
        layoutPythonCode = root.findViewById(R.id.layout_python_code);
        etPythonCode = root.findViewById(R.id.et_python_code);
        tvJavaHint = root.findViewById(R.id.tv_java_hint);
        paramsContainer = root.findViewById(R.id.params_container);
        Button btnAddParam = root.findViewById(R.id.btn_add_param);

        ArrayAdapter<String> execAdapter = new ArrayAdapter<>(ctx,
                com.wumin.core.ui.R.layout.view_theme_spinner_item,
                new String[]{"python", "java_bridge", "java_static"});
        execAdapter.setDropDownViewResource(com.wumin.core.ui.R.layout.view_theme_spinner_dropdown);
        spExecType.setAdapter(execAdapter);

        spExecType.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                boolean isPython = pos == 0;
                layoutPythonCode.setVisibility(isPython ? View.VISIBLE : View.GONE);
                layoutExecMethod.setVisibility(isPython ? View.GONE : View.VISIBLE);
                tvJavaHint.setVisibility(isPython ? View.GONE : View.VISIBLE);
                if (pos == 1) tvJavaHint.setText("💡 需在 AIAgentBridge.java 中添加 public static 方法");
                else if (pos == 2) tvJavaHint.setText("💡 需确保目标类在 classpath 中可用");
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });

        btnAddParam.setOnClickListener(v -> addParamRow(null, null, null, false));

        // ── 编辑模式 ──
        if (editingTool != null) {
            etName.setText(editingTool.functionName);
            etDescription.setText(editingTool.description);

            String type = editingTool.executorType;
            if ("java_bridge".equals(type)) spExecType.setSelection(1);
            else if ("java_static".equals(type)) spExecType.setSelection(2);
            else spExecType.setSelection(0);

            if (!"python".equals(type)) {
                etExecMethod.setText(editingTool.executorMethod);
            }

            if (editingTool.parametersSchema != null) {
                JSONObject props = editingTool.parametersSchema.optJSONObject("properties");
                JSONArray required = editingTool.parametersSchema.optJSONArray("required");
                if (props != null) {
                    Iterator<String> kit = props.keys();
                    while (kit.hasNext()) {
                        String key = kit.next();
                        JSONObject prop = props.optJSONObject(key);
                        if (prop == null) continue;
                        addParamRow(key, prop.optString("type", "string"),
                                prop.optString("description", ""),
                                isRequired(required, key));
                    }
                }
            }

            if ("python".equals(type)) {
                String code = loadPyCode(editingTool.functionName);
                if (code != null) etPythonCode.setText(code);
            }
        } else {
            addParamRow(null, null, null, false);
            spExecType.setSelection(0);
            // 预填骨架
            etPythonCode.setText(
                "# -*- coding: utf-8 -*-\n" +
                "def run(**kwargs):\n" +
                "    # 从 kwargs 获取参数\n" +
                "    return \"done\"\n");
        }

        AlertDialog dialog = new AlertDialog.Builder(ctx)
                .setTitle(editingTool != null ? "编辑工具 — " + editingTool.name : "创建 AI 工具")
                .setView(root)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> saveTool(dialog));
    }

    private boolean isRequired(JSONArray required, String key) {
        if (required == null) return false;
        for (int i = 0; i < required.length(); i++)
            if (key.equals(required.optString(i))) return true;
        return false;
    }

    private void addParamRow(String name, String type, String desc, boolean required) {
        View row = LayoutInflater.from(ctx).inflate(R.layout.item_tool_param, paramsContainer, false);
        EditText etParamName = row.findViewById(R.id.et_param_name);
        Spinner spType = row.findViewById(R.id.sp_param_type);
        CheckBox cbRequired = row.findViewById(R.id.cb_required);
        Button btnRemove = row.findViewById(R.id.btn_remove_param);
        EditText etParamDesc = row.findViewById(R.id.et_param_desc);

        ArrayAdapter<String> typeAdapter = new ArrayAdapter<>(ctx,
                com.wumin.core.ui.R.layout.view_theme_spinner_item,
                new String[]{"string", "integer", "boolean"});
        typeAdapter.setDropDownViewResource(com.wumin.core.ui.R.layout.view_theme_spinner_dropdown);
        spType.setAdapter(typeAdapter);

        etParamName.setText(name);
        if ("integer".equals(type)) spType.setSelection(1);
        else if ("boolean".equals(type)) spType.setSelection(2);
        else spType.setSelection(0);
        cbRequired.setChecked(required);
        etParamDesc.setText(desc);

        btnRemove.setOnClickListener(v -> {
            paramsContainer.removeView(row);
            paramRows.removeIf(r -> r.container == row);
        });
        paramsContainer.addView(row);
        paramRows.add(new ParamRow(row, etParamName, spType, etParamDesc, cbRequired));
    }

    private void saveTool(AlertDialog dialog) {
        String name = etName.getText().toString().trim();
        String desc = etDescription.getText().toString().trim();
        String execType = spExecType.getSelectedItem().toString();

        if (TextUtils.isEmpty(name)) {
            Toast.makeText(ctx, "工具名称不能为空", Toast.LENGTH_SHORT).show(); return;
        }
        if (TextUtils.isEmpty(desc)) {
            Toast.makeText(ctx, "描述不能为空", Toast.LENGTH_SHORT).show(); return;
        }

        try {
            JSONObject properties = new JSONObject();
            JSONArray required = new JSONArray();
            for (ParamRow row : paramRows) {
                String pName = row.nameEdit.getText().toString().trim();
                if (TextUtils.isEmpty(pName)) continue;
                JSONObject prop = new JSONObject();
                prop.put("type", row.typeSpinner.getSelectedItem().toString());
                prop.put("description", row.descEdit.getText().toString().trim());
                properties.put(pName, prop);
                if (row.requiredCheck.isChecked()) required.put(pName);
            }
            JSONObject paramsSchema = new JSONObject();
            paramsSchema.put("type", "object");
            paramsSchema.put("properties", properties);
            if (required.length() > 0) paramsSchema.put("required", required);

            JSONObject executor = new JSONObject();
            executor.put("type", execType);

            if ("python".equals(execType)) {
                // Python: module = 工具名, function = "run"
                executor.put("module", name);
                executor.put("function", "run");
            } else if ("java_bridge".equals(execType)) {
                String method = etExecMethod.getText().toString().trim();
                if (TextUtils.isEmpty(method)) {
                    Toast.makeText(ctx, "执行器方法不能为空", Toast.LENGTH_SHORT).show(); return;
                }
                executor.put("method", method);
                executor.put("args", new JSONArray());
            } else {
                String method = etExecMethod.getText().toString().trim();
                if (TextUtils.isEmpty(method)) {
                    Toast.makeText(ctx, "执行器方法不能为空", Toast.LENGTH_SHORT).show(); return;
                }
                String[] parts = method.split("\\.", 2);
                executor.put("class", parts[0]);
                executor.put("method", parts.length > 1 ? parts[1] : "");
                executor.put("args", new JSONArray());
            }

            JSONObject toolJson = new JSONObject();
            toolJson.put("name", name);
            toolJson.put("description", desc);
            toolJson.put("parameters", paramsSchema);
            toolJson.put("executor", executor);

            // 保存 JSON → ai_tools/{name}.json
            File toolsDir = getToolsDir();
            if (!toolsDir.isDirectory()) toolsDir.mkdirs();
            writeFile(new File(toolsDir, name + ".json"), toolJson.toString(2));

            String msg = "✅ 工具已保存: " + name;

            // 保存 Python 代码 → ai_tools/py/{name}.py
            if ("python".equals(execType)) {
                String code = etPythonCode.getText().toString().trim();
                if (code.isEmpty()) code = "def run(**kwargs):\n    return \"done\"\n";
                File pyDir = new File(toolsDir, "py");
                if (!pyDir.isDirectory()) pyDir.mkdirs();
                writeFile(new File(pyDir, name + ".py"), code);
                msg += "\n📄 代码: py/" + name + ".py";
            } else if ("java_bridge".equals(execType)) {
                msg += "\n💡 调用: AIAgentBridge." + etExecMethod.getText().toString().trim() + "()";
            }

            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show();
            dialog.dismiss();
            triggerReload();
            if (onSaved != null) onSaved.run();

        } catch (Exception e) {
            Toast.makeText(ctx, "保存失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private String loadPyCode(String toolName) {
        try {
            File pyDir = new File(getToolsDir(), "py");
            File pyFile = new File(pyDir, toolName + ".py");
            if (pyFile.exists()) return readFile(pyFile);
        } catch (Exception ignored) {}
        return null;
    }

    private File getToolsDir() {
        File dir = AIToolsFragment.getUserToolsDir();
        if (dir == null) dir = new File(ctx.getFilesDir(), "ai_tools");
        return dir;
    }

    private void triggerReload() {
        try {
            com.wumin.core.AIAgentRuntime runtime =
                    com.wumin.core.ServiceRegistry.INSTANCE.get(com.wumin.core.AIAgentRuntime.class);
            if (runtime != null && runtime.isAIAgentRunning())
                runtime.sendTaskToAI("reload_" + System.currentTimeMillis(), "/reload_tools", "[]");
        } catch (Exception ignored) {}
    }

    private static void writeFile(File f, String content) throws Exception {
        try (FileWriter fw = new FileWriter(f)) { fw.write(content); fw.flush(); }
    }

    private static String readFile(File f) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append("\n");
        }
        return sb.toString();
    }

    private static class ParamRow {
        final View container;
        final EditText nameEdit, descEdit;
        final Spinner typeSpinner;
        final CheckBox requiredCheck;
        ParamRow(View c, EditText n, Spinner t, EditText d, CheckBox r) {
            container = c; nameEdit = n; typeSpinner = t; descEdit = d; requiredCheck = r;
        }
    }
}
