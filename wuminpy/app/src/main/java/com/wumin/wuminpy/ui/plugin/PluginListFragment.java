package com.wumin.wuminpy.ui.plugin;

import android.app.AlertDialog;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.wumin.core.plugin.PluginDescriptor;
import com.wumin.wuminpy.R;
import com.wumin.wuminpy.plugin.PluginEventListener;
import com.wumin.wuminpy.plugin.PluginManager;

import java.util.List;

/**
 * 「扩展 → 插件」子页：发现、导入、激活/停用、删除和 RPC 测试插件。
 *
 * <p>顶部 ScreenHeader / Tab 与操作按钮由 {@link PluginFragment} 宿主负责，
 * 本页只拥有插件列表本体。</p>
 */
public class PluginListFragment extends Fragment {

    private PluginManager mPluginManager;
    private PluginListAdapter mAdapter;
    private SwipeRefreshLayout mSwipeRefresh;
    private RecyclerView mRecyclerView;
    private View mEmptyView;

    private final ActivityResultLauncher<String[]> mFilePicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(),
                    this::onFilePicked);

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_plugin_list, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        mPluginManager = PluginManager.getInstance();

        mSwipeRefresh = view.findViewById(R.id.swipeRefresh);
        mRecyclerView = view.findViewById(R.id.recycler_plugins);
        mEmptyView = view.findViewById(R.id.empty_view);

        mRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));

        mAdapter = new PluginListAdapter();
        mAdapter.setOnPluginActionListener(new PluginListAdapter.OnPluginActionListener() {
            @Override
            public void onActivate(PluginDescriptor plugin) {
                // 本地 APK 插件在宿主进程内运行，签名不一致时必须让用户确认
                boolean localApk = com.wumin.plugin.sdk.PluginConstants.TYPE_APK_LOCAL.equals(plugin.pluginType)
                        || com.wumin.plugin.sdk.PluginConstants.TYPE_APK_NATIVE.equals(plugin.pluginType);
                if (localApk
                        && !com.wumin.wuminpy.plugin.PluginSignatureVerifier.isTrusted(requireContext(), plugin.apkPath)
                        && !com.wumin.wuminpy.plugin.PluginTrust.isApproved(plugin.pluginId)) {
                    new android.app.AlertDialog.Builder(requireContext())
                            .setTitle("插件签名不一致")
                            .setMessage("这个插件不是用与本应用相同的证书签名的。\n\n"
                                    + "加载后它会获得与本应用相同的权限，可以读取你的文件和数据。\n"
                                    + "只在你确认来源可信时才继续。")
                            .setPositiveButton("仍要加载", (d, w) -> {
                                com.wumin.wuminpy.plugin.PluginTrust.approve(plugin.pluginId);
                                activateNow(plugin);
                            })
                            .setNegativeButton("取消", null)
                            .show();
                    return;
                }
                activateNow(plugin);
            }

            private void activateNow(PluginDescriptor plugin) {
                mPluginManager.activatePlugin(plugin.pluginId, null);
                mAdapter.setPlugins(mPluginManager.getDiscoveredPlugins());
                if (com.wumin.plugin.sdk.PluginConstants.TYPE_APK_NATIVE.equals(plugin.pluginType)) {
                    Toast.makeText(requireContext(), "正在激活: " + plugin.pluginName, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(requireContext(), "已激活: " + plugin.pluginName, Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onDeactivate(PluginDescriptor plugin) {
                mPluginManager.deactivatePlugin(plugin.pluginId);
                mAdapter.setPlugins(mPluginManager.getDiscoveredPlugins());
                Toast.makeText(requireContext(), "已停用: " + plugin.pluginName, Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onDetail(PluginDescriptor plugin) {
                showDetailDialog(plugin);
            }
        });
        mRecyclerView.setAdapter(mAdapter);

        mSwipeRefresh.setOnRefreshListener(() -> {
            mPluginManager.rescan();
            refreshList();
            mSwipeRefresh.setRefreshing(false);
        });

        mPluginManager.addEventListener(mStatusListener);
        refreshList();
    }

    @Override
    public void onDestroyView() {
        mPluginManager.removeEventListener(mStatusListener);
        mSwipeRefresh = null;
        mRecyclerView = null;
        mEmptyView = null;
        mAdapter = null;
        super.onDestroyView();
    }

    /** 宿主顶部「导入」按钮：打开系统文件选择器。 */
    public void launchImport() {
        if (!isAdded()) return;
        mFilePicker.launch(new String[]{
                "application/vnd.android.package-archive",
                "application/zip",
                "*/*"
        });
    }

    /** 宿主顶部「刷新」按钮：重新扫描插件目录并刷新列表。 */
    public void rescanAndRefresh() {
        if (mPluginManager == null) return;
        mPluginManager.rescan();
        refreshList();
    }

    private final PluginEventListener mStatusListener = (pluginId, eventType, data) -> {
        if ("_plugin_status".equals(eventType) && isAdded()) {
            requireActivity().runOnUiThread(this::refreshList);
        }
    };

    @Override
    public void onResume() {
        super.onResume();
        // 回前台时检查插件运行状态是否变化
        checkAliveStatus();
        refreshList();
    }

    private void checkAliveStatus() {
        for (PluginDescriptor p : mPluginManager.getDiscoveredPlugins()) {
            if (p.isActive && !mPluginManager.isPluginActive(p.pluginId)) {
                p.isActive = false;
                p.statusCode = com.wumin.plugin.sdk.PluginConstants.STATUS_DEACTIVATED;
                p.statusMessage = "进程已退出";
            }
        }
    }

    private void refreshList() {
        if (mAdapter == null || mEmptyView == null || mRecyclerView == null) return;
        List<PluginDescriptor> plugins = mPluginManager.getDiscoveredPlugins();
        mAdapter.setPlugins(plugins);

        if (plugins.isEmpty()) {
            mEmptyView.setVisibility(View.VISIBLE);
            mRecyclerView.setVisibility(View.GONE);
        } else {
            mEmptyView.setVisibility(View.GONE);
            mRecyclerView.setVisibility(View.VISIBLE);
        }
    }

    private void onFilePicked(Uri uri) {
        if (uri == null || !isAdded() || mPluginManager == null) return;

        String fileName = "imported_" + System.currentTimeMillis();
        android.database.Cursor cursor = requireContext().getContentResolver()
                .query(uri, null, null, null, null);
        if (cursor != null) {
            try {
                int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (nameIndex >= 0 && cursor.moveToFirst()) {
                    String displayName = cursor.getString(nameIndex);
                    if (displayName != null && !displayName.isEmpty()) {
                        fileName = displayName;
                    }
                }
            } finally {
                cursor.close();
            }
        }
        if (!fileName.contains(".")) {
            fileName += ".zip";
        }

        String result = mPluginManager.importPlugin(uri, fileName);
        if (result != null) {
            Toast.makeText(requireContext(), "导入成功", Toast.LENGTH_SHORT).show();
            refreshList();
        } else {
            Toast.makeText(requireContext(), "导入失败，请检查文件格式", Toast.LENGTH_SHORT).show();
        }
    }

    private void showDetailDialog(PluginDescriptor p) {
        StringBuilder sb = new StringBuilder();
        sb.append("ID: ").append(p.pluginId).append("\n");
        sb.append("名称: ").append(p.pluginName).append("\n");
        sb.append("版本: ").append(p.versionName).append("\n");
        sb.append("类型: ").append(typeLabel(p.pluginType)).append("\n");
        sb.append("入口: ").append(p.entryPoint).append("\n");
        sb.append("状态: ").append(p.isActive ? "已激活" : "未激活").append("\n");
        if (p.statusMessage != null && !p.statusMessage.isEmpty()) {
            sb.append("说明: ").append(p.statusMessage).append("\n");
        }
        sb.append("作者: ").append(p.author).append("\n");
        sb.append("描述: ").append(p.description).append("\n");

        AlertDialog.Builder builder = new AlertDialog.Builder(requireContext())
                .setTitle(p.pluginName)
                .setMessage(sb.toString())
                .setPositiveButton("确定", null)
                .setNeutralButton("删除", (dialog, which) -> confirmDelete(p));

        if (p.isActive) {
            builder.setNegativeButton("RPC测试", (dialog, which) -> showRpcTestDialog(p));
        }

        builder.show();
    }

    private void showRpcTestDialog(PluginDescriptor p) {
        String[] methods = {"echo", "add", "get_info", "get_status", "自定义..."};
        new AlertDialog.Builder(requireContext())
                .setTitle("RPC 测试 — " + p.pluginName)
                .setItems(methods, (dialog, which) -> {
                    switch (which) {
                        case 0: testEcho(p); break;
                        case 1: testAdd(p); break;
                        case 2: testGetInfo(p); break;
                        case 3: testGetStatus(p); break;
                        case 4: showCustomCallDialog(p); break;
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void testEcho(PluginDescriptor p) {
        Bundle params = new Bundle();
        params.putString("msg", "Hello from host!");
        runRpcCall(p, "echo", params);
    }

    private void testAdd(PluginDescriptor p) {
        Bundle params = new Bundle();
        params.putInt("a", 3);
        params.putInt("b", 5);
        runRpcCall(p, "add", params);
    }

    private void testGetInfo(PluginDescriptor p) {
        runRpcCall(p, "get_info", null);
    }

    private void testGetStatus(PluginDescriptor p) {
        runRpcCall(p, "get_status", null);
    }

    private void showCustomCallDialog(PluginDescriptor p) {
        View form = android.view.LayoutInflater.from(requireContext()).inflate(
                com.wumin.core.ui.R.layout.view_theme_input_dialog, null);
        final com.google.android.material.textfield.TextInputLayout methodLayout =
                form.findViewById(com.wumin.core.ui.R.id.theme_dialog_input_layout_1);
        final com.google.android.material.textfield.TextInputEditText methodInput =
                form.findViewById(com.wumin.core.ui.R.id.theme_dialog_input_edit_1);
        final com.google.android.material.textfield.TextInputLayout paramsLayout =
                form.findViewById(com.wumin.core.ui.R.id.theme_dialog_input_layout_2);
        final com.google.android.material.textfield.TextInputEditText paramsInput =
                form.findViewById(com.wumin.core.ui.R.id.theme_dialog_input_edit_2);
        methodLayout.setHint("method（如 echo）");
        methodInput.setSingleLine(true);
        paramsLayout.setHint("params JSON（如 {\"msg\":\"hi\"}）");
        paramsInput.setSingleLine(true);

        new AlertDialog.Builder(requireContext())
                .setTitle("自定义 RPC 调用")
                .setView(form)
                .setPositiveButton("调用", (dialog, which) -> {
                    String method = methodInput.getText().toString().trim();
                    if (method.isEmpty()) method = "echo";
                    Bundle params = null;
                    String json = paramsInput.getText().toString().trim();
                    if (!json.isEmpty()) {
                        params = parseJsonToBundle(json);
                    }
                    runRpcCall(p, method, params);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void runRpcCall(PluginDescriptor p, String method, Bundle params) {
        Toast.makeText(requireContext(), "调用中: " + method + "...", Toast.LENGTH_SHORT).show();

        com.wumin.core.util.ThreadPools.IO.execute(() -> {
            long start = System.currentTimeMillis();
            Bundle result = mPluginManager.callPlugin(p.pluginId, method, params);
            long elapsed = System.currentTimeMillis() - start;

            new Handler(Looper.getMainLooper()).post(() -> {
                if (!isAdded() || getView() == null) return;
                String resultStr;
                if (result == null || result.isEmpty()) {
                    resultStr = "(空结果)";
                } else {
                    StringBuilder sb = new StringBuilder();
                    for (String key : result.keySet()) {
                        Object val = result.get(key);
                        sb.append(key).append(" = ").append(val).append("\n");
                    }
                    resultStr = sb.toString().trim();
                }
                new AlertDialog.Builder(requireContext())
                        .setTitle("RPC 结果: " + method + " (" + elapsed + "ms)")
                        .setMessage(resultStr)
                        .setPositiveButton("确定", null)
                        .show();
            });
        });
    }

    private Bundle parseJsonToBundle(String json) {
        Bundle bundle = new Bundle();
        try {
            org.json.JSONObject obj = new org.json.JSONObject(json);
            java.util.Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object val = obj.get(key);
                if (val instanceof String) bundle.putString(key, (String) val);
                else if (val instanceof Integer) bundle.putInt(key, (Integer) val);
                else if (val instanceof Boolean) bundle.putBoolean(key, (Boolean) val);
                else if (val instanceof Double) bundle.putDouble(key, (Double) val);
                else bundle.putString(key, val.toString());
            }
        } catch (Exception e) {
            bundle.putString("error", "JSON parse error: " + e.getMessage());
        }
        return bundle;
    }

    private void confirmDelete(PluginDescriptor p) {
        new AlertDialog.Builder(requireContext())
                .setTitle("确认删除")
                .setMessage("删除插件 " + p.pluginName + " 及其所有文件？")
                .setPositiveButton("删除", (dialog, which) -> {
                    if (mPluginManager.deletePlugin(p.pluginId)) {
                        Toast.makeText(requireContext(), "已删除: " + p.pluginName, Toast.LENGTH_SHORT).show();
                        refreshList();
                    } else {
                        Toast.makeText(requireContext(), "删除失败", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private String typeLabel(String type) {
        if (com.wumin.plugin.sdk.PluginConstants.TYPE_APK_NATIVE.equals(type)) return "独立APK";
        if (com.wumin.plugin.sdk.PluginConstants.TYPE_APK_LOCAL.equals(type)) return "本地APK";
        if (com.wumin.plugin.sdk.PluginConstants.TYPE_PYTHON.equals(type)) return "Python";
        return type != null ? type : "未知";
    }
}
