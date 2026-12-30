package com.wumin.wuminpy.ui.aitools;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.wumin.automation.tool.AgentServer;
import com.wumin.automation.tool.McpKeepAliveService;
import com.wumin.logger.AppLog;
import com.wumin.wuminpy.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.net.URI;

/**
 * 「AI工具 → MCP」子页：本机 MCP 服务（给外部 AI 用）与外部 MCP Server
 * （App 内 AI 去连）配置。原来分别位于「更多设置」和「AI配置」。
 */
public class McpFragment extends Fragment {

    private static final String TAG = "McpFragment";

    private MaterialSwitch swMcpServer;
    private MaterialSwitch swMcpLan;
    private MaterialSwitch swMcpAgentDebug;
    private TextView tvMcpInfo;
    private LinearLayout containerMcpServers;
    private TextView tvMcpEmpty;
    private JSONArray mcpServers = new JSONArray();

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_mcp, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        swMcpServer = view.findViewById(R.id.sw_mcp_server);
        swMcpLan = view.findViewById(R.id.sw_mcp_lan);
        swMcpAgentDebug = view.findViewById(R.id.sw_mcp_agent_debug);
        tvMcpInfo = view.findViewById(R.id.tv_mcp_info);
        containerMcpServers = view.findViewById(R.id.container_mcp_servers);
        tvMcpEmpty = view.findViewById(R.id.tv_mcp_empty);

