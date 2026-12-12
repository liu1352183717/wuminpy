package com.wumin.wuminpy.apkbuilder;


import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import com.wumin.logger.AppLog;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.wumin.core.ServiceRegistry;
import com.wumin.core.plugin.IPluginManager;
import com.wumin.core.plugin.PluginDescriptor;
import com.wumin.plugin.sdk.PluginConstants;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.wumin.wuminpy.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class BuildApkActivity extends com.wumin.core.ui.BaseHostActivity {
    private static final String TAG = "BuildApkActivity";
    private static final String[] DEFAULT_PERMISSIONS = {
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.ACCESS_WIFI_STATE",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_DATA_SYNC"
    };

    private TextView tvScriptPath;
    private TextView tvBuildLog;
    private TextView tvPermissionsSummary;
    private TextView tvPythonPackagesSummary;
    private TextView tvPluginsSummary;
    private EditText etPackage;
    private EditText etAppName;
    private EditText etVersionName;
    private TextView tvOutputPath;
    private MaterialSwitch cbObfuscateSource;
    private Button btnBuild;
    private Button btnInstall;
    private Button btnSelectPermissions;
    private Button btnSelectPythonPackages;
    private Button btnSelectPlugins;
    private ProgressBar progressBar;

    private final ArrayList<String> selectedPermissions = new ArrayList<>();
    private final ArrayList<PluginDescriptor> availablePlugins = new ArrayList<>();
    private final LinkedHashSet<String> selectedPluginIds = new LinkedHashSet<>();
    private final LinkedHashSet<String> selectedPythonModules = new LinkedHashSet<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private DependencyScanResult dependencyScanResult;
    private PackageSelection.Mode pythonPackageMode = PackageSelection.Mode.RECOMMENDED;
    private BuildProfileStore.Profile buildProfile;
    private File outputApk;
    private volatile boolean building;
    private volatile boolean destroyed;
    private ApkInstaller apkInstaller;
    private final BuildReport.Logger reportLogger = text -> mainHandler.post(() -> appendLog(text));

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_build_apk);

        tvScriptPath = findViewById(R.id.tv_script_path);
        tvBuildLog = findViewById(R.id.tv_build_log);
        tvPermissionsSummary = findViewById(R.id.tv_permissions_summary);
        tvPythonPackagesSummary = findViewById(R.id.tv_python_packages_summary);
        tvPluginsSummary = findViewById(R.id.tv_plugins_summary);
        tvOutputPath = findViewById(R.id.tv_output_path);
        etAppName = findViewById(R.id.et_app_name);
        etPackage = findViewById(R.id.et_package_name);
        etVersionName = findViewById(R.id.et_version_name);
        cbObfuscateSource = findViewById(R.id.cb_obfuscate_source);
        btnSelectPermissions = findViewById(R.id.btn_select_permissions);
        btnSelectPythonPackages = findViewById(R.id.btn_select_python_packages);
        btnSelectPlugins = findViewById(R.id.btn_select_plugins);
        btnBuild = findViewById(R.id.btn_build);
        btnInstall = findViewById(R.id.btn_install);
        progressBar = findViewById(R.id.progress_build);
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());

        String projectPath = getIntent().getStringExtra("project_path");
        String scriptPath = getIntent().getStringExtra("script_path");
        if (projectPath != null) {
            buildProfile = BuildProfileStore.loadForProject(new File(projectPath));
            scriptPath = buildProfile.entryFile.getAbsolutePath();
        } else if (scriptPath != null) {
            buildProfile = BuildProfileStore.loadForScript(new File(scriptPath));
        }
        if (scriptPath == null || buildProfile == null) {
            // 以前这里直接 finish()，用户看到的是"点一下就闪没了"，
            // 分不清是崩溃还是没反应。至少要说清楚为什么没进来。
            Toast.makeText(this,
                    "没有拿到要打包的文件，请从文件列表的 ⋮ 菜单进入「打包为APK」",
                    Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        File script = new File(scriptPath);
        final String finalScriptPath = scriptPath;
        tvScriptPath.setText(buildProfile.project
                ? buildProfile.projectDir.getAbsolutePath() + "\nentry: " + buildProfile.entryFile.getName()
                : scriptPath);
        File outputDir = script.getParentFile();
        tvOutputPath.setText(outputDir == null
                ? "将保存到默认输出目录"
                : outputDir.getAbsolutePath());

        etAppName.setText(buildProfile.getString("appName",
                script.getName().replaceFirst("\\.py$", "")));
        etPackage.setText(buildProfile.getString("packageName",
                ApkBuildOptions.packageFromScriptName(script.getName())));
        etVersionName.setText(buildProfile.getString("versionName", "1.0"));
        cbObfuscateSource.setChecked(buildProfile.getBoolean("obfuscateSource", false));

        selectedPermissions.addAll(buildProfile.getStringList("permissions"));
        selectedPluginIds.addAll(buildProfile.getStringList("plugins"));
        selectedPythonModules.addAll(buildProfile.getStringList("pythonModules"));
        pythonPackageMode = parsePackageMode(buildProfile.getString("pythonPackageMode",
                PackageSelection.Mode.RECOMMENDED.name()));
        updatePermissionSummary();
        refreshPluginList(false);
        updatePluginSummary();
        updatePythonPackageSummary("正在扫描 Python 依赖...");

        btnBuild.setEnabled(false);
        btnSelectPythonPackages.setEnabled(false);
        btnSelectPermissions.setOnClickListener(v -> showPermissionDialog());
        btnSelectPythonPackages.setOnClickListener(v -> showPythonPackageDialog());
        btnSelectPlugins.setOnClickListener(v -> showPluginDialog());
        btnBuild.setOnClickListener(v -> startBuild(finalScriptPath));
        btnInstall.setOnClickListener(v -> apkInstaller.install(outputApk));

        apkInstaller = new ApkInstaller(this, mainHandler, this::appendLog);
        apkInstaller.register();
        scanPythonDependencies(finalScriptPath);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (apkInstaller != null) {
            apkInstaller.unregister();
        }
        super.onDestroy();
    }

    private void scanPythonDependencies(String scriptPath) {
        appendLog("正在扫描 Python 依赖...\n");
        new BuildApkTask<DependencyScanResult>(TAG, mainHandler) {
            @Override
            protected DependencyScanResult runInBackground() throws Exception {
                return new ApkBuilder(BuildApkActivity.this).scanDependencies(scriptPath);
            }

            @Override
            protected void onSuccess(DependencyScanResult scan) {
                if (destroyed) return;
                PackageSelection recommended = PackageSelection.recommended(scan);
                dependencyScanResult = scan;
                if (selectedPythonModules.isEmpty()
                        && pythonPackageMode != PackageSelection.Mode.FULL_RUNTIME) {
                    pythonPackageMode = recommended.mode;
                    selectedPythonModules.addAll(recommended.selectedModules);
                }
                updatePythonPackageSummary(null);
                btnSelectPythonPackages.setEnabled(true);
                btnBuild.setEnabled(true);
                appendLog("依赖扫描完成。可用包: "
                        + scan.availablePackages.size() + "，已选择: "
                        + selectedPythonModules.size() + "\n");
                for (String warning : scan.warnings) {
                    appendLog("警告: " + warning + "\n");
                }
            }

            @Override
            protected void onFailure(Exception e) {
                if (destroyed) return;
                dependencyScanResult = null;
                pythonPackageMode = PackageSelection.Mode.FULL_RUNTIME;
                selectedPythonModules.clear();
                updatePythonPackageSummary("扫描失败，构建时会重试分析。");
                btnSelectPythonPackages.setEnabled(false);
                btnBuild.setEnabled(true);
                appendLog("依赖扫描失败: " + e.getMessage() + "\n");
            }
        }.execute();
    }

    private void showPythonPackageDialog() {
        DependencyScanResult scan = dependencyScanResult;
        if (scan == null) {
            Toast.makeText(this, "依赖扫描尚未完成", Toast.LENGTH_SHORT).show();
            return;
        }

        List<PythonPackageInfo> packages = new ArrayList<>(scan.availablePackages.values());
        packages.sort(Comparator
                .comparing((PythonPackageInfo p) -> p.source)
                .thenComparing(p -> p.name));

        CharSequence[] labels = new CharSequence[packages.size()];
        boolean[] checked = new boolean[packages.size()];
        for (int i = 0; i < packages.size(); i++) {
            PythonPackageInfo info = packages.get(i);
            checked[i] = pythonPackageMode != PackageSelection.Mode.FULL_RUNTIME
                    && selectedPythonModules.contains(info.name);
            labels[i] = pythonPackageLabel(info, scan);
        }

        new AlertDialog.Builder(this)
                .setTitle("选择 Python 包")
                .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) ->
                        checked[which] = isChecked)
                .setPositiveButton("使用所选", (dialog, which) -> {
                    selectedPythonModules.clear();
                    for (int i = 0; i < packages.size(); i++) {
                        if (checked[i]) {
                            selectedPythonModules.add(packages.get(i).name);
                        }
                    }
                    forceRequiredPythonModules(scan);
                    pythonPackageMode = PackageSelection.Mode.RECOMMENDED;
                    updatePythonPackageSummary(null);
                })
                .setNegativeButton("取消", null)
                .setNeutralButton("完整运行时", (dialog, which) -> {
                    selectedPythonModules.clear();
                    pythonPackageMode = PackageSelection.Mode.FULL_RUNTIME;
                    updatePythonPackageSummary(null);
                })
                .show();
    }

    private void forceRequiredPythonModules(DependencyScanResult scan) {
        selectedPythonModules.addAll(scan.alwaysIncludeModules);
        selectedPythonModules.addAll(scan.requireModules);
        selectedPythonModules.addAll(scan.literalDynamicModules);
    }

    private String pythonPackageLabel(PythonPackageInfo info, DependencyScanResult scan) {
        StringBuilder sb = new StringBuilder();
        sb.append(info.name)
                .append(" [").append(info.source).append("]")
                .append("  ").append(formatSize(info.sizeBytes));
        if (scan.alwaysIncludeModules.contains(info.name)
                || scan.requireModules.contains(info.name)
                || scan.literalDynamicModules.contains(info.name)) {
            sb.append("\n运行时或脚本必需");
        } else if (scan.analyzedModules.contains(info.name)) {
            sb.append("\n导入分析发现");
        }
        if (info.nativeExtension) {
            sb.append("\n原生扩展");
        }
        return sb.toString();
    }

    private void updatePythonPackageSummary(String override) {
        if (override != null) {
            tvPythonPackagesSummary.setText(override);
            return;
        }
        DependencyScanResult scan = dependencyScanResult;
        if (scan == null) {
            tvPythonPackagesSummary.setText("依赖扫描不可用");
            return;
        }
        if (pythonPackageMode == PackageSelection.Mode.FULL_RUNTIME || scan.shouldUseFullRuntime()) {
            String reason = scan.unknownDynamicImports
                    ? "发现未知动态导入"
                    : "手动选择";
            tvPythonPackagesSummary.setText("将打包完整 Python 运行时（" + reason + "）");
            return;
        }
        long selectedSize = 0;
        for (String module : selectedPythonModules) {
            PythonPackageInfo info = scan.availablePackages.get(module);
            if (info != null) {
                selectedSize += info.sizeBytes;
            }
        }
        tvPythonPackagesSummary.setText("已选择 " + selectedPythonModules.size()
                + "/" + scan.availablePackages.size()
                + " 个顶层包，约 " + formatSize(selectedSize)
                + "。构建时会继续解析相关导入。");
    }

    private void startBuild(String scriptPath) {
        if (building) return;

        String pkg = etPackage.getText().toString().trim();
        if (pkg.isEmpty()) {
            pkg = ApkBuildOptions.packageFromScriptName(new File(scriptPath).getName());
        }
        if (!ApkBuildOptions.isValidPackageName(pkg)) {
            Toast.makeText(this, "包名不合法", Toast.LENGTH_SHORT).show();
            return;
        }
        String versionName = etVersionName.getText().toString().trim();
        if (versionName.isEmpty()) {
            versionName = "1.0";
        }
        String scriptBaseName = new File(scriptPath).getName().replaceFirst("\\.py$", "");
        String appName = etAppName.getText().toString().trim();
        if (appName.isEmpty()) {
            appName = scriptBaseName;
        }
        boolean obfuscateSource = cbObfuscateSource.isChecked();

        building = true;
        btnBuild.setEnabled(false);
        btnInstall.setEnabled(false);
        progressBar.setIndeterminate(true);
        progressBar.setProgress(0);
        appendLog("开始构建...\n");

        tvBuildLog.setText("开始构建...\n");
        File outputDir = new File(scriptPath).getParentFile();
        String apkName = safeApkName(appName.isEmpty() ? scriptBaseName : appName);
        int versionCode = (int) Math.max(1, System.currentTimeMillis() / 1000 / 60);
        Set<String> pluginIds = new LinkedHashSet<>(selectedPluginIds);
        List<String> requestedPermissions = collectRequestedPermissions();
        DependencyScanResult scan = dependencyScanResult;
        PackageSelection pythonSelection = createPythonSelection(scan);
        String finalPkg = pkg;
        String finalAppName = appName;
        String finalVersionName = versionName;
        boolean finalObfuscateSource = obfuscateSource;
        BuildReport.saveProfile(buildProfile, finalPkg, finalAppName, finalVersionName,
                requestedPermissions, pluginIds, pythonSelection, finalObfuscateSource,
                reportLogger);

        new BuildApkTask<File>(TAG, mainHandler) {
            @Override
            protected File runInBackground() throws Exception {
                List<PluginDescriptor> bundledPluginDescriptors =
                        collectBundledPluginDescriptors(pluginIds);
                List<File> bundledPlugins = pluginFiles(bundledPluginDescriptors);
                List<File> mergedPlugins = collectPlugins(PluginConstants.TYPE_MERGED, pluginIds);

                BuildReport.logInputs(reportLogger, bundledPlugins, mergedPlugins, requestedPermissions, pythonSelection);

                ApkBuildOptions options = ApkBuildOptions.builder(finalPkg, finalAppName,
                                finalVersionName, versionCode)
                        .bundledPlugins(bundledPlugins)
                        .bundledPluginDescriptors(bundledPluginDescriptors)
                        .mergedPlugins(mergedPlugins)
                        .requestedPermissions(requestedPermissions)
                        .outputDir(outputDir)
                        .obfuscateSource(finalObfuscateSource)
                        .build();
                ApkBuilder builder = new ApkBuilder(BuildApkActivity.this);
                File built = builder.build(scriptPath, apkName, options, scan, pythonSelection,
                        msg -> {
                            if (!destroyed) {
                                mainHandler.post(() -> appendLog(msg + "\n"));
                            }
                        });
                outputApk = built;
                BuildReport.write(buildProfile, built, options, pythonSelection,
                        requestedPermissions, bundledPlugins, mergedPlugins, scan, reportLogger);
                return built;
            }

            @Override
            protected void onSuccess(File built) {
                if (destroyed) return;
                appendLog("构建完成: " + built.getName()
                        + " (" + (built.length() / 1024) + " KB)\n");
                appendLog("输出文件: " + built.getAbsolutePath() + "\n");
                progressBar.setIndeterminate(false);
                progressBar.setProgress(100);
                btnInstall.setEnabled(true);
                btnInstall.setText("安装 APK");
            }

            @Override
            protected void onFailure(Exception e) {
                if (destroyed) return;
                appendLog("构建失败: " + e.getMessage() + "\n");
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                appendLog(sw.toString() + "\n");
                progressBar.setIndeterminate(false);
            }

            @Override
            protected void onBackgroundFinished() {
                building = false;
            }

            @Override
            protected void onFinally() {
                if (!destroyed) btnBuild.setEnabled(true);
            }
        }.execute();
    }

    private static PackageSelection.Mode parsePackageMode(String value) {
        if (value == null) return PackageSelection.Mode.RECOMMENDED;
        try {
            return PackageSelection.Mode.valueOf(value.trim());
        } catch (Exception ignored) {
            return PackageSelection.Mode.RECOMMENDED;
        }
    }

    private PackageSelection createPythonSelection(DependencyScanResult scan) {
        if (scan == null) {
            return null;
        }
        if (pythonPackageMode == PackageSelection.Mode.FULL_RUNTIME || scan.shouldUseFullRuntime()) {
            return new PackageSelection(PackageSelection.Mode.FULL_RUNTIME,
                    Collections.emptySet(), Collections.emptySet());
        }
        LinkedHashSet<String> modules = new LinkedHashSet<>(selectedPythonModules);
        modules.addAll(scan.alwaysIncludeModules);
        modules.addAll(scan.requireModules);
        modules.addAll(scan.literalDynamicModules);
        return new PackageSelection(PackageSelection.Mode.RECOMMENDED,
                modules, Collections.emptySet());
    }

    private List<File> collectPlugins(String pluginType, Set<String> pluginIds) {
        List<File> result = new ArrayList<>();
        for (PluginDescriptor desc : availablePlugins) {
            if (!pluginType.equals(desc.pluginType)) {
                continue;
            }
            if (desc.pluginId == null || !pluginIds.contains(desc.pluginId)) {
                continue;
            }
            if (desc.apkPath == null || desc.apkPath.trim().isEmpty()) {
                continue;
            }
            File file = new File(desc.apkPath);
            if (file.exists() && file.isFile()) {
                result.add(file);
            }
        }
        return result;
    }

    private List<PluginDescriptor> collectBundledPluginDescriptors(Set<String> pluginIds) {
        List<PluginDescriptor> result = new ArrayList<>();
        for (PluginDescriptor desc : availablePlugins) {
            if (!PluginConstants.TYPE_APK_LOCAL.equals(desc.pluginType)
                    && !PluginConstants.TYPE_APK_NATIVE.equals(desc.pluginType)) {
                continue;
            }
            if (desc.pluginId == null || !pluginIds.contains(desc.pluginId)) {
                continue;
            }
            if (desc.apkPath == null || desc.apkPath.trim().isEmpty()) {
                continue;
            }
            File file = new File(desc.apkPath);
            if (file.exists() && file.isFile()) {
                result.add(desc);
            }
        }
        return result;
    }

    private static List<File> pluginFiles(List<PluginDescriptor> descriptors) {
        List<File> result = new ArrayList<>();
        for (PluginDescriptor desc : descriptors) {
            if (desc.apkPath != null && !desc.apkPath.trim().isEmpty()) {
                result.add(new File(desc.apkPath));
            }
        }
        return result;
    }

    private void refreshPluginList(boolean selectNewPlugins) {
        LinkedHashSet<String> previousSelection = new LinkedHashSet<>(selectedPluginIds);
        availablePlugins.clear();
        selectedPluginIds.clear();

        try {
            IPluginManager pm = ServiceRegistry.INSTANCE.get(IPluginManager.class);
            if (pm == null) return;
            pm.rescan();
            Set<String> seen = new HashSet<>();
            for (PluginDescriptor desc : pm.getDiscoveredPlugins()) {
                if (!isBuildablePlugin(desc) || !seen.add(desc.pluginId)) {
                    continue;
                }
                availablePlugins.add(desc);
                if (selectNewPlugins || previousSelection.contains(desc.pluginId)) {
                    selectedPluginIds.add(desc.pluginId);
                }
            }
        } catch (Exception e) {
            AppLog.w(TAG, "refresh plugin list failed", e);
        }
    }

    private static boolean isBuildablePlugin(PluginDescriptor desc) {
        if (desc == null || desc.pluginId == null || desc.pluginId.trim().isEmpty()) {
            return false;
        }
        boolean supportedType = PluginConstants.TYPE_APK_LOCAL.equals(desc.pluginType)
                || PluginConstants.TYPE_APK_NATIVE.equals(desc.pluginType)
                || PluginConstants.TYPE_MERGED.equals(desc.pluginType);
        if (!supportedType || desc.apkPath == null || desc.apkPath.trim().isEmpty()) {
            return false;
        }
        File file = new File(desc.apkPath);
        return file.exists() && file.isFile();
    }

    private void showPluginDialog() {
        refreshPluginList(false);
        if (availablePlugins.isEmpty()) {
            updatePluginSummary();
            Toast.makeText(this, "没有可打包的插件", Toast.LENGTH_SHORT).show();
            return;
        }

        CharSequence[] labels = new CharSequence[availablePlugins.size()];
        boolean[] checked = new boolean[availablePlugins.size()];
        for (int i = 0; i < availablePlugins.size(); i++) {
            PluginDescriptor desc = availablePlugins.get(i);
            labels[i] = pluginLabel(desc);
            checked[i] = selectedPluginIds.contains(desc.pluginId);
        }

        new AlertDialog.Builder(this)
                .setTitle("选择插件")
                .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) ->
                        checked[which] = isChecked)
                .setPositiveButton("确定", (dialog, which) -> {
                    selectedPluginIds.clear();
                    for (int i = 0; i < availablePlugins.size(); i++) {
                        if (checked[i]) selectedPluginIds.add(availablePlugins.get(i).pluginId);
                    }
                    updatePluginSummary();
                })
                .setNegativeButton("取消", null)
                .setNeutralButton("全选", (dialog, which) -> {
                    selectedPluginIds.clear();
                    for (PluginDescriptor desc : availablePlugins) {
                        selectedPluginIds.add(desc.pluginId);
                    }
                    updatePluginSummary();
                })
                .show();
    }

    private void updatePluginSummary() {
        int available = availablePlugins.size();
        int selected = selectedPluginIds.size();
        if (available == 0) {
            tvPluginsSummary.setText("没有可打包的插件");
            return;
        }
        if (selected == 0) {
            tvPluginsSummary.setText("未选择插件（可选 " + available + " 个）");
            return;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("已选择 ").append(selected).append("/").append(available);
        int previewCount = 0;
        for (PluginDescriptor desc : availablePlugins) {
            if (!selectedPluginIds.contains(desc.pluginId)) continue;
            sb.append(previewCount == 0 ? ": " : ", ");
            sb.append(pluginDisplayName(desc));
            previewCount++;
            if (previewCount == 3) break;
        }
        if (selected > previewCount) {
            sb.append("...");
        }
        tvPluginsSummary.setText(sb.toString());
    }

    private static String pluginLabel(PluginDescriptor desc) {
        StringBuilder sb = new StringBuilder();
        sb.append(pluginDisplayName(desc));
        if (desc.versionName != null && !desc.versionName.trim().isEmpty()) {
            sb.append(" v").append(desc.versionName.trim());
        }
        sb.append(" [").append(desc.pluginType).append("]\n");
        sb.append(desc.pluginId);
        if (desc.description != null && !desc.description.trim().isEmpty()) {
            sb.append("\n").append(desc.description.trim());
        }
        return sb.toString();
    }

    private static String pluginDisplayName(PluginDescriptor desc) {
        if (desc == null) return "";
        if (desc.pluginName != null && !desc.pluginName.trim().isEmpty()) {
            return desc.pluginName.trim();
        }
        return desc.pluginId == null ? "" : desc.pluginId;
    }

    private List<String> collectRequestedPermissions() {
        return new ArrayList<>(new LinkedHashSet<>(selectedPermissions));
    }

    private void showPermissionDialog() {
        String[] permissions = AndroidPermissionCatalog.ALL;
        CharSequence[] labels = new CharSequence[permissions.length];
        boolean[] checked = new boolean[permissions.length];
        LinkedHashSet<String> selected = new LinkedHashSet<>(selectedPermissions);
        for (int i = 0; i < permissions.length; i++) {
            labels[i] = PermissionTexts.toPermissionLabel(permissions[i]);
            checked[i] = selected.contains(permissions[i]);
        }

        new AlertDialog.Builder(this)
                .setTitle("选择安卓权限")
                .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) ->
                        checked[which] = isChecked)
                .setPositiveButton("确定", (dialog, which) -> {
                    selectedPermissions.clear();
                    for (int i = 0; i < permissions.length; i++) {
                        if (checked[i]) selectedPermissions.add(permissions[i]);
                    }
                    updatePermissionSummary();
                })
                .setNegativeButton("取消", null)
                .setNeutralButton("全选", (dialog, which) -> {
                    selectedPermissions.clear();
                    Collections.addAll(selectedPermissions, permissions);
                    updatePermissionSummary();
                })
                .show();
    }

    private void updatePermissionSummary() {
        int count = selectedPermissions.size();
        if (count == 0) {
            tvPermissionsSummary.setText("未选择安卓权限");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("已选择 ").append(count).append(" 项");
        int previewCount = Math.min(3, count);
        for (int i = 0; i < previewCount; i++) {
            sb.append(i == 0 ? ": " : ", ");
            sb.append(PermissionTexts.shortName(selectedPermissions.get(i)));
        }
        if (count > previewCount) {
            sb.append("...");
        }
        tvPermissionsSummary.setText(sb.toString());
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        long kb = bytes / 1024;
        if (kb < 1024) return kb + " KB";
        return (kb / 1024) + " MB";
    }

    private static String safeApkName(String name) {
        String base = name == null ? "" : name.trim();
        if (base.isEmpty()) {
            base = "wuminpy-app";
        }
        base = base.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        base = base.replaceAll("_+", "_");
        base = base.replaceAll("^_+|_+$", "");
        if (base.isEmpty()) {
            base = "wuminpy-app";
        }
        return base.endsWith(".apk") ? base : base + ".apk";
    }

    private void appendLog(String text) {
        tvBuildLog.append(text);
    }
}
