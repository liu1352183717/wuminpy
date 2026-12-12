package com.wumin.wuminpy.apkbuilder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 打包过程产出的"副作用"：保存打包配置、写构建报告、把构建输入打到日志。
 *
 * 从 BuildApkActivity 抽出来，Activity 只负责 UI。
 */
public final class BuildReport {

    /** 把文本写回构建日志。 */
    public interface Logger {
        void log(String text);
    }

    private BuildReport() {
    }

    /** 记住本次打包参数，下次打开同一项目时自动回填。 */
    public static void saveProfile(BuildProfileStore.Profile profile,
                                   String packageName, String appName, String versionName,
                                   List<String> permissions, Set<String> pluginIds,
                                   PackageSelection pythonSelection,
                                   boolean obfuscateSource,
                                   Logger logger) {
        if (profile == null || !profile.project) return;
        try {
            profile.setString("packageName", packageName);
            profile.setString("appName", appName);
            profile.setString("versionName", versionName);
            profile.setBoolean("obfuscateSource", obfuscateSource);
            profile.setString("pythonPackageMode",
                    pythonSelection == null
                            ? PackageSelection.Mode.FULL_RUNTIME.name()
                            : pythonSelection.mode.name());
            profile.setStringList("permissions", permissions);
            profile.setStringList("plugins", pluginIds);
            profile.setStringList("pythonModules",
                    pythonSelection == null ? Collections.emptySet() : pythonSelection.selectedModules);
            profile.save();
        } catch (Exception e) {
            logger.log("保存打包配置失败: " + e.getMessage() + "\n");
        }
    }

    /** 把本次构建的输入输出写成 JSON 报告，方便排查"为什么打出来是这样"。 */
    public static void write(BuildProfileStore.Profile profile,
                             File apk, ApkBuildOptions options,
                             PackageSelection pythonSelection,
                             List<String> permissions,
                             List<File> bundledPlugins,
                             List<File> mergedPlugins,
                             DependencyScanResult scan,
                             Logger logger) {
        if (profile == null || !profile.project || apk == null) return;
        try {
            JSONObject report = new JSONObject();
            report.put("version", 1);
            report.put("project", profile.project);
            report.put("entry", profile.entryFile.getAbsolutePath());
            report.put("outputApk", apk.getAbsolutePath());
            report.put("outputSizeBytes", apk.length());
            report.put("packageName", options.packageName);
            report.put("appName", options.appName);
            report.put("versionName", options.versionName);
            report.put("versionCode", options.versionCode);
            report.put("outputDir", options.outputDir == null
                    ? JSONObject.NULL : options.outputDir.getAbsolutePath());
            report.put("obfuscateSource", options.obfuscateSource);
            report.put("pythonPackageMode", pythonSelection == null
                    ? PackageSelection.Mode.FULL_RUNTIME.name()
                    : pythonSelection.mode.name());
            report.put("pythonModules", new JSONArray(pythonSelection == null
                    ? Collections.emptySet() : pythonSelection.selectedModules));
            report.put("permissions", new JSONArray(permissions));
            report.put("bundledPlugins", fileArray(bundledPlugins));
            report.put("mergedPlugins", fileArray(mergedPlugins));
            report.put("warnings", new JSONArray(scan == null
                    ? Collections.emptyList() : scan.warnings));

            File reportFile = profile.reportFile();
            if (reportFile != null) {
                BuildProfileStore.writeJson(reportFile, report);
            }
        } catch (Exception e) {
            logger.log("写入构建报告失败: " + e.getMessage() + "\n");
        }
    }

    /** 把本次构建的关键输入打到日志里。 */
    public static void logInputs(Logger logger,
                                 List<File> bundledPlugins, List<File> mergedPlugins,
                                 List<String> requestedPermissions,
                                 PackageSelection pythonSelection) {
        if (pythonSelection == null) {
            logger.log("Python 包: 构建时扫描\n");
        } else if (pythonSelection.mode == PackageSelection.Mode.FULL_RUNTIME) {
            logger.log("Python 包: 完整运行时\n");
        } else {
            logger.log("Python 包: " + pythonSelection.selectedModules.size() + " 个已选根模块\n");
        }
        if (!bundledPlugins.isEmpty()) {
            logger.log("随包 APK 插件: " + bundledPlugins.size() + "\n");
        }
        if (!mergedPlugins.isEmpty()) {
            logger.log("合并插件: " + mergedPlugins.size() + "\n");
        }
        if (!requestedPermissions.isEmpty()) {
            logger.log("安卓权限: " + requestedPermissions.size() + "\n");
        }
    }

    private static JSONArray fileArray(List<File> files) {
        JSONArray array = new JSONArray();
        if (files == null) return array;
        for (File file : files) {
            if (file != null) array.put(file.getAbsolutePath());
        }
        return array;
    }
}
