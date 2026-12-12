package com.wumin.wuminpy.plugin;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Bundle;

import com.wumin.core.plugin.PluginDescriptor;
import com.wumin.plugin.sdk.PluginConstants;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class PluginDiscovery {

    public List<PluginDescriptor> scanInstalledPlugins(Context context) {
        List<PluginDescriptor> result = new ArrayList<>();

        android.content.Intent intent = new android.content.Intent(PluginConstants.ACTION_PLUGIN_SERVICE);
        List<ResolveInfo> services = context.getPackageManager().queryIntentServices(
                intent, PackageManager.GET_META_DATA);

        for (ResolveInfo ri : services) {
            ServiceInfo si = ri.serviceInfo;
            Bundle meta = si.metaData;
            if (meta == null) continue;

            PluginDescriptor desc = new PluginDescriptor();
            desc.pluginId = meta.getString(PluginConstants.META_PLUGIN_ID);
            if (desc.pluginId == null) continue;

            desc.pluginName = meta.getString(PluginConstants.META_PLUGIN_NAME, desc.pluginId);
            desc.versionCode = meta.getInt(PluginConstants.META_PLUGIN_VERSION, 1);
            desc.versionName = String.valueOf(desc.versionCode);
            desc.pluginType = meta.getString(PluginConstants.META_PLUGIN_TYPE, PluginConstants.TYPE_APK_NATIVE);
            desc.packageName = si.packageName;
            desc.serviceClassName = si.name;
            desc.entryPoint = meta.getString(PluginConstants.META_PLUGIN_ENTRY, si.name);
            desc.description = meta.getString(PluginConstants.META_PLUGIN_DESC, "");
            desc.author = meta.getString(PluginConstants.META_PLUGIN_AUTHOR, "");
            desc.priority = 100;
            desc.apkPath = si.applicationInfo.sourceDir;
            desc.statusCode = PluginConstants.STATUS_LOADED;

            result.add(desc);
        }
        return result;
    }

    public List<PluginDescriptor> scanLocalPlugins(Context context, String scanDir) {
        List<PluginDescriptor> result = new ArrayList<>();
        File dir = new File(scanDir);
        if (!dir.exists() || !dir.isDirectory()) return result;

        scanDirRecursive(dir, result);
        return result;
    }

    private void scanDirRecursive(File dir, List<PluginDescriptor> result) {
        File[] files = dir.listFiles();
        if (files == null) return;

        for (File file : files) {
            String name = file.getName();
            PluginDescriptor desc = null;

            if (name.endsWith(".apk")) {
                desc = parseLocalApk(file);
                if (desc != null) desc.pluginType = PluginConstants.TYPE_APK_LOCAL;
            } else if (name.endsWith(".wmpkg")) {
                desc = parseMergedPackage(file);
            } else if (name.endsWith(".zip")) {
                desc = parseLocalZip(file);
                if (desc != null) desc.pluginType = PluginConstants.TYPE_PYTHON;
            } else if (file.isDirectory() && !name.startsWith(".")) {
                scanDirRecursive(file, result);
            }

            if (desc != null) {
                desc.statusCode = PluginConstants.STATUS_LOADED;
                desc.priority = 50;
                result.add(desc);
            }
        }
    }

    public List<PluginDescriptor> mergeWithPriority(List<PluginDescriptor> installed,
                                                     List<PluginDescriptor> local) {
        Map<String, PluginDescriptor> map = new HashMap<>();

        for (PluginDescriptor d : local) {
            map.put(d.pluginId, d);
        }
        for (PluginDescriptor d : installed) {
            PluginDescriptor existing = map.get(d.pluginId);
            if (existing == null || d.versionCode >= existing.versionCode) {
                map.put(d.pluginId, d);
            }
        }

        List<PluginDescriptor> result = new ArrayList<>(map.values());
        result.sort((a, b) -> Integer.compare(b.priority, a.priority));
        return result;
    }

    public PluginDescriptor parseLocalFile(String path) {
        File file = new File(path);
        if (!file.exists()) return null;

        String name = file.getName();
        if (name.endsWith(".apk")) {
            PluginDescriptor desc = parseLocalApk(file);
            if (desc != null) desc.pluginType = PluginConstants.TYPE_APK_LOCAL;
            return desc;
        }
        if (name.endsWith(".wmpkg")) {
            return parseMergedPackage(file);
        }
        if (name.endsWith(".zip")) {
            PluginDescriptor desc = parseLocalZip(file);
            if (desc != null) desc.pluginType = PluginConstants.TYPE_PYTHON;
            return desc;
        }
        return null;
    }

    public List<PluginDescriptor> scanBundledMergedPlugins(Context context) {
        List<PluginDescriptor> result = new ArrayList<>();
        try (InputStream in = context.getAssets().open("plugins/plugin-index.json")) {
            String json = new String(readAll(in), "UTF-8");
            org.json.JSONObject root = new org.json.JSONObject(json);
            org.json.JSONArray plugins = root.optJSONArray("plugins");
            if (plugins == null) return result;
            for (int i = 0; i < plugins.length(); i++) {
                org.json.JSONObject item = plugins.optJSONObject(i);
                if (item == null) continue;
                if (!PluginConstants.TYPE_MERGED.equals(item.optString("pluginType", ""))) {
                    continue;
                }
                PluginDescriptor desc = fromJson(item.toString());
                if (desc == null) continue;
                desc.apkPath = "assets/plugins/plugin-index.json";
                desc.statusCode = PluginConstants.STATUS_LOADED;
                desc.priority = 60;
                result.add(desc);
            }
        } catch (Exception ignored) {
            // Most host/template builds do not contain merged plugins.
        }
        return result;
    }

    public List<PluginDescriptor> scanBundledIndexedApkPlugins(Context context, String pluginDir) {
        List<PluginDescriptor> result = new ArrayList<>();
        try (InputStream in = context.getAssets().open("plugins/plugin-index.json")) {
            String json = new String(readAll(in), "UTF-8");
            org.json.JSONObject root = new org.json.JSONObject(json);
            org.json.JSONArray plugins = root.optJSONArray("plugins");
            if (plugins == null) return result;
            for (int i = 0; i < plugins.length(); i++) {
                org.json.JSONObject item = plugins.optJSONObject(i);
                if (item == null) continue;
                if (!PluginConstants.TYPE_APK_LOCAL.equals(item.optString("pluginType", ""))) {
                    continue;
                }
                String fileName = item.optString("file", "").trim();
                if (fileName.isEmpty() || fileName.contains("..")
                        || fileName.contains("/") || fileName.contains("\\")) {
                    continue;
                }
                File apk = new File(pluginDir, fileName);
                if (!apk.exists() || !apk.isFile()) {
                    continue;
                }
                PluginDescriptor desc = fromJson(item.toString());
                if (desc == null) continue;
                desc.apkPath = apk.getAbsolutePath();
                desc.statusCode = PluginConstants.STATUS_LOADED;
                desc.priority = 55;
                result.add(desc);
            }
        } catch (Exception ignored) {
            // Older apps/templates may not contain a bundled plugin index.
        }
        return result;
    }

    public PluginDescriptor parseLocalApk(File apkFile) {
        try (ZipFile zf = new ZipFile(apkFile)) {
            ZipEntry entry = zf.getEntry("assets/plugin.json");
            if (entry == null) return null;

            byte[] bytes;
            try (InputStream is = zf.getInputStream(entry)) {
                long size = entry.getSize();
                if (size <= 0) size = 4096;
                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream((int) size);
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) baos.write(buf, 0, n);
                bytes = baos.toByteArray();
            }

            String json = new String(bytes, "UTF-8");
            PluginDescriptor desc = fromJson(json);
            if (desc != null) {
                desc.apkPath = apkFile.getAbsolutePath();
            }
            return desc;
        } catch (Exception e) {
            return null;
        }
    }

    public PluginDescriptor parseLocalZip(File zipFile) {
        try (ZipFile zf = new ZipFile(zipFile)) {
            ZipEntry entry = zf.getEntry("plugin.json");
            if (entry == null) return null;

            byte[] bytes;
            try (InputStream is = zf.getInputStream(entry)) {
                long size = entry.getSize();
                if (size <= 0) size = 4096;
                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream((int) size);
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) baos.write(buf, 0, n);
                bytes = baos.toByteArray();
            }

            String json = new String(bytes, "UTF-8");
            PluginDescriptor desc = fromJson(json);
            if (desc != null) {
                desc.apkPath = zipFile.getAbsolutePath();
            }
            return desc;
        } catch (Exception e) {
            return null;
        }
    }

    public PluginDescriptor parseMergedPackage(File pkgFile) {
        try (ZipFile zf = new ZipFile(pkgFile)) {
            ZipEntry entry = zf.getEntry("plugin.json");
            if (entry == null) return null;
            String json;
            try (InputStream is = zf.getInputStream(entry)) {
                json = new String(readAll(is), "UTF-8");
            }
            PluginDescriptor desc = fromJson(json);
            if (desc == null || !PluginConstants.TYPE_MERGED.equals(desc.pluginType)) {
                return null;
            }
            desc.apkPath = pkgFile.getAbsolutePath();
            return desc;
        } catch (Exception e) {
            return null;
        }
    }

    public String extractZip(File zipFile, File destDir) {
        try {
            destDir.mkdirs();
            String canonicalBase = destDir.getCanonicalPath();
            try (ZipFile zf = new ZipFile(zipFile)) {
                java.util.Enumeration<? extends ZipEntry> entries = zf.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName();

                    // Reject path traversal in zip entry names
                    if (name.contains("..") || name.startsWith("/")) {
                        android.util.Log.w("PluginDiscovery",
                                "Skipping suspicious zip entry: " + name);
                        continue;
                    }

                    File outFile = new File(destDir, name);
                    // Canonicalize and verify it stays within destDir
                    String canonicalTarget = outFile.getCanonicalPath();
                    if (!canonicalTarget.startsWith(canonicalBase + File.separator)
                            && !canonicalTarget.equals(canonicalBase)) {
                        android.util.Log.w("PluginDiscovery",
                                "Skipping path traversal entry: " + name);
                        continue;
                    }

                    if (entry.isDirectory()) {
                        outFile.mkdirs();
                    } else {
                        outFile.getParentFile().mkdirs();
                        try (InputStream in = zf.getInputStream(entry);
                             FileOutputStream out = new FileOutputStream(outFile)) {
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                        }
                    }
                }
            }
            return destDir.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Validate a plugin zip before accepting it. Returns a reason string if
     * invalid, or null if the zip looks correct.
     */
    public String validatePluginZip(File zipFile) {
        try (ZipFile zf = new ZipFile(zipFile)) {
            ZipEntry manifestEntry = zf.getEntry("plugin.json");
            if (manifestEntry == null) return "缺少 plugin.json";

            String json;
            try (InputStream is = zf.getInputStream(manifestEntry)) {
                byte[] buf = new byte[8192];
                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                int n;
                while ((n = is.read(buf)) != -1) baos.write(buf, 0, n);
                json = baos.toString("UTF-8");
            }

            PluginDescriptor desc = fromJson(json);
            if (desc == null) return "plugin.json 格式不正确或缺少必填字段 (pluginId, pluginType, entryPoint)";
            if (!PluginConstants.TYPE_PYTHON.equals(desc.pluginType)) {
                return "zip plugins must declare pluginType=python";
            }

            if (PluginConstants.TYPE_PYTHON.equals(desc.pluginType)) {
                ZipEntry entryPy = zf.getEntry(desc.entryPoint);
                if (entryPy == null) return "缺少入口文件: " + desc.entryPoint;
            }

            return null;
        } catch (Exception e) {
            return "无法读取 zip: " + e.getMessage();
        }
    }

    public String validateMergedPluginPackage(File pkgFile) {
        try (ZipFile zf = new ZipFile(pkgFile)) {
            ZipEntry manifestEntry = zf.getEntry("plugin.json");
            if (manifestEntry == null) return "missing plugin.json";
            ZipEntry dexEntry = zf.getEntry("classes.dex");
            if (dexEntry == null || dexEntry.isDirectory()) return "missing classes.dex";

            String json;
            try (InputStream is = zf.getInputStream(manifestEntry)) {
                json = new String(readAll(is), "UTF-8");
            }
            PluginDescriptor desc = fromJson(json);
            if (desc == null || !PluginConstants.TYPE_MERGED.equals(desc.pluginType)) {
                return "plugin.json must declare pluginType=merged and entryClass/serviceClassName";
            }

            java.util.Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                if (name.contains("..") || name.startsWith("/") || name.startsWith("\\")) {
                    return "unsafe entry: " + name;
                }
                boolean allowed = "plugin.json".equals(name)
                        || "classes.dex".equals(name)
                        || (name.startsWith("assets/") && !name.equals("assets/"))
                        || isValidNativeLibEntry(name);
                if (!allowed) return "unsupported entry: " + name;
            }
            return null;
        } catch (Exception e) {
            return "cannot read wmpkg: " + e.getMessage();
        }
    }

    private static boolean isValidNativeLibEntry(String name) {
        if (!name.startsWith("lib/") || !name.endsWith(".so")) {
            return false;
        }
        String[] parts = name.split("/");
        return parts.length == 3
                && !parts[1].isEmpty()
                && !parts[2].isEmpty()
                && !parts[1].contains(".")
                && !parts[2].contains("..");
    }

    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    public PluginDescriptor fromJson(String json) {
        try {
            org.json.JSONObject obj = new org.json.JSONObject(json);

            String id = obj.optString("pluginId", "").trim();
            if (id.isEmpty()) return null;

            String type = obj.optString("pluginType", "").trim();
            if (!PluginConstants.TYPE_APK_NATIVE.equals(type)
                    && !PluginConstants.TYPE_APK_LOCAL.equals(type)
                    && !PluginConstants.TYPE_MERGED.equals(type)
                    && !PluginConstants.TYPE_PYTHON.equals(type)) {
                return null;
            }

            String entry = obj.optString("entryPoint", "").trim();
            if (PluginConstants.TYPE_PYTHON.equals(type) && entry.isEmpty()) {
                return null;
            }
            String serviceClass = obj.optString("serviceClassName",
                    obj.optString("entryClass", "")).trim();
            if (PluginConstants.TYPE_MERGED.equals(type) && serviceClass.isEmpty()) {
                return null;
            }

            PluginDescriptor desc = new PluginDescriptor();
            desc.pluginId = id;
            desc.pluginName = obj.optString("pluginName", id);
            desc.versionName = obj.optString("versionName", "1.0");
            Object vc = obj.opt("versionCode");
            if (vc instanceof Integer) {
                desc.versionCode = (Integer) vc;
            } else if (vc instanceof Number) {
                desc.versionCode = ((Number) vc).intValue();
            } else {
                desc.versionCode = 1;
            }
            desc.description = obj.optString("description", "");
            desc.author = obj.optString("author", "");
            desc.pluginType = type;
            desc.packageName = obj.optString("packageName", "");
            desc.serviceClassName = serviceClass;
            desc.entryPoint = entry.isEmpty()
                    ? (PluginConstants.TYPE_MERGED.equals(type) ? serviceClass : "plugin.py")
                    : entry;
            desc.autoActivate = obj.optBoolean("autoActivate", true);

            // Parse permissions
            org.json.JSONArray perms = obj.optJSONArray("permissions");
            if (perms != null) {
                List<String> permList = new ArrayList<>();
                for (int i = 0; i < perms.length(); i++) {
                    permList.add(perms.getString(i));
                }
                desc.permissions = permList;
            }

            // Parse dependencies
            org.json.JSONArray deps = obj.optJSONArray("dependencies");
            if (deps != null) {
                List<String> depList = new ArrayList<>();
                for (int i = 0; i < deps.length(); i++) {
                    depList.add(deps.getString(i));
                }
                desc.dependencies = depList;
            }

            return desc;
        } catch (Exception e) {
            return null;
        }
    }
}
