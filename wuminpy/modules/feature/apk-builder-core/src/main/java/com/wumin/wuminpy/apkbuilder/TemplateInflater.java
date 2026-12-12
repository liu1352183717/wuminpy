package com.wumin.wuminpy.apkbuilder;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.util.Base64;
import android.util.Log;

import static com.wumin.wuminpy.apkbuilder.PythonPaths.*;

import com.wumin.core.plugin.PluginDescriptor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/**
 * Unpack template APK, inject user script + stdlib modules, repack.
 *
 * Uses ZipOutputStream with position-tracking wrapper for alignment:
 * - resources.arsc: STORED + 4-byte aligned (required by Android 11+)
 * - .so / .dex files: STORED (mmap compatibility)
 * Other entries: DEFLATED with data descriptors.
 */
public class TemplateInflater {
    private static final String TAG = "TemplateInflater";
    private static final int PAGE_ALIGNMENT = 4096;

    public static void inflate(Context context, String scriptPath,
                               Set<String> modules, File pythonHome,
                               File output) throws Exception {
        inflate(context, scriptPath, modules, pythonHome, output, (String) null);
    }

    public static void inflate(Context context, String scriptPath,
                               Set<String> modules, File pythonHome,
                               File output, String newPackageName) throws Exception {
        ApkBuildOptions options = ApkBuildOptions.defaults(new File(scriptPath).getName(),
                newPackageName);
        inflate(context, scriptPath, modules, pythonHome, output, options);
    }

    public static void inflate(Context context, String scriptPath,
                               Set<String> modules, File pythonHome,
                               File output, ApkBuildOptions options) throws Exception {
        File template = resolveTemplate(context);
        File stdlibDir = new File(pythonHome, LIB_REL);
        File sitePackagesDir = new File(stdlibDir, "site-packages");
        File dynloadDir = new File(stdlibDir, "lib-dynload");
        boolean useAll = (modules == null);

        // Collect entries from template
        List<TEntry> entries = new ArrayList<>();

        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(template)) {
            Enumeration<? extends java.util.zip.ZipEntry> e = zf.entries();
            while (e.hasMoreElements()) {
                java.util.zip.ZipEntry ze = e.nextElement();
                String name = ze.getName();
                if (name.startsWith("assets/script/") || name.startsWith("assets/python/"))
                    continue;
                if (name.startsWith("META-INF/")) continue;
                if (ze.isDirectory()) continue;
                boolean stored = ze.getMethod() == java.util.zip.ZipEntry.STORED
                        || isSoFile(name) || isResourceArsc(name) || isDexFile(name);
                if ("AndroidManifest.xml".equals(name) && options != null) {
                    // 清单要改写，必须读进内存（只有几 KB）
                    byte[] data = BinaryManifestEditor.edit(readAll(zf.getInputStream(ze)), options);
                    entries.add(new TEntry(name, data, stored));
                } else {
                    // 其余条目只登记位置，写盘时再流式拷贝
                    entries.add(new TEntry(name, name, stored));
                }
            }
        }

        // User script
        File sourceScript = new File(scriptPath);
        byte[] sourceBytes = readFile(sourceScript);
        byte[] packagedScript = options != null && options.obfuscateSource
                ? buildProtectedScript(sourceBytes)
                : sourceBytes;
        entries.add(new TEntry("assets/script/main.py",
                packagedScript, false));
        entries.add(new TEntry("assets/script/script-info.json",
                buildScriptInfo(sourceScript, options).toString(2).getBytes("UTF-8"), false));

        // cacert
        File cacert = findCacert(context, pythonHome);
        if (cacert != null && cacert.exists()) {
            entries.add(new TEntry(CACERT_ASSET, readFile(cacert), false));
        }

        // stdlib modules
        Set<String> addedPaths = new HashSet<>();
        Set<String> packedModules = new HashSet<>();
        Set<String> modulesToPack = useAll
                ? listAllModules(stdlibDir, sitePackagesDir)
                : expandModuleRoots(modules);
        for (String mod : modulesToPack) {
            if (!packedModules.add(mod)) continue;
            boolean packed = addPythonModule(entries, stdlibDir, dynloadDir,
                    ASSETS_BASE, mod, addedPaths);
            if (!packed) {
                addPythonModule(entries, sitePackagesDir, null,
                        ASSETS_BASE + "/site-packages", mod, addedPaths);
            }
        }

