package com.wumin.wuminpy.ui.aitools;

import android.app.Activity;
import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dialog for viewing / editing / creating a Skill (SKILL.md).
 *
 * Skills have YAML front matter:
 *   ---
 *   name: skill-name
 *   description: skill description
 *   version: 1.0
 *   ---
 *   # skill content (markdown body)
 */
class SkillEditDialog {

    private static final Pattern FRONT_MATTER_PATTERN =
            Pattern.compile("^---\\s*\\n(.*?)\\n---\\s*\\n", Pattern.DOTALL);

    /** Show a read-only view dialog for a skill. */
    static void view(Context ctx, SkillItem skill) {
        String raw = readFile(skill.filePath);
        String body = stripFrontMatter(raw);

        ScrollView sv = new ScrollView(ctx);
        TextView tv = new TextView(ctx);
        tv.setText(body);
        tv.setTextSize(13f);
        tv.setTextColor(themeColor(ctx, com.google.android.material.R.attr.colorOnSurface));
        tv.setPadding(40, 20, 40, 20);
        tv.setTextIsSelectable(true);
        sv.addView(tv);

        new AlertDialog.Builder(ctx)
                .setTitle("📖 " + skill.name)
                .setView(sv)
                .setPositiveButton("关闭", null)
                .show();
    }

    /** Show an edit dialog (for user skills). Save callback on success. */
    static void edit(Context ctx, SkillItem skill, Runnable onSaved) {
        String raw = readFile(skill.filePath);
        String[] parts = parseFrontMatter(raw);
        String yamlPart = parts[0];
        String bodyPart = parts[1];

        View content = buildEditView(ctx, skill.name, yamlPart, bodyPart, true,
                (newYaml, newBody, fileName) -> {
                    String newContent = "---\n" + newYaml + "\n---\n" + newBody;
                    if (writeFile(skill.filePath, newContent)) {
                        Toast.makeText(ctx, "技能已保存", Toast.LENGTH_SHORT).show();
                        if (onSaved != null) onSaved.run();
                    } else {
                        Toast.makeText(ctx, "保存失败", Toast.LENGTH_SHORT).show();
                    }
                });

        new AlertDialog.Builder(ctx)
                .setTitle("✏️ 编辑技能: " + skill.name)
                .setView(content)
                .setNegativeButton("取消", null)
                .show();
    }

    /** Show a create-new-skill dialog. */
    static void create(Context ctx, Runnable onSaved) {
        String defaultYaml = "name: my-skill\ndescription: 我的自定义技能\nversion: 1.0";
        String defaultBody = "# 技能内容\n\n请在这里编写技能指导内容（Markdown 格式）。\n";

        View content = buildEditView(ctx, null, defaultYaml, defaultBody, false,
                (newYaml, newBody, fileName) -> {
                    File skillsDir = getSkillsDir();
                    if (skillsDir == null) {
                        Toast.makeText(ctx, "技能目录不可用", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    // 从 yaml 中提取 name 作为目录名
                    String dirName = extractYamlValue(newYaml, "name", "my-skill");
                    File skillDir = new File(skillsDir, dirName);
                    if (!skillDir.exists()) skillDir.mkdirs();
                    File skillFile = new File(skillDir, "SKILL.md");
                    String newContent = "---\n" + newYaml + "\n---\n" + newBody;
                    if (writeFile(skillFile.getAbsolutePath(), newContent)) {
                        Toast.makeText(ctx, "技能已创建: " + dirName, Toast.LENGTH_SHORT).show();
                        if (onSaved != null) onSaved.run();
                    } else {
                        Toast.makeText(ctx, "创建失败", Toast.LENGTH_SHORT).show();
                    }
                });

        new AlertDialog.Builder(ctx)
                .setTitle("📝 新建技能")
                .setView(content)
                .setNegativeButton("取消", null)
                .show();
    }

    // ── Internal helpers ──────────────────────────────────────

    private interface SaveCallback {
        void onSave(String yaml, String body, String fileName);
    }

    private static View buildEditView(Context ctx, String skillName,
                                       String yamlContent, String bodyContent,
                                       boolean isEdit, SaveCallback callback) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(20, 10, 20, 10);

        // YAML front matter editor
        TextView yamlLabel = new TextView(ctx);
        yamlLabel.setText("YAML 元数据 (name / description / version):");
        yamlLabel.setTextSize(11f);
        yamlLabel.setTextColor(themeColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant));
        root.addView(yamlLabel);

        EditText etYaml = new TextInputEditText(ctx);
        etYaml.setText(yamlContent);
        etYaml.setTextSize(12f);
        etYaml.setMinLines(4);
        etYaml.setMaxLines(6);
        etYaml.setTextColor(themeColor(ctx, com.google.android.material.R.attr.colorOnSurface));
        etYaml.setBackgroundColor(themeColor(ctx, com.google.android.material.R.attr.colorSurfaceVariant));
        etYaml.setPadding(16, 8, 16, 8);
        LinearLayout.LayoutParams yamlParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        yamlParams.setMargins(0, 4, 0, 12);
        etYaml.setLayoutParams(yamlParams);
        root.addView(etYaml);

        // Body editor
        TextView bodyLabel = new TextView(ctx);
        bodyLabel.setText("技能内容 (Markdown):");
        bodyLabel.setTextSize(11f);
        bodyLabel.setTextColor(themeColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant));
        root.addView(bodyLabel);

