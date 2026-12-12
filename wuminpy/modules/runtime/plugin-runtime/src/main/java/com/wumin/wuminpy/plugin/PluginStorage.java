package com.wumin.wuminpy.plugin;

import android.os.Bundle;

import com.wumin.core.plugin.IHostServiceProvider;
import com.wumin.core.plugin.PluginDescriptor;
import com.wumin.plugin.sdk.PluginConstants;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 插件导入与内置资源存储逻辑；从 PluginManager 抽出。 */
final class PluginStorage {
    private PluginStorage() {}

    static String importPlugin(PluginManager manager, android.net.Uri uri, String fileName) {
        File importDir = new File(manager.mAppContext.getFilesDir(), "plugins");
        if (!importDir.exists()) importDir.mkdirs();

        // 先存为临时文件
        File tmpFile = new File(importDir, ".tmp_" + fileName);
        try (InputStream in = manager.mAppContext.getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(tmpFile)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        } catch (IOException e) {
            android.util.Log.e("PluginManager", "Import: copy failed", e);
            return null;
        }

        // 校验 zip 内容
        if (fileName.endsWith(".zip")) {
            String error = manager.mDiscovery.validatePluginZip(tmpFile);
            if (error != null) {
                tmpFile.delete();
                android.util.Log.w("PluginManager", "Import rejected: " + error);
                return null;
            }
        } else if (fileName.endsWith(".wmpkg")) {
            String error = manager.mDiscovery.validateMergedPluginPackage(tmpFile);
            if (error != null) {
                tmpFile.delete();
                android.util.Log.w("PluginManager", "Import rejected: " + error);
                return null;
            }
        }

        PluginDescriptor desc = manager.mDiscovery.parseLocalFile(tmpFile.getAbsolutePath());
        if (desc == null) {
            tmpFile.delete();
            android.util.Log.w("PluginManager", "Import failed: cannot parse plugin from " + fileName);
            return null;
        }

        // Reject Python plugins at import — they go through ScriptManager
        if (PluginConstants.TYPE_PYTHON.equals(desc.pluginType)) {
            tmpFile.delete();
            android.util.Log.w("PluginManager", "Import rejected: Python plugins are deprecated."
                    + " Use ScriptManager.runScript() instead.");
            return null;
        }

        // 覆盖安装：同 pluginId 的旧插件先删除
        if (manager.mDiscovered.containsKey(desc.pluginId)) {
            android.util.Log.i("PluginManager", "Overwriting existing plugin: " + desc.pluginId);
            manager.deletePlugin(desc.pluginId);
        }

        // 重命名为正式文件名，并更新 desc.apkPath
        File destFile = new File(importDir, fileName);
        if (destFile.exists()) destFile.delete();
        boolean renamed = tmpFile.renameTo(destFile);
        desc.apkPath = destFile.getAbsolutePath();

        android.util.Log.i("PluginManager", "Import success: " + desc.pluginId
                + " path=" + desc.apkPath + " renamed=" + renamed);

        manager.mDiscovered.put(desc.pluginId, desc);
        return destFile.getAbsolutePath();
    }

    static void deleteRecursive(PluginManager manager, File dir) {
        if (!dir.exists()) return;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child.isDirectory()) deleteRecursive(manager, child);
                child.delete();
            }
        }
        dir.delete();
    }

    static void copyBundledPlugins(PluginManager manager, File destDir) {
        try {
            String[] assets = manager.mAppContext.getAssets().list("plugins");
            if (assets == null || assets.length == 0) {
                android.util.Log.i("PluginManager", "No bundled plugins found in assets");
                return;
            }

            Map<String, Integer> bundledVersions = loadBundledPluginVersions(manager);
            android.util.Log.i("PluginManager", "Found " + assets.length + " bundled plugins");
            for (String assetName : assets) {
                if ("plugin-index.json".equals(assetName) || !assetName.endsWith(".apk")) {
                    continue;
                }
                File destFile = new File(destDir, assetName);
                if (destFile.exists()) {
                    Integer bundledVersion = bundledVersions.get(assetName);
                    PluginDescriptor existing = manager.mDiscovery.parseLocalApk(destFile);
                    if (bundledVersion == null || existing == null
                            || bundledVersion <= existing.versionCode) {
                        destFile.setWritable(false, false);
                        destFile.setReadable(true, false);
                        android.util.Log.i("PluginManager", "Plugin already exists: " + assetName);
                        continue;
                    }
                    android.util.Log.i("PluginManager", "Updating bundled plugin: " + assetName
                            + " " + existing.versionCode + " -> " + bundledVersion);
                    if (!destFile.delete()) {
                        android.util.Log.w("PluginManager", "Failed to delete old bundled plugin: "
                                + destFile.getAbsolutePath());
                        continue;
                    }
                }

                try (java.io.InputStream in = manager.mAppContext.getAssets().open("plugins/" + assetName);
                     java.io.FileOutputStream out = new java.io.FileOutputStream(destFile)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                    }
                    out.getFD().sync();
                    destFile.setWritable(false, false);
                    destFile.setReadable(true, false);
                    android.util.Log.i("PluginManager", "Copied bundled plugin: " + assetName);
                } catch (Exception e) {
                    android.util.Log.e("PluginManager", "Failed to copy: " + assetName, e);
                }
            }
        } catch (Exception e) {
            android.util.Log.e("PluginManager", "Failed to list bundled plugins", e);
        }
    }

    static Map<String, Integer> loadBundledPluginVersions(PluginManager manager) {
        Map<String, Integer> versions = new ConcurrentHashMap<>();
        try (InputStream in = manager.mAppContext.getAssets().open("plugins/plugin-index.json")) {
            String json = new String(readAll(in), "UTF-8");
            JSONObject root = new JSONObject(json);
            JSONArray plugins = root.optJSONArray("plugins");
            if (plugins == null) return versions;
            for (int i = 0; i < plugins.length(); i++) {
                JSONObject item = plugins.optJSONObject(i);
                if (item == null) continue;
                String file = item.optString("file", "");
                int versionCode = item.optInt("versionCode", 0);
                if (!file.isEmpty() && versionCode > 0) {
                    versions.put(file, versionCode);
                }
            }
        } catch (Exception ignored) {
            // Older apps/templates may bundle plugins without an index.
        }
        return versions;
    }

    static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static List<PluginDescriptor> mergeDescriptors(PluginManager manager, List<PluginDescriptor>... groups) {
        ConcurrentHashMap<String, PluginDescriptor> map = new ConcurrentHashMap<>();
        if (groups == null) return new ArrayList<>();
        for (List<PluginDescriptor> group : groups) {
            if (group == null) continue;
            for (PluginDescriptor desc : group) {
                if (desc == null || desc.pluginId == null) continue;
                PluginDescriptor existing = map.get(desc.pluginId);
                if (existing == null
                        || desc.versionCode > existing.versionCode
                        || (desc.versionCode == existing.versionCode
                        && desc.priority >= existing.priority)) {
                    map.put(desc.pluginId, desc);
                }
            }
        }
        List<PluginDescriptor> result = new ArrayList<>(map.values());
        result.sort((a, b) -> Integer.compare(b.priority, a.priority));
        return result;
    }
}