        Set<String> entryNames = new HashSet<>();
        for (TEntry entry : entries) {
            entryNames.add(entry.name);
        }
        addHostNativeLibs(context, entries, entryNames);
        addPluginArtifacts(entries, entryNames, options);

        // Build output ZIP with alignment
        output.getParentFile().mkdirs();
        try (java.util.zip.ZipFile src = new java.util.zip.ZipFile(template);
             FileOutputStream fos = new FileOutputStream(output);
             BufferedOutputStream bos = new BufferedOutputStream(fos, 65536);
             CountingOutputStream cos = new CountingOutputStream(bos);
             ZipOutputStream zos = new ZipOutputStream(cos)) {

            zos.setLevel(Deflater.BEST_COMPRESSION);

            for (TEntry e : entries) {
                if (e.zipName != null) {
                    writeAlignedFromZip(zos, cos, e, src);
                } else {
                    writeAlignedEntry(zos, cos, e.name, e.data, e.stored);
                }
            }

            zos.finish();
            cos.flush();
        }
        Log.i(TAG, "APK injection done: " + output.length() / 1024 + " KB");
    }

    private static void addPluginArtifacts(List<TEntry> entries, Set<String> entryNames,
                                           ApkBuildOptions options) throws Exception {
        if (options == null) {
            return;
        }

        JSONArray plugins = new JSONArray();
        int localCount = addBundledApkPlugins(entries, entryNames, options, plugins);
        int mergedCount = addMergedPlugins(entries, entryNames, options, plugins);

        if (plugins.length() > 0) {
            JSONObject index = new JSONObject();
            index.put("version", 1);
            index.put("plugins", plugins);
            removeEntry(entries, entryNames, "assets/plugins/plugin-index.json");
            addEntry(entries, entryNames, new TEntry("assets/plugins/plugin-index.json",
                    index.toString(2).getBytes("UTF-8"), false));
            Log.i(TAG, "Plugins injected: apk_local=" + localCount + " merged=" + mergedCount);
        }
    }

    private static void addHostNativeLibs(Context context, List<TEntry> entries,
                                          Set<String> entryNames) throws Exception {
        ApplicationInfo info = context.getApplicationInfo();
        List<String> apkPaths = new ArrayList<>();
        if (info.sourceDir != null) {
            apkPaths.add(info.sourceDir);
        }
        if (info.splitSourceDirs != null) {
            apkPaths.addAll(Arrays.asList(info.splitSourceDirs));
        }

        int count = 0;
        for (String apkPath : apkPaths) {
            if (apkPath == null || apkPath.trim().isEmpty()) {
                continue;
            }
            File apk = new File(apkPath);
            if (!apk.isFile()) {
                continue;
            }
            count += addNativeLibsFromApk(apk, entries, entryNames);
        }
        count += addNativeLibsFromDirectory(info.nativeLibraryDir, entries, entryNames);
        if (count == 0) {
            throw new IllegalStateException("Host APK contains no native libraries to inject");
        }
        Log.i(TAG, "Host native libraries injected: " + count);
    }

    private static int addNativeLibsFromApk(File apk, List<TEntry> entries,
                                           Set<String> entryNames) throws Exception {
        int count = 0;
        try (ZipFile zf = new ZipFile(apk)) {
            Enumeration<? extends ZipEntry> zipEntries = zf.entries();
            while (zipEntries.hasMoreElements()) {
                ZipEntry ze = zipEntries.nextElement();
                if (ze.isDirectory()) {
                    continue;
                }
                String name = ze.getName();
                if (!isValidNativeLibEntry(name)) {
                    continue;
                }
                if (entryNames.contains(name)) {
                    continue;
                }
                addEntry(entries, entryNames, new TEntry(name,
                        readAll(zf.getInputStream(ze)), true));
                count++;
            }
        }
        return count;
    }

    private static int addNativeLibsFromDirectory(String nativeLibraryDir, List<TEntry> entries,
                                                  Set<String> entryNames) throws Exception {
        if (nativeLibraryDir == null || nativeLibraryDir.trim().isEmpty()) {
            return 0;
        }
        File dir = new File(nativeLibraryDir);
        File[] libs = dir.listFiles((file) -> file.isFile() && file.getName().endsWith(".so"));
        if (libs == null || libs.length == 0) {
            return 0;
        }

        String abi = Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0
                ? Build.SUPPORTED_ABIS[0]
                : null;
        if (abi == null || abi.trim().isEmpty()) {
            return 0;
        }

        int count = 0;
        for (File lib : libs) {
            String name = "lib/" + abi + "/" + lib.getName();
            if (entryNames.contains(name)) {
                continue;
            }
            addEntry(entries, entryNames, new TEntry(name, readFile(lib), true));
            count++;
        }
        return count;
    }

    private static byte[] buildProtectedScript(byte[] sourceBytes) throws Exception {
        String encoded = Base64.encodeToString(sourceBytes, Base64.NO_WRAP);
        String loader = "import base64 as _wumin_b64\n"
                + "_wumin_source = _wumin_b64.b64decode('" + encoded + "').decode('utf-8')\n"
                + "exec(compile(_wumin_source, globals().get('__file__', 'main.py'), 'exec'), "
                + "globals(), globals())\n";
        return loader.getBytes("UTF-8");
    }

    private static JSONObject buildScriptInfo(File scriptFile, ApkBuildOptions options)
            throws Exception {
        String name = scriptFile.getName();
        JSONObject info = new JSONObject();
        info.put("version", 1);
        info.put("originalName", name);
        info.put("entry", "main.py");
        info.put("ui", name.endsWith(".ui.py"));
        info.put("ui2", name.endsWith(".ui2.py"));
        info.put("protectedSource", options != null && options.obfuscateSource);
        return info;
    }

    private static int addBundledApkPlugins(List<TEntry> entries, Set<String> entryNames,
                                            ApkBuildOptions options, JSONArray plugins) {
        if (options.bundledPlugins == null || options.bundledPlugins.isEmpty()) {
            return 0;
        }

        Set<String> usedNames = new HashSet<>();
        int count = 0;

        for (File pluginFile : options.bundledPlugins) {
            if (pluginFile == null || !pluginFile.exists() || !pluginFile.isFile()) {
                continue;
            }
            try {
                String assetName = uniqueAssetName(safeAssetName(pluginFile.getName()), usedNames);
                byte[] data = readFile(pluginFile);
                addEntry(entries, entryNames,
                        new TEntry("assets/plugins/" + assetName, data, false));

                JSONObject meta = descriptorMetaFor(options, pluginFile);
                if (meta == null) {
                    meta = readPluginManifestFromApk(pluginFile);
                }
                if (meta == null) {
                    meta = new JSONObject();
                }
                meta.put("file", assetName);
                if ("apk_native".equals(meta.optString("pluginType", ""))) {
                    meta.put("pluginType", "apk_local");
                }
                if (!meta.has("sourcePath")) {
                    meta.put("sourcePath", pluginFile.getAbsolutePath());
                }
                plugins.put(meta);
                count++;
            } catch (Exception e) {
                Log.w(TAG, "skip bundled plugin: " + pluginFile, e);
            }
        }
        return count;
    }

    private static JSONObject descriptorMetaFor(ApkBuildOptions options, File pluginFile)
            throws Exception {
        if (options.bundledPluginDescriptors == null || options.bundledPluginDescriptors.isEmpty()) {
            return null;
        }
        String path = pluginFile.getAbsolutePath();
        for (PluginDescriptor desc : options.bundledPluginDescriptors) {
            if (desc == null || desc.apkPath == null) continue;
            if (!path.equals(new File(desc.apkPath).getAbsolutePath())) continue;

            JSONObject meta = new JSONObject();
            meta.put("pluginId", nullToEmpty(desc.pluginId));
            meta.put("pluginName", nullToEmpty(desc.pluginName));
            meta.put("versionName", nullToEmpty(desc.versionName));
            meta.put("versionCode", desc.versionCode > 0 ? desc.versionCode : 1);
            meta.put("description", nullToEmpty(desc.description));
            meta.put("author", nullToEmpty(desc.author));
            meta.put("pluginType", nullToEmpty(desc.pluginType));
            meta.put("packageName", nullToEmpty(desc.packageName));
            meta.put("serviceClassName", nullToEmpty(desc.serviceClassName));
            meta.put("entryPoint", nullToEmpty(desc.entryPoint));
            meta.put("autoActivate", desc.autoActivate);
            meta.put("permissions", new JSONArray(desc.permissions == null
                    ? Collections.emptyList() : desc.permissions));
            meta.put("dependencies", new JSONArray(desc.dependencies == null
                    ? Collections.emptyList() : desc.dependencies));
            return meta;
        }
        return null;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static int addMergedPlugins(List<TEntry> entries, Set<String> entryNames,
                                        ApkBuildOptions options, JSONArray plugins) throws Exception {
        if (options.mergedPlugins == null || options.mergedPlugins.isEmpty()) {
            return 0;
        }

        int count = 0;
        for (File pluginFile : options.mergedPlugins) {
            if (pluginFile == null || !pluginFile.exists() || !pluginFile.isFile()) {
                continue;
            }
            JSONObject meta = mergePluginPackage(entries, entryNames, pluginFile);
            plugins.put(meta);
            count++;
        }
        return count;
    }

    private static JSONObject mergePluginPackage(List<TEntry> entries, Set<String> entryNames,
                                                 File pluginFile) throws Exception {
        try (ZipFile zf = new ZipFile(pluginFile)) {
            validateMergedPackage(zf, pluginFile);

            JSONObject meta = readJsonEntry(zf, "plugin.json");
            String pluginId = meta.optString("pluginId", "").trim();
            String entryClass = meta.optString("serviceClassName",
                    meta.optString("entryClass", "")).trim();
            String safeId = safePathSegment(pluginId);

            String dexEntry = nextDexEntryName(entryNames);
            addEntry(entries, entryNames, new TEntry(dexEntry,
                    readAll(zf.getInputStream(zf.getEntry("classes.dex"))), true));

            Enumeration<? extends ZipEntry> zipEntries = zf.entries();
            while (zipEntries.hasMoreElements()) {
                ZipEntry ze = zipEntries.nextElement();
                if (ze.isDirectory()) continue;
                String name = ze.getName();
                if (name.startsWith("assets/")) {
                    String relative = name.substring("assets/".length());
                    if (relative.isEmpty()) continue;
                    addEntry(entries, entryNames, new TEntry(
                            "assets/merged_plugins/" + safeId + "/" + relative,
                            readAll(zf.getInputStream(ze)), false));
                } else if (name.startsWith("lib/")) {
                    addEntry(entries, entryNames, new TEntry(name,
                            readAll(zf.getInputStream(ze)), true));
                }
            }

            meta.put("pluginType", "merged");
            meta.put("serviceClassName", entryClass);
            meta.put("entryClass", entryClass);
            meta.put("dexEntry", dexEntry);
            meta.put("assetsPath", "assets/merged_plugins/" + safeId + "/");
            meta.put("sourcePath", pluginFile.getAbsolutePath());
            return meta;
        }
    }

    private static void validateMergedPackage(ZipFile zf, File pluginFile) throws Exception {
        ZipEntry manifest = zf.getEntry("plugin.json");
        if (manifest == null) {
            throw new IllegalArgumentException("merged plugin missing plugin.json: " + pluginFile);
        }
        ZipEntry dex = zf.getEntry("classes.dex");
        if (dex == null || dex.isDirectory()) {
            throw new IllegalArgumentException("merged plugin missing classes.dex: " + pluginFile);
        }

        JSONObject meta = readJsonEntry(zf, "plugin.json");
        String pluginId = meta.optString("pluginId", "").trim();
        if (pluginId.isEmpty()) {
            throw new IllegalArgumentException("merged plugin missing pluginId: " + pluginFile);
        }
        String type = meta.optString("pluginType", "").trim();
        if (!"merged".equals(type)) {
            throw new IllegalArgumentException("merged plugin must declare pluginType=merged: "
                    + pluginFile);
        }
        String entryClass = meta.optString("serviceClassName",
                meta.optString("entryClass", "")).trim();
        if (entryClass.isEmpty()) {
            throw new IllegalArgumentException("merged plugin missing entryClass/serviceClassName: "
                    + pluginFile);
        }
        int protocolVersion = meta.optInt("protocolVersion", 1);
        if (protocolVersion > 1) {
            throw new IllegalArgumentException("unsupported merged plugin protocolVersion="
                    + protocolVersion + ": " + pluginFile);
        }

        Enumeration<? extends ZipEntry> entries = zf.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String name = entry.getName();
            if (name.contains("..") || name.startsWith("/") || name.startsWith("\\")) {
                throw new IllegalArgumentException("unsafe merged plugin entry: " + name);
            }
            if (entry.isDirectory()) {
                continue;
            }
            boolean allowed = "plugin.json".equals(name)
                    || "classes.dex".equals(name)
                    || (name.startsWith("assets/") && !name.equals("assets/"))
                    || isValidNativeLibEntry(name);
            if (!allowed) {
                throw new IllegalArgumentException("unsupported merged plugin entry: " + name
                        + " in " + pluginFile);
            }
        }
    }

    private static JSONObject readJsonEntry(ZipFile zf, String name) throws Exception {
        ZipEntry entry = zf.getEntry(name);
        if (entry == null) {
            throw new IllegalArgumentException("missing " + name);
        }
        String json = new String(readAll(zf.getInputStream(entry)), "UTF-8");
        return new JSONObject(json);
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

    private static String nextDexEntryName(Set<String> entryNames) {
        if (!entryNames.contains("classes.dex")) {
            return "classes.dex";
        }
        for (int i = 2; ; i++) {
            String name = "classes" + i + ".dex";
            if (!entryNames.contains(name)) {
                return name;
            }
        }
    }

    private static String safePathSegment(String value) {
        String safe = value == null ? "" : value.replaceAll("[^A-Za-z0-9._-]", "_");
        return safe.isEmpty() ? "plugin" : safe;
    }

    private static void addEntry(List<TEntry> entries, Set<String> entryNames, TEntry entry) {
        if (!entryNames.add(entry.name)) {
            throw new IllegalArgumentException("duplicate APK entry while injecting plugin: "
                    + entry.name);
        }
        entries.add(entry);
    }

    private static void removeEntry(List<TEntry> entries, Set<String> entryNames, String name) {
        for (Iterator<TEntry> it = entries.iterator(); it.hasNext(); ) {
            TEntry entry = it.next();
            if (name.equals(entry.name)) {
                it.remove();
            }
        }
        entryNames.remove(name);
    }

    private static JSONObject readPluginManifestFromApk(File apkFile) {
        try (ZipFile zf = new ZipFile(apkFile)) {
            ZipEntry entry = zf.getEntry("assets/plugin.json");
            if (entry == null) {
                return null;
            }
            String json = new String(readAll(zf.getInputStream(entry)), "UTF-8");
            return new JSONObject(json);
        } catch (Exception e) {
            return null;
        }
    }

    private static String safeAssetName(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "plugin.apk";
        }
        String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
        return safe.endsWith(".apk") ? safe : safe + ".apk";
    }

    private static String uniqueAssetName(String name, Set<String> usedNames) {
        if (usedNames.add(name)) {
            return name;
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; ; i++) {
            String candidate = base + "-" + i + ext;
            if (usedNames.add(candidate)) {
                return candidate;
            }
        }
    }

    // ---------- entry ----------

    private static class TEntry {
        final String name;
        final byte[] data;
        /** 非空表示这条来自模板 APK，写盘时才从 zip 里流式读取，避免整包进内存 */
        final String zipName;
        final boolean stored;

        TEntry(String n, byte[] d, boolean s) {
            name = n;
            data = d;
            zipName = null;
            stored = s;
        }

        TEntry(String n, String z, boolean s) {
            name = n;
            data = null;
            zipName = z;
            stored = s;
        }
    }

    // ---------- aligned ZIP write ----------

    private static void writeAlignedEntry(ZipOutputStream zos, CountingOutputStream cos,
                                           String name, byte[] data, boolean forceStored)
            throws IOException {
        boolean isStored = forceStored || isSoFile(name)
                || isResourceArsc(name) || isDexFile(name);

        ZipEntry entry = new ZipEntry(name);
        CRC32 crc = new CRC32();
        crc.update(data);

        // Determine alignment requirement
        int alignment = ZipAlignment.alignmentFor(name);

        // Apply alignment via extra field
        if (alignment > 0) {
            long dataPos = cos.getCount() + 30 + name.getBytes("UTF-8").length;
            int padding = ZipAlignment.paddingFor(dataPos, alignment);
            if (padding > 0) {
                entry.setExtra(ZipAlignment.extraField(padding));
            }
        }

        if (isStored) {
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(data.length);
            entry.setCompressedSize(data.length);
            entry.setCrc(crc.getValue());
        } else {
            entry.setMethod(ZipEntry.DEFLATED);
            entry.setSize(data.length);
            entry.setCrc(crc.getValue());
            entry.setCompressedSize(-1);  // use data descriptor
        }

        zos.putNextEntry(entry);
        zos.write(data);
        zos.closeEntry();
    }

    /** 与 writeAlignedEntry 同样的对齐规则，但内容从模板 zip 里流式拷贝，不整体读入内存。 */
    private static void writeAlignedFromZip(ZipOutputStream zos, CountingOutputStream cos,
                                            TEntry e, java.util.zip.ZipFile src) throws IOException {
        java.util.zip.ZipEntry source = src.getEntry(e.zipName);
        if (source == null) {
            Log.w(TAG, "模板里找不到条目: " + e.zipName);
            return;
        }

        boolean isStored = e.stored || isSoFile(e.name)
                || isResourceArsc(e.name) || isDexFile(e.name);

        ZipEntry entry = new ZipEntry(e.name);

        int alignment = ZipAlignment.alignmentFor(e.name);

        if (alignment > 0) {
            long dataPos = cos.getCount() + 30 + e.name.getBytes("UTF-8").length;
            int padding = ZipAlignment.paddingFor(dataPos, alignment);
            if (padding > 0) {
                entry.setExtra(ZipAlignment.extraField(padding));
            }
        }

        entry.setMethod(isStored ? ZipEntry.STORED : ZipEntry.DEFLATED);
        entry.setSize(source.getSize());
        entry.setCrc(source.getCrc());
        entry.setCompressedSize(isStored ? source.getSize() : -1);

        zos.putNextEntry(entry);
        try (java.io.InputStream in = src.getInputStream(source)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) {
                zos.write(buf, 0, n);
            }
        }
        zos.closeEntry();
    }


    private static boolean isSoFile(String n) { return n.endsWith(".so"); }
    private static boolean isDexFile(String n) { return n.endsWith(".dex"); }
    private static boolean isResourceArsc(String n) { return n.equals("resources.arsc"); }

    // ---------- counting stream ----------

    private static class CountingOutputStream extends FilterOutputStream {
        private long count;
        CountingOutputStream(OutputStream out) { super(out); }
        @Override public void write(int b) throws IOException { out.write(b); count++; }
        @Override public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len); count += len;
        }
        @Override public void flush() throws IOException { out.flush(); }
        long getCount() { return count; }
    }

    // ---------- file helpers ----------

    private static File resolveTemplate(Context context) throws IOException {
        File t = new File(context.getCacheDir(), "template.apk");
        try (InputStream in = context.getAssets().open("template.apk");
             FileOutputStream out = new FileOutputStream(t, false)) {
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
        return t;
    }

    private static File findCacert(Context context, File pythonHome) {
        String relPath = "usr/" + LIB_REL + "/certifi/cacert.pem";
        File c = new File(pythonHome.getParentFile(), relPath);
        if (c.exists()) return c;
        c = new File(context.getCacheDir(), "cacert.pem");
        if (!c.exists()) {
            try (InputStream in = context.getAssets().open("cacert/cacert.pem");
                 FileOutputStream out = new FileOutputStream(c)) {
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            } catch (IOException ignored) { return null; }
        }
        return c.exists() ? c : null;
    }

    private static Set<String> expandModuleRoots(Set<String> modules) {
        Set<String> expanded = new LinkedHashSet<>();
        if (modules == null) return expanded;
        for (String module : modules) {
            if (module == null) continue;
            String mod = module.trim();
            if (mod.isEmpty()) continue;
            expanded.add(mod);
            int dot = mod.indexOf('.');
            if (dot > 0) {
                expanded.add(mod.substring(0, dot));
            }
        }
        return expanded;
    }

    private static boolean addPythonModule(List<TEntry> entries, File rootDir, File dynloadDir,
                                           String assetBase, String mod, Set<String> addedPaths) {
        if (rootDir == null || !rootDir.exists() || mod == null || mod.trim().isEmpty()) {
            return false;
        }

        String relPath = mod.replace('.', File.separatorChar);
        String assetPath = mod.replace('.', '/');
        boolean packed = false;

        File pyFile = new File(rootDir, relPath + ".py");
        if (pyFile.exists()) {
            String zipPath = assetBase + "/" + assetPath + ".py";
            if (addedPaths.add(zipPath)) {
                entries.add(new TEntry(zipPath, readFile(pyFile), false));
            }
            packed = true;
        }

        File pkgDir = new File(rootDir, relPath);
        if (pkgDir.isDirectory()) {
            collectDir(entries, pkgDir, assetBase + "/" + assetPath, addedPaths);
            packed = true;
        }

        if (dynloadDir != null) {
            File soFile = findSoFile(dynloadDir, mod);
            if (soFile != null) {
                String zipPath = ASSETS_BASE + "/lib-dynload/" + soFile.getName();
                if (addedPaths.add(zipPath)) {
                    entries.add(new TEntry(zipPath, readFile(soFile), true));
                }
                packed = true;
            }
        }

        return packed;
    }

    private static Set<String> listAllModules(File stdlibDir, File sitePackagesDir) {
        Set<String> all = new HashSet<>();
        addTopLevelModules(all, stdlibDir, true);
        addTopLevelModules(all, sitePackagesDir, false);
        return all;
    }

    private static void addTopLevelModules(Set<String> all, File rootDir, boolean skipRuntimeDirs) {
        File[] fs = rootDir != null ? rootDir.listFiles() : null;
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (n.endsWith(".py")) {
                all.add(n.substring(0, n.length() - 3));
            } else if (f.isDirectory()
                    && !n.equals("__pycache__")
                    && (!skipRuntimeDirs || (!n.equals("lib-dynload") && !n.equals("site-packages")))) {
                all.add(n);
            }
        }
    }

    private static File findSoFile(File dd, String mod) {
        if (!dd.exists()) return null;
        File ex = new File(dd, mod + ".so");
        if (ex.exists()) return ex;
        File[] fs = dd.listFiles();
        if (fs == null) return null;
        String p1 = mod + ".", p2 = mod + "_";
        for (File f : fs) {
            String n = f.getName();
            if ((n.startsWith(p1) || n.startsWith(p2)) && n.endsWith(".so")) return f;
        }
        return null;
    }

    private static void collectDir(List<TEntry> entries, File dir,
                                    String base, Set<String> added) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (n.equals("__pycache__")) continue;
            String zp = base + "/" + n;
            if (f.isDirectory()) collectDir(entries, f, zp, added);
            else if (added.add(zp)) entries.add(new TEntry(zp, readFile(f), false));
        }
    }

    private static byte[] readFile(File f) {
        try (FileInputStream in = new FileInputStream(f)) { return readAll(in); }
        catch (IOException x) { Log.e(TAG, "read failed: " + f, x); return new byte[0]; }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
        return bos.toByteArray();
    }
}
