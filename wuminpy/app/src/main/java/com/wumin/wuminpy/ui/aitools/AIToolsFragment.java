package com.wumin.wuminpy.ui.aitools;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.wumin.core.AIAgentRuntime;
import com.wumin.core.ServiceRegistry;
import com.wumin.wuminpy.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class AIToolsFragment extends Fragment {

    private RecyclerView recyclerView;
    private ToolAdapter adapter;
    private SharedPreferences prefs;
    private EditText etSearch;
    private String currentFilter = "";
    private List<Object> allItems = new ArrayList<>(); // 未过滤的全量数据

    // 空态（设计规范 §3.7）：搜索无结果与一条都没有，文案不同
    private View emptyView;
    private TextView emptyTitle;
    private TextView emptyDesc;

    // 内置技能 ID 列表（assets/skills/ 中预置的，不可删除）
    static final Set<String> BUILTIN_SKILL_IDS = new HashSet<>(Arrays.asList(
            "android_developer/android_bridge",
            "android_developer/dynamic_tools",
            "android_developer/master",
            "android_developer/phone_automation",
            "android_developer/script_management",
            "android_developer/troubleshooting",
            "android_developer/ui_subclass"
    ));

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_ai_tools_list, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());
        etSearch = view.findViewById(R.id.et_search);

        recyclerView = view.findViewById(R.id.recycler_tools);
        recyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));

        adapter = new ToolAdapter(prefs, this);
        recyclerView.setAdapter(adapter);

        emptyView = view.findViewById(R.id.empty_view);
        emptyTitle = view.findViewById(R.id.empty_title);
        emptyDesc = view.findViewById(R.id.empty_desc);

        // 搜索过滤
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {
                currentFilter = s.toString().trim().toLowerCase(Locale.ROOT);
                refreshList();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        view.findViewById(R.id.fab_create_tool).setOnClickListener(v -> {
            new AlertDialog.Builder(requireContext())
                    .setTitle("新建")
                    .setItems(new String[]{"🔧 新建工具", "📖 新建技能"}, (d, w) -> {
                        if (w == 0) {
                            showCreateToolDialog();
                        } else {
                            SkillEditDialog.create(requireContext(), this::refreshList);
                        }
                    })
                    .show();
        });

        refreshList();
    }

    // ── 数据构建 ──────────────────────────────────────────────

    private void refreshList() {
        allItems.clear();
        allItems.addAll(ToolCatalog.builtin());
        allItems.addAll(ToolCatalog.user());
        allItems.addAll(ToolCatalog.skills());
        List<Object> shown = ToolCatalog.filter(allItems, currentFilter);
        adapter.setItems(shown);
        showEmptyStateIfNeeded(shown.isEmpty());
    }

    /**
     * 列表为空时显示空态（设计规范 §3.7）。
     *
     * <p>两种空的原因文案不同：带关键词说明是「没搜到」，空关键词说明是「一条都没有」。
     * 混成一句"暂无数据"会让用户以为是功能坏了，而不是自己输入的词没匹配上。
     */
    private void showEmptyStateIfNeeded(boolean empty) {
        if (emptyView == null) return;
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (!empty) return;
        boolean searching = !currentFilter.isEmpty();
        emptyTitle.setText(searching ? R.string.empty_search_title : R.string.empty_tools_title);
        emptyDesc.setText(searching ? R.string.empty_search_desc : R.string.empty_tools_desc);
    }

    /** 内置工具：按分类分组，每组一个 category header + N 个 tool */
    // ── 工具操作 ──────────────────────────────────────────────

    private void showCreateToolDialog() {
        new ToolEditDialog(requireContext(), null, this::refreshList).show();
    }

    void editTool(AIToolItem tool) {
        new ToolEditDialog(requireContext(), tool, this::refreshList).show();
    }

    void testTool(AIToolItem tool) {
        new ToolTestDialog(requireContext(), tool).show();
    }

    void deleteTool(AIToolItem tool) {
        Context ctx = getContext();
        if (ctx == null) return;
        new AlertDialog.Builder(ctx)
                .setTitle("删除工具")
                .setMessage("确定要删除「" + tool.name + "」吗？\n此操作不可撤销。")
                .setPositiveButton("删除", (d, w) -> {
                    if (tool.filePath != null) {
                        new File(tool.filePath).delete();
                        // 同时删除关联的 Python 文件
                        File pyFile = new File(tool.filePath).getParentFile();
                        if (pyFile != null) {
                            File py = new File(new File(pyFile, "py"), tool.functionName + ".py");
                            if (py.exists()) py.delete();
                        }
                        triggerToolReload();
                        refreshList();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void deleteSkill(SkillItem skill) {
        Context ctx = getContext();
        if (ctx == null || skill.isBuiltin) return;
        new AlertDialog.Builder(ctx)
                .setTitle("删除技能")
                .setMessage("确定要删除技能「" + skill.name + "」吗？\n此操作不可撤销。")
                .setPositiveButton("删除", (d, w) -> {
                    File skillFile = new File(skill.filePath);
                    if (skillFile.exists()) {
                        // 删除 SKILL.md 及其所在目录
                        File parentDir = skillFile.getParentFile();
                        skillFile.delete();
                        if (parentDir != null && parentDir.isDirectory()) {
                            // 只在目录为空时删除
                            String[] remaining = parentDir.list();
                            if (remaining == null || remaining.length == 0) {
                                parentDir.delete();
                            }
                        }
                    }
                    triggerToolReload();
                    refreshList();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void triggerToolReload() {
        try {
            AIAgentRuntime runtime = ServiceRegistry.INSTANCE.get(AIAgentRuntime.class);
            if (runtime != null && runtime.isAIAgentRunning()) {
                runtime.sendTaskToAI("reload_" + System.currentTimeMillis(),
                        "/reload_tools", "[]");
            }
        } catch (Exception ignored) {}
    }

    // ── 工具方法 ──────────────────────────────────────────────

    static File getUserToolsDir() {
        try {
            java.io.File filesDir = new java.io.File(
                    android.os.Environment.getDataDirectory(),
                    "data/com.wumin.wuminpy/files/ai_tools");
            if (filesDir.isDirectory()) return filesDir;
        } catch (Exception ignored) {}
        // fallback: try to get from context
        return null;
    }

    static String readFile(File file) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (FileReader fr = new FileReader(file);
             java.io.BufferedReader br = new java.io.BufferedReader(fr)) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append("\n");
        }
        return sb.toString().trim();
    }

    // ── 数据容器 ──────────────────────────────────────────────

    static class CategoryHeader {
        final String title;
        final String source; // "builtin" or "user"
        CategoryHeader(String title, String source) {
            this.title = title;
            this.source = source;
        }
    }

    // ── Adapter ──────────────────────────────────────────────

    static class ToolAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        private static final int TYPE_CATEGORY  = 0;
        private static final int TYPE_BUILTIN   = 1;
        private static final int TYPE_USER      = 2;
        private static final int TYPE_SKILL     = 3;

        private final SharedPreferences prefs;
        private final AIToolsFragment fragment;
        private List<Object> items = new ArrayList<>();

        ToolAdapter(SharedPreferences prefs, AIToolsFragment fragment) {
            this.prefs = prefs;
            this.fragment = fragment;
        }

        // 搜索/增删后整表替换，行类型与分组头都会变化，逐项 diff 收益有限
        @SuppressLint("NotifyDataSetChanged")
        void setItems(List<Object> items) {
            this.items = items;
            notifyDataSetChanged();
        }

        @Override
        public int getItemViewType(int position) {
            Object obj = items.get(position);
            if (obj instanceof CategoryHeader) return TYPE_CATEGORY;
            if (obj instanceof SkillItem) return TYPE_SKILL;
            if (obj instanceof AIToolItem) {
                return "user".equals(((AIToolItem) obj).source) ? TYPE_USER : TYPE_BUILTIN;
            }
            return TYPE_BUILTIN;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == TYPE_CATEGORY) {
                return new CategoryHolder(inflater.inflate(
                        R.layout.item_ai_tool_category, parent, false));
            } else if (viewType == TYPE_SKILL) {
                return new SkillHolder(inflater.inflate(
                        R.layout.item_ai_skill, parent, false));
            } else if (viewType == TYPE_USER) {
                return new UserToolHolder(inflater.inflate(
                        R.layout.item_ai_tool_user, parent, false));
            } else {
                return new BuiltinToolHolder(inflater.inflate(
                        R.layout.item_ai_tool, parent, false));
            }
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            Object obj = items.get(position);
            if (holder instanceof CategoryHolder && obj instanceof CategoryHeader) {
                ((CategoryHolder) holder).bind((CategoryHeader) obj);
            } else if (holder instanceof SkillHolder && obj instanceof SkillItem) {
                ((SkillHolder) holder).bind((SkillItem) obj, fragment);
            } else if (holder instanceof BuiltinToolHolder && obj instanceof AIToolItem) {
                ((BuiltinToolHolder) holder).bind((AIToolItem) obj, prefs);
            } else if (holder instanceof UserToolHolder && obj instanceof AIToolItem) {
                ((UserToolHolder) holder).bind((AIToolItem) obj, fragment);
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        // ── ViewHolders ──────────────────────────────────────

        static class CategoryHolder extends RecyclerView.ViewHolder {
            TextView title;
            CategoryHolder(View v) {
                super(v);
                title = v.findViewById(R.id.tv_category);
            }
            void bind(CategoryHeader header) {
                title.setText(header.title);
            }
        }

        static class BuiltinToolHolder extends RecyclerView.ViewHolder {
            ImageView icon;
            TextView name, desc, funcName;
            androidx.appcompat.widget.SwitchCompat toggle;

            BuiltinToolHolder(View v) {
                super(v);
                icon = v.findViewById(R.id.iv_tool_icon);
                name = v.findViewById(R.id.tv_tool_name);
                desc = v.findViewById(R.id.tv_tool_desc);
                funcName = v.findViewById(R.id.tv_func_name);
                toggle = v.findViewById(R.id.switch_tool);
            }

            void bind(AIToolItem tool, SharedPreferences prefs) {
                icon.setImageResource(tool.iconRes);
                name.setText(tool.name);
                desc.setText(tool.description);
                funcName.setText(tool.functionName);

                boolean isAlways = "__always__".equals(tool.key);
                toggle.setVisibility(isAlways ? View.GONE : View.VISIBLE);
                if (!isAlways) {
                    toggle.setOnCheckedChangeListener(null);
                    toggle.setChecked(prefs.getBoolean(tool.key, true));
                    toggle.setOnCheckedChangeListener((btn, checked) -> {
                        prefs.edit().putBoolean(tool.key, checked).apply();
                        if (checked) triggerReload();
                    });
                }
            }

            private void triggerReload() {
                try {
                    AIAgentRuntime runtime = ServiceRegistry.INSTANCE.get(AIAgentRuntime.class);
                    if (runtime != null && runtime.isAIAgentRunning()) {
                        runtime.sendTaskToAI("reload_" + System.currentTimeMillis(),
                                "/reload_tools", "[]");
                    }
                } catch (Exception ignored) {}
            }
        }

        static class UserToolHolder extends RecyclerView.ViewHolder {
            TextView name, desc, meta;
            View btnEdit, btnTest, btnDelete;

            UserToolHolder(View v) {
                super(v);
                name = v.findViewById(R.id.tv_tool_name);
                desc = v.findViewById(R.id.tv_tool_desc);
                meta = v.findViewById(R.id.tv_tool_meta);
                btnEdit = v.findViewById(R.id.btn_edit_tool);
                btnTest = v.findViewById(R.id.btn_test_tool);
                btnDelete = v.findViewById(R.id.btn_delete_tool);
            }

            void bind(AIToolItem tool, AIToolsFragment fragment) {
                name.setText(tool.name);
                desc.setText(tool.description);
                meta.setText(tool.executorType + "  →  " + tool.executorMethod);

                btnEdit.setOnClickListener(v -> {
                    if (fragment != null) fragment.editTool(tool);
                });
                btnTest.setOnClickListener(v -> {
                    if (fragment != null) fragment.testTool(tool);
                });
                btnDelete.setOnClickListener(v -> {
                    if (fragment != null) fragment.deleteTool(tool);
                });
            }
        }

        static class SkillHolder extends RecyclerView.ViewHolder {
            TextView name, desc, meta, badge;
            View btnView, btnEdit, btnDelete;

            SkillHolder(View v) {
                super(v);
                name = v.findViewById(R.id.tv_skill_name);
                desc = v.findViewById(R.id.tv_skill_desc);
                meta = v.findViewById(R.id.tv_skill_meta);
                badge = v.findViewById(R.id.tv_skill_badge);
                btnView = v.findViewById(R.id.btn_view_skill);
                btnEdit = v.findViewById(R.id.btn_edit_skill);
                btnDelete = v.findViewById(R.id.btn_delete_skill);
            }

            void bind(SkillItem skill, AIToolsFragment fragment) {
                name.setText(skill.name);
                desc.setText(skill.description.isEmpty() ? "(无描述)" : skill.description);

                // 元信息
                StringBuilder metaStr = new StringBuilder();
                metaStr.append(skill.isBuiltin ? "📦 内置" : "📝 用户");
                metaStr.append("  |  ");
                metaStr.append(skill.id);
                if (!skill.version.isEmpty()) metaStr.append("  v").append(skill.version);
                meta.setText(metaStr.toString());

                // Badge：分类标签（内置/自定义）不是「状态」，按设计规范统一走中性色。
                // 改造前内置=蓝灰、自定义=绿，绿色在这里没有语义依据，且两者都是
                // 硬编码色值、不跟深色模式。分类信息由文字本身表达即可。
                badge.setVisibility(View.VISIBLE);
                badge.setText(skill.isBuiltin ? "内置" : "自定义");

                // View: 查看全文
                btnView.setOnClickListener(v -> SkillEditDialog.view(
                        fragment.requireContext(), skill));

                // Edit: 内置不可编辑
                if (skill.isBuiltin) {
                    btnEdit.setVisibility(View.GONE);
                    btnDelete.setVisibility(View.GONE);
                } else {
                    btnEdit.setVisibility(View.VISIBLE);
                    btnDelete.setVisibility(View.VISIBLE);
                    btnEdit.setOnClickListener(v -> SkillEditDialog.edit(
                            fragment.requireContext(), skill, fragment::refreshList));
                    btnDelete.setOnClickListener(v -> fragment.deleteSkill(skill));
                }
            }
        }
    }
}