        EditText etBody = new TextInputEditText(ctx);
        etBody.setText(bodyContent);
        etBody.setTextSize(12f);
        etBody.setMinLines(8);
        etBody.setMaxLines(16);
        etBody.setHorizontallyScrolling(false);
        etBody.setTextColor(themeColor(ctx, com.google.android.material.R.attr.colorOnSurface));
        etBody.setBackgroundColor(themeColor(ctx, com.google.android.material.R.attr.colorSurfaceVariant));
        etBody.setPadding(16, 8, 16, 8);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        bodyParams.setMargins(0, 4, 0, 8);
        etBody.setLayoutParams(bodyParams);
        root.addView(etBody);

        // Wrap in ScrollView
        ScrollView sv = new ScrollView(ctx);
        sv.addView(root);

        // Save button
        LinearLayout buttonBar = new LinearLayout(ctx);
        buttonBar.setOrientation(LinearLayout.HORIZONTAL);
        buttonBar.setPadding(0, 8, 0, 0);

        android.widget.Button btnSave = new MaterialButton(ctx);
        btnSave.setText(isEdit ? "保存修改" : "创建技能");
        btnSave.setOnClickListener(v -> {
            String yaml = etYaml.getText().toString().trim();
            String body = etBody.getText().toString();
            if (yaml.isEmpty() || body.isEmpty()) {
                Toast.makeText(ctx, "YAML 和正文不能为空", Toast.LENGTH_SHORT).show();
                return;
            }
            callback.onSave(yaml, body, "");
        });

        buttonBar.addView(btnSave);
        root.addView(buttonBar);

        return sv;
    }

    private static int themeColor(Context ctx, int attr) {
        TypedValue value = new TypedValue();
        return ctx.getTheme().resolveAttribute(attr, value, true) ? value.data : 0xFF333333;
    }

    /** Read file content. */
    private static String readFile(String path) {
        try {
            java.io.File f = new java.io.File(path);
            if (!f.exists()) return "---\nname: unknown\ndescription: \nversion: 1.0\n---\n";
            StringBuilder sb = new StringBuilder();
            java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(f));
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append("\n");
            br.close();
            return sb.toString().trim();
        } catch (IOException e) {
            return "---\nname: unknown\ndescription: \nversion: 1.0\n---\n";
        }
    }

    /** Write content to file. */
    private static boolean writeFile(String path, String content) {
        try {
            java.io.File f = new java.io.File(path);
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            FileWriter fw = new FileWriter(f, false);
            fw.write(content);
            fw.flush();
            fw.close();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Parse a SKILL.md content into [yamlPart, bodyPart]. */
    static String[] parseFrontMatter(String content) {
        Matcher m = FRONT_MATTER_PATTERN.matcher(content);
        if (m.find()) {
            return new String[]{m.group(1).trim(), content.substring(m.end()).trim()};
        }
        return new String[]{"name: unknown\ndescription: \nversion: 1.0", content};
    }

    /** Strip YAML front matter, return body only. */
    static String stripFrontMatter(String content) {
        Matcher m = FRONT_MATTER_PATTERN.matcher(content);
        if (m.find()) {
            return content.substring(m.end()).trim();
        }
        return content;
    }

    /** Extract a value from YAML text (simple key: value parser). */
    static String extractYamlValue(String yaml, String key, String defaultValue) {
        Pattern p = Pattern.compile("^" + key + ":\\s*(.+)$", Pattern.MULTILINE);
        Matcher m = p.matcher(yaml);
        if (m.find()) {
            return m.group(1).trim().replaceAll("[^a-zA-Z0-9_\\-./]", "_");
        }
        return defaultValue;
    }

    /** Get the writable skills directory. */
    static File getSkillsDir() {
        try {
            java.io.File filesDir = new java.io.File(
                    android.os.Environment.getDataDirectory(),
                    "data/com.wumin.wuminpy/files/skills");
            if (!filesDir.exists()) filesDir.mkdirs();
            return filesDir;
        } catch (Exception ignored) {}
        return null;
    }
}
