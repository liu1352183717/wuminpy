package com.wumin.ai;


import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.net.URI;

/**
 * MCP Server 配置页面
 * <p>
 * 管理 MCP Server 的添加、删除、启用/禁用。
 * 配置存储在 ai_tools/mcp_servers.json 中。
 */
public class MCPConfigActivity extends com.wumin.core.ui.BaseHostActivity {

    private static final String CONFIG_FILE = "mcp_servers.json";

    private LinearLayout containerServers;
    private Button btnAdd, btnConnectAll, btnDisconnectAll;
    private JSONArray mServers = new JSONArray();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 动态构建布局
        ScrollView scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(themeColor("colorSurface", 0xFFFFFFFF));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(24), dp(24), dp(24));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("MCP Server 管理");
        tvTitle.setTextSize(20f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setTextColor(themeColor("colorOnSurface", 0xFF333333));
        tvTitle.setPadding(0, 0, 0, dp(12));
        root.addView(tvTitle);

        TextView tvDesc = new TextView(this);
        tvDesc.setText("MCP (Model Context Protocol) 允许 AI 连接外部工具服务器。\n"
                + "配置后 AI 可通过 mcp__<server>__<tool> 调用这些工具。\n\n"
                + "常用 MCP Server：\n"
                + "• @modelcontextprotocol/server-filesystem — 文件系统操作\n"
                + "• @modelcontextprotocol/server-github — GitHub API\n"
                + "• @modelcontextprotocol/server-memory — 知识图谱记忆\n\n"
                + "stdio 模式：通过命令行启动本地进程\n"
                + "sse 模式：连接远程 HTTP/SSE 服务");
        tvDesc.setTextSize(13f);
        tvDesc.setTextColor(themeColor("colorOnSurfaceVariant", 0xFF666666));
        tvDesc.setPadding(0, 0, 0, dp(20));
        root.addView(tvDesc);

        // Server 列表容器
        containerServers = new LinearLayout(this);
        containerServers.setOrientation(LinearLayout.VERTICAL);
        root.addView(containerServers);

        // 按钮行
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(20), 0, 0);

        btnAdd = createActionButton("+ 添加 Server");
        btnAdd.setText("+ 添加 Server");
        btnAdd.setOnClickListener(v -> showAddServerDialog());
        btnRow.addView(btnAdd);

        btnConnectAll = createActionButton("连接全部");
        btnConnectAll.setText("连接全部");
        btnConnectAll.setOnClickListener(v -> connectAll());
        btnRow.addView(btnConnectAll);

        btnDisconnectAll = createActionButton("断开全部");
        btnDisconnectAll.setText("断开全部");
        btnDisconnectAll.setOnClickListener(v -> disconnectAll());
        btnRow.addView(btnDisconnectAll);

        root.addView(btnRow);
        scrollView.addView(root);
        setContentView(scrollView);

        loadConfig();
        refreshServerList();
    }

    // ── 配置读写 ──────────────────────────────────────────────

    private File getConfigFile() {
        File toolsDir = new File(getFilesDir(), "ai_tools");
        if (!toolsDir.exists()) toolsDir.mkdirs();
        return new File(toolsDir, CONFIG_FILE);
    }

    private void loadConfig() {
        try {
            File file = getConfigFile();
            if (!file.exists()) {
                mServers = new JSONArray();
                return;
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new FileReader(file))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONObject config = new JSONObject(sb.toString());
            mServers = config.optJSONArray("servers");
            if (mServers == null) mServers = new JSONArray();
        } catch (Exception e) {
            mServers = new JSONArray();
        }
    }

    private void saveConfig() {
        try {
            JSONObject config = new JSONObject();
            config.put("servers", mServers);
            File file = getConfigFile();
            try (FileWriter fw = new FileWriter(file, false)) {
                fw.write(config.toString(2));
                fw.flush();
            }
        } catch (Exception e) {
            Toast.makeText(this, "保存失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    // ── UI 刷新 ───────────────────────────────────────────────

    private void refreshServerList() {
        containerServers.removeAllViews();

        if (mServers.length() == 0) {
            TextView tvEmpty = new TextView(this);
            tvEmpty.setText("暂无 MCP Server 配置\n点击「+ 添加 Server」开始");
            tvEmpty.setTextSize(14f);
            tvEmpty.setTextColor(themeColor("colorOnSurfaceVariant", 0xFF666666));
            tvEmpty.setGravity(android.view.Gravity.CENTER);
            tvEmpty.setBackground(makePanelBackground());
            tvEmpty.setPadding(dp(16), dp(24), dp(16), dp(24));
            containerServers.addView(tvEmpty);
            return;
        }

        for (int i = 0; i < mServers.length(); i++) {
            try {
                JSONObject srv = mServers.getJSONObject(i);
                addServerCard(srv, i);
            } catch (Exception ignored) {}
        }
    }

    private void addServerCard(JSONObject srv, int index) {
        String name = srv.optString("name", "unknown");
        String transport = srv.optString("transport", "stdio");
        boolean enabled = srv.optBoolean("enabled", true);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(makePanelBackground());
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cardParams.setMargins(0, 0, 0, dp(12));
        card.setLayoutParams(cardParams);

        // 标题行
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);

        CheckBox cbEnabled = new CheckBox(this);
        cbEnabled.setText(name + " (" + transport + ")");
        cbEnabled.setTextColor(themeColor("colorOnSurface", 0xFF333333));
        cbEnabled.setChecked(enabled);
        cbEnabled.setOnCheckedChangeListener((btn, checked) -> {
            try {
                srv.put("enabled", checked);
                saveConfig();
            } catch (Exception ignored) {}
        });
        LinearLayout.LayoutParams cbParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(cbEnabled, cbParams);

        Button btnEdit = createActionButton("编辑");
        btnEdit.setText("编辑");
        btnEdit.setTextSize(12f);
        btnEdit.setOnClickListener(v -> showServerDialog(index));
        header.addView(btnEdit);

        Button btnDelete = createActionButton("删除");
        btnDelete.setText("删除");
        btnDelete.setTextSize(12f);
        btnDelete.setOnClickListener(v -> {
            mServers.remove(index);
            saveConfig();
            refreshServerList();
        });
        header.addView(btnDelete);

        card.addView(header);

        // 详情
        String detail;
        if ("stdio".equals(transport)) {
            String cmd = srv.optString("command", "");
            JSONArray args = srv.optJSONArray("args");
            detail = "命令: " + cmd + (args != null ? " " + args.toString() : "");
        } else {
            detail = "URL: " + srv.optString("url", "");
        }
        TextView tvDetail = new TextView(this);
        tvDetail.setText(detail);
        tvDetail.setTextSize(11f);
        tvDetail.setTextColor(themeColor("colorOnSurfaceVariant", 0xFF666666));
        tvDetail.setPadding(dp(40), dp(5), 0, 0);
        card.addView(tvDetail);

        containerServers.addView(card);
    }

    // ── 添加 Server 对话框 ────────────────────────────────────

    private void showAddServerDialog() {
        showServerDialog(-1);
    }

    private void showServerDialog(int editIndex) {
        JSONObject editing = null;
        if (editIndex >= 0 && editIndex < mServers.length()) {
            editing = mServers.optJSONObject(editIndex);
        }
        final JSONObject editingServer = editing;
        final boolean initialEnabled = editingServer == null || editingServer.optBoolean("enabled", true);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(24), dp(12), dp(24), dp(12));

        TextInputEditText etName = new TextInputEditText(this);
        etName.setHint("Server 名称可选（如 remote-tools）");
        styleInput(etName);
        layout.addView(etName);

        // Transport 选择
        final String[] transports = {"stdio", "sse", "streamable-http"};
        final int[] selectedTransport = {"stdio".equals(editingServer != null ? editingServer.optString("transport", "sse") : "sse") ? 0 : 1};
        Button btnTransport = createActionButton("传输类型: sse (远程 IP/URL)");
        btnTransport.setText(mcpTransportText(selectedTransport[0], transports));
        layout.addView(btnTransport);

        TextInputEditText etCommand = new TextInputEditText(this);
        etCommand.setHint("命令 (stdio): npx / python / uvx");
        styleInput(etCommand);
        layout.addView(etCommand);

        TextInputEditText etArgs = new TextInputEditText(this);
        etArgs.setHint("参数 JSON (stdio): [\"-y\", \"@modelcontextprotocol/server-filesystem\", \"/sdcard\"]");
        styleInput(etArgs);
        layout.addView(etArgs);

        TextInputEditText etUrl = new TextInputEditText(this);
        etUrl.setHint("IP 或 URL (sse/http): 192.168.1.100");
        styleInput(etUrl);
        layout.addView(etUrl);

        if (editingServer != null) {
            etName.setText(editingServer.optString("name", ""));
            etCommand.setText(editingServer.optString("command", ""));
            JSONArray args = editingServer.optJSONArray("args");
            if (args != null) etArgs.setText(args.toString());
            etUrl.setText(editingServer.optString("url", ""));
        }

        btnTransport.setOnClickListener(v -> {
            selectedTransport[0] = (selectedTransport[0] + 1) % 3;
            btnTransport.setText(mcpTransportText(selectedTransport[0], transports));
            updateMcpDialogFields(selectedTransport[0], etCommand, etArgs, etUrl);
        });
        updateMcpDialogFields(selectedTransport[0], etCommand, etArgs, etUrl);

        new AlertDialog.Builder(this)
                .setTitle(editingServer == null ? "添加 MCP Server" : "编辑 MCP Server")
                .setView(layout)
                .setPositiveButton(editingServer == null ? "添加" : "保存", (d, w) -> {
                    String name = etName.getText().toString().trim();

                    try {
                        JSONObject srv = new JSONObject();
                        srv.put("transport", transports[selectedTransport[0]]);
                        srv.put("enabled", initialEnabled);

                        if (transports[selectedTransport[0]].equals("stdio")) {
                            if (name.isEmpty()) {
                                Toast.makeText(this, "stdio 需要填写名称", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            srv.put("name", name);
                            srv.put("command", etCommand.getText().toString().trim());
                            String argsStr = etArgs.getText().toString().trim();
                            if (!argsStr.isEmpty()) {
                                srv.put("args", new JSONArray(argsStr));
                            }
                        } else {
                            String url = normalizeMcpRemoteUrl(etUrl.getText().toString().trim(), transports[selectedTransport[0]]);
                            if (url.isEmpty()) {
                                Toast.makeText(this, "请填写 IP 或 URL", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            srv.put("name", name.isEmpty() ? makeMcpServerName(url) : name);
                            srv.put("url", url);
                        }

                        if (editIndex >= 0) {
                            mServers.put(editIndex, srv);
                        } else {
                            mServers.put(srv);
                        }
                        saveConfig();
                        refreshServerList();
                        Toast.makeText(this,
                                (editIndex >= 0 ? "已保存: " : "已添加: ") + srv.optString("name"),
                                Toast.LENGTH_SHORT).show();
                    } catch (Exception e) {
                        Toast.makeText(this, "参数错误: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ── 连接/断开操作 ─────────────────────────────────────────

    private void connectAll() {
        // 通知 AI Agent 连接所有 MCP Server
        Toast.makeText(this, "请在 AI 对话中使用 mcp_connect 工具连接", Toast.LENGTH_LONG).show();
    }

    private void disconnectAll() {
        Toast.makeText(this, "请在 AI 对话中使用 mcp_disconnect 工具断开", Toast.LENGTH_LONG).show();
    }

    private void updateMcpDialogFields(int transportIdx, View etCommand, View etArgs, View etUrl) {
        boolean stdio = transportIdx == 0;
        etCommand.setVisibility(stdio ? View.VISIBLE : View.GONE);
        etArgs.setVisibility(stdio ? View.VISIBLE : View.GONE);
        etUrl.setVisibility(stdio ? View.GONE : View.VISIBLE);
    }

    private String mcpTransportText(int transportIdx, String[] transports) {
        switch (transportIdx) {
            case 0: return "transports: stdio (local)";
            case 2: return "transports: streamable-http (remote)";
            default: return "transports: sse (remote)";
        }
    }
    private String normalizeMcpRemoteUrl(String input, String transport) {
        try {
            URI uri = URI.create(input);
            String scheme = uri.getScheme() == null ? "http" : uri.getScheme();
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return input;
            int port = uri.getPort() >= 0 ? uri.getPort() : 3000;
            String path = uri.getPath();
            if (path == null || path.isEmpty() || "/".equals(path)) path = "sse".equals(transport) ? "/sse" : "";
            String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
            return scheme + "://" + host + ":" + port + path + query;
        } catch (Exception ignored) {
            return input;
        }
    }

    private String makeMcpServerName(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (host != null && !host.isEmpty()) {
                return "remote-" + host.replaceAll("[^A-Za-z0-9]+", "-");
            }
        } catch (Exception ignored) {}
        return "remote-mcp";
    }

    private MaterialButton createActionButton(String text) {
        MaterialButton button = new MaterialButton(this);
        button.setText(text);
        button.setTextSize(12f);
        button.setAllCaps(false);
        button.setMinHeight(dp(40));
        button.setMinimumHeight(dp(40));
        button.setCornerRadius(dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(40));
        lp.setMargins(0, 0, dp(8), 0);
        button.setLayoutParams(lp);
        return button;
    }

    private void styleInput(TextInputEditText editText) {
        editText.setTextColor(themeColor("colorOnSurface", 0xFF333333));
        editText.setHintTextColor(themeColor("colorOnSurfaceVariant", 0xFF666666));
        editText.setBackground(makePanelBackground());
        editText.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(10));
        editText.setLayoutParams(lp);
    }

    private GradientDrawable makePanelBackground() {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(themeColor("colorSurfaceVariant", 0xFFF5F5F5));
        bg.setCornerRadius(dp(8));
        bg.setStroke(dp(1), themeColor("colorOutline", 0xFFE0E0E0));
        return bg;
    }

    private int themeColor(String attrName, int fallback) {
        int attr = getResources().getIdentifier(attrName, "attr", getPackageName());
        if (attr == 0) return fallback;
        TypedValue value = new TypedValue();
        return getTheme().resolveAttribute(attr, value, true) ? value.data : fallback;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics());
    }
}

