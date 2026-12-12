package com.wumin.wuminpy.apkbuilder;

import static com.wumin.wuminpy.apkbuilder.PythonPaths.LIB_REL;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

public final class PythonPackageScanner {
    public Map<String, PythonPackageInfo> scan(File pythonHome) {
        LinkedHashMap<String, PythonPackageInfo> result = new LinkedHashMap<>();
        File stdlibDir = new File(pythonHome, LIB_REL);
        File sitePackagesDir = new File(stdlibDir, "site-packages");
        File dynloadDir = new File(stdlibDir, "lib-dynload");

        scanPythonRoot(result, stdlibDir, PythonPackageInfo.SOURCE_STDLIB, true);
        scanPythonRoot(result, sitePackagesDir, PythonPackageInfo.SOURCE_SITE_PACKAGES, false);
        scanNativeExtensions(result, dynloadDir);
        return result;
    }

    private static void scanPythonRoot(Map<String, PythonPackageInfo> result, File root,
                                       String source, boolean skipRuntimeDirs) {
        File[] files = root != null ? root.listFiles() : null;
        if (files == null) return;

        for (File file : files) {
            String name = file.getName();
            if (name.startsWith(".") || name.equals("__pycache__")) continue;
            if (skipRuntimeDirs && (name.equals("lib-dynload") || name.equals("site-packages"))) {
                continue;
            }

            String moduleName = null;
            if (file.isFile() && name.endsWith(".py")) {
                moduleName = name.substring(0, name.length() - 3);
            } else if (file.isDirectory()) {
                moduleName = name;
            }
            if (moduleName == null || moduleName.isEmpty()) continue;

            String moduleSource = source;
            if (moduleName.startsWith("wumin")) {
                moduleSource = PythonPackageInfo.SOURCE_WUMIN_RUNTIME;
            }
            putIfAbsent(result, new PythonPackageInfo(moduleName, moduleSource, file,
                    sizeOf(file), false, false));
        }
    }

    private static void scanNativeExtensions(Map<String, PythonPackageInfo> result, File dynloadDir) {
        File[] files = dynloadDir != null ? dynloadDir.listFiles() : null;
        if (files == null) return;

        for (File file : files) {
            String name = file.getName();
            if (!file.isFile() || !name.endsWith(".so")) continue;
            String moduleName = nativeModuleName(name);
            if (moduleName.isEmpty()) continue;
            putIfAbsent(result, new PythonPackageInfo(moduleName,
                    PythonPackageInfo.SOURCE_NATIVE_EXTENSION, file,
                    file.length(), true, false));
        }
    }

    private static void putIfAbsent(Map<String, PythonPackageInfo> result, PythonPackageInfo info) {
        if (!result.containsKey(info.name)) {
            result.put(info.name, info);
        }
    }

    private static String nativeModuleName(String fileName) {
        int cpython = fileName.indexOf(".cpython-");
        if (cpython > 0) {
            return fileName.substring(0, cpython);
        }
        int dot = fileName.indexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName.replace(".so", "");
    }

    private static long sizeOf(File file) {
        if (file == null || !file.exists()) return 0;
        if (file.isFile()) return file.length();
        long total = 0;
        File[] children = file.listFiles();
        if (children == null) return 0;
        for (File child : children) {
            if ("__pycache__".equals(child.getName())) continue;
            total += sizeOf(child);
        }
        return total;
    }
}