        swMcpServer.setChecked(AgentServer.isRunning());
        swMcpLan.setChecked(AgentServer.isLanEnabled(requireContext()));
        swMcpAgentDebug.setChecked(AgentServer.isAgentDebugEnabled(requireContext()));
        swMcpServer.setOnCheckedChangeListener((buttonView, isChecked) -> {
            Context app = requireContext().getApplicationContext();
            AgentServer.setEnabled(app, isChecked);
            if (isChecked) {
                AgentServer.start(app);
                McpKeepAliveService.start(app);
                com.wumin.wuminpy.keepalive.McpWatchdogService.start(app);
            } else {
                AgentServer.stopServer();
                McpKeepAliveService.stop(app);
                com.wumin.wuminpy.keepalive.McpWatchdogService.stop(app);
            }
            updateMcpViews();
        });
        swMcpLan.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!isAdded()) return;
            AgentServer.setLan(requireContext(), isChecked);
            updateMcpViews();
        });
        swMcpAgentDebug.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!isAdded()) return;
            AgentServer.setAgentDebugEnabled(
                    requireContext().getApplicationContext(), isChecked);
            updateMcpViews();
        });
        view.findViewById(R.id.btn_mcp_token).setOnClickListener(v -> copyToken());
        view.findViewById(R.id.btn_mcp_add).setOnClickListener(v -> showMcpServerDialog(-1));

        loadMcpConfig();
        refreshMcpList();
        updateMcpViews();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (swMcpServer != null) updateMcpViews();
    }

    private void updateMcpViews() {
        if (swMcpServer == null || tvMcpInfo == null) return;
        boolean running = AgentServer.isRunning();
        boolean lan = AgentServer.isLanEnabled(requireContext());
        boolean agentDebug = AgentServer.isAgentDebugEnabled(requireContext());
        swMcpServer.setChecked(running);
        swMcpLan.setEnabled(running);
        swMcpLan.setChecked(running && lan);
        if (swMcpAgentDebug != null) {
            swMcpAgentDebug.setEnabled(running);
            if (swMcpAgentDebug.isChecked() != agentDebug) {
                swMcpAgentDebug.setChecked(agentDebug);
            }
        }
        if (!running) {
            tvMcpInfo.setText("服务未启动");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("本机: http://127.0.0.1:8099/mcp");
        if (lan) {
            for (String ip : AgentServer.localIpsPublic()) {
                sb.append("\n局域网: http://").append(ip).append(":8099/mcp");
            }
            if (sb.indexOf("局域网") < 0) {
                sb.append("\n局域网: 未获取到 IP");
            }
        } else {
            sb.append("\n局域网: 未开启");
        }
        sb.append("\nToken: ").append(AgentServer.currentToken());
        sb.append("\n代理调试工具: ").append(agentDebug ? "已启用" : "已关闭");
        tvMcpInfo.setText(sb.toString());
    }

    private void copyToken() {
        String token = AgentServer.currentToken();
        if (token == null || token.isEmpty()) {
            Toast.makeText(requireContext(), "服务未启动", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager cm = (ClipboardManager) requireContext()
                .getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("mcp-token", token));
        Toast.makeText(requireContext(), "Token 已复制", Toast.LENGTH_SHORT).show();
    }

    // ── 外部 MCP Server ─────────────────────────────────────

    private File getMcpConfigFile() {
        File toolsDir = new File(requireContext().getFilesDir(), "ai_tools");
        if (!toolsDir.exists()) toolsDir.mkdirs();
        return new File(toolsDir, "mcp_servers.json");
    }

    private void loadMcpConfig() {
        try {
            File file = getMcpConfigFile();
            if (!file.exists()) {
                mcpServers = new JSONArray();
                return;
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new FileReader(file))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONObject cfg = new JSONObject(sb.toString());
            mcpServers = cfg.optJSONArray("servers");
            if (mcpServers == null) mcpServers = new JSONArray();
        } catch (Exception e) {
            AppLog.w(TAG, "读取 MCP Server 配置失败", e);
            mcpServers = new JSONArray();
        }
    }

    private void saveMcpConfig() {
        try {
            JSONObject cfg = new JSONObject();
            cfg.put("servers", mcpServers);
            File file = getMcpConfigFile();
            try (FileWriter fw = new FileWriter(file, false)) {
                fw.write(cfg.toString(2));
                fw.flush();
            }
        } catch (Exception e) {
            AppLog.w(TAG, "保存 MCP Server 配置失败", e);
        }
    }

    private void refreshMcpList() {
        if (containerMcpServers == null) return;
        containerMcpServers.removeAllViews();
        boolean empty = mcpServers.length() == 0;
        if (tvMcpEmpty != null) tvMcpEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) return;
        for (int i = 0; i < mcpServers.length(); i++) {
            try {
                addMcpCard(mcpServers.getJSONObject(i), i);
            } catch (Exception e) {
                AppLog.w(TAG, "渲染 MCP Server 失败", e);
            }
        }
    }

    private void addMcpCard(JSONObject srv, int index) {
        String name = srv.optString("name", "?");
        String transport = srv.optString("transport", "stdio");

        View card = LayoutInflater.from(requireContext())
                .inflate(R.layout.item_mcp_server, containerMcpServers, false);
        MaterialCheckBox cb = card.findViewById(R.id.cb_mcp_enabled);
        cb.setText(name + " (" + transport + ")");
        cb.setChecked(srv.optBoolean("enabled", true));
        cb.setOnCheckedChangeListener((btn, checked) -> {
            try {
                srv.put("enabled", checked);
                saveMcpConfig();
            } catch (Exception e) {
                AppLog.w(TAG, "更新 MCP Server 启用状态失败", e);
            }
        });

        MaterialButton edit = card.findViewById(R.id.btn_mcp_edit);
        edit.setOnClickListener(v -> showMcpServerDialog(index));
        MaterialButton delete = card.findViewById(R.id.btn_mcp_delete);
        delete.setOnClickListener(v -> {
            mcpServers.remove(index);
            saveMcpConfig();
            refreshMcpList();
        });
        containerMcpServers.addView(card);
    }

    private void showMcpServerDialog(int editIndex) {
        if (!isAdded()) return;
        JSONObject editing = null;
        if (editIndex >= 0 && editIndex < mcpServers.length()) {
            editing = mcpServers.optJSONObject(editIndex);
        }
        final JSONObject editingServer = editing;
        final boolean initialEnabled = editingServer == null || editingServer.optBoolean("enabled", true);

        Context ctx = requireContext();
        LinearLayout layout = new LinearLayout(ctx);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad / 2, pad, 0);

        TextInputEditText etName = new TextInputEditText(ctx);
        etName.setHint("名称可选，如 remote-tools");
        layout.addView(etName);

        final String transportEditing = editingServer != null
                ? editingServer.optString("transport", "sse") : "sse";
        final int[] transportIdx = {"streamable-http".equals(transportEditing) ? 2
                : ("stdio".equals(transportEditing) ? 0 : 1)};
        final String[] transports = {"stdio", "sse", "streamable-http"};
        MaterialButton btnTrans = new MaterialButton(ctx);
        btnTrans.setAllCaps(false);
        btnTrans.setText(mcpTransportText(transportIdx[0], transports));
        layout.addView(btnTrans);

        TextInputEditText etCmd = new TextInputEditText(ctx);
        etCmd.setHint("命令 (stdio): npx / uvx / python");
        layout.addView(etCmd);

        TextInputEditText etArgs = new TextInputEditText(ctx);
        etArgs.setHint("参数 JSON: [\"-y\",\"@modelcontextprotocol/server-filesystem\",\"/sdcard\"]");
        layout.addView(etArgs);

        TextInputEditText etUrl = new TextInputEditText(ctx);
        etUrl.setHint("IP 或 URL: 192.168.1.100");
        layout.addView(etUrl);

        if (editingServer != null) {
            etName.setText(editingServer.optString("name", ""));
            etCmd.setText(editingServer.optString("command", ""));
            JSONArray args = editingServer.optJSONArray("args");
            if (args != null) etArgs.setText(args.toString());
            etUrl.setText(editingServer.optString("url", ""));
        }

        btnTrans.setOnClickListener(v -> {
            transportIdx[0] = (transportIdx[0] + 1) % 3;
            btnTrans.setText(mcpTransportText(transportIdx[0], transports));
            updateMcpDialogFields(transportIdx[0], etCmd, etArgs, etUrl);
        });
        updateMcpDialogFields(transportIdx[0], etCmd, etArgs, etUrl);

        new AlertDialog.Builder(ctx)
                .setTitle(editingServer == null ? "添加 MCP Server" : "编辑 MCP Server")
                .setView(layout)
                .setPositiveButton(editingServer == null ? "添加" : "保存", (d, w) -> {
                    String name = etName.getText().toString().trim();
                    try {
                        JSONObject srv = new JSONObject();
                        srv.put("transport", transports[transportIdx[0]]);
                        srv.put("enabled", initialEnabled);
                        if (transports[transportIdx[0]].equals("stdio")) {
                            if (name.isEmpty()) {
                                Toast.makeText(ctx, "stdio 需要填写名称", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            srv.put("name", name);
                            srv.put("command", etCmd.getText().toString().trim());
                            String a = etArgs.getText().toString().trim();
                            if (!a.isEmpty()) srv.put("args", new JSONArray(a));
                        } else {
                            String url = normalizeMcpRemoteUrl(
                                    etUrl.getText().toString().trim(),
                                    transports[transportIdx[0]]);
                            if (url.isEmpty()) {
                                Toast.makeText(ctx, "请填写 IP 或 URL", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            srv.put("name", name.isEmpty() ? makeMcpServerName(url) : name);
                            srv.put("url", url);
                        }
                        if (editIndex >= 0) {
                            mcpServers.put(editIndex, srv);
                        } else {
                            mcpServers.put(srv);
                        }
                        saveMcpConfig();
                        refreshMcpList();
                    } catch (Exception ex) {
                        AppLog.w(TAG, "保存 MCP Server 失败", ex);
                        Toast.makeText(ctx, "保存失败：" + ex.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void updateMcpDialogFields(int transportIdx, View etCmd, View etArgs, View etUrl) {
        boolean stdio = transportIdx == 0;
        etCmd.setVisibility(stdio ? View.VISIBLE : View.GONE);
        etArgs.setVisibility(stdio ? View.VISIBLE : View.GONE);
        etUrl.setVisibility(stdio ? View.GONE : View.VISIBLE);
    }

    private String mcpTransportText(int transportIdx, String[] transports) {
        switch (transportIdx) {
            case 0: return "传输: stdio (本地)";
            case 2: return "传输: streamable-http (远程)";
            default: return "传输: sse (远程)";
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
            if (path == null || path.isEmpty() || "/".equals(path)) {
                path = "sse".equals(transport) ? "/sse" : ("/mcp".equals(path) ? path : "");
            }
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
                String name = host.replaceAll("[^A-Za-z0-9]+", "-");
                return name.startsWith("-") ? name.substring(1) : name;
            }
        } catch (Exception ignored) {
        }
        return "remote-mcp";
    }
}
