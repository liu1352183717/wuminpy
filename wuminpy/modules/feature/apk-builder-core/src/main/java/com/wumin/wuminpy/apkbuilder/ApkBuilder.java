package com.wumin.wuminpy.apkbuilder;

import android.content.Context;
import android.os.Environment;
import android.util.Log;

import java.io.*;
import java.util.*;

/**
 * Orchestrates: dependency analysis -> template inflation -> APK signing.
 *
 * ALWAYS_INCLUDE is split into:
 * - STD_LIB_CORE: essential Python stdlib modules (always needed)
 * - Bridge packages: loaded from bridge_packages.json at runtime
 *   (wumin_ui is included only for UI scripts or explicit imports)
 * - Script @require annotations: parsed by ScriptAnalyzer
 */
public class ApkBuilder {
    private static final String TAG = "ApkBuilder";

    /** Core Python stdlib modules that every APK needs. */
    static final Set<String> STD_LIB_CORE = new HashSet<>(Arrays.asList(
            "encodings", "codecs", "io", "abc", "os", "sys", "importlib",
            "site", "collections", "functools", "itertools", "types", "warnings",
            "traceback", "json", "re", "posixpath", "genericpath", "stat",
            "_collections_abc", "_sitebuiltins", "_android_support",
            "threading", "_thread", "_weakrefset", "_contextvars",
            "weakref", "time", "atexit", "enum",
            "reprlib", "collections.abc", "copyreg", "contextlib",
            "operator", "_operator", "keyword", "heapq", "math", "errno",
            "signal", "_signal", "uuid",
            "linecache", "tokenize", "token", "textwrap",
            "string", "shlex", "fnmatch", "ntpath", "copy",
            "ast", "_ast", "inspect", "dis", "opcode", "_opcode",
            "dataclasses", "pprint", "pickle", "_pickle", "struct", "_struct",
            "base64", "hashlib", "_hashlib", "random", "bisect", "binascii",
            "logging", "pathlib", "urllib", "datetime",
            "subprocess", "shutil", "tempfile", "zipfile", "tarfile",
            "socket", "_socket", "select", "selectors", "ssl", "_ssl",
            "email", "http", "xml", "html", "csv", "unittest"
    ));

    private final Context context;
    private final File pythonHome;
    private final BridgePackagePolicy bridgePolicy;

    public ApkBuilder(Context context) {
        this.context = context.getApplicationContext();
        this.pythonHome = PythonPaths.pythonHome(context);
        this.bridgePolicy = BridgePackagePolicy.load(this.context);
    }

    /** Build the complete ALWAYS_INCLUDE set: stdlib core + bridge packages + @require deps. */
    private Set<String> buildAlwaysInclude(String scriptPath) {
        Set<String> all = new LinkedHashSet<>();

        // 1. Core stdlib
        all.addAll(STD_LIB_CORE);

        // 2. Bridge packages from manifest (wumin, plus wumin_ui when needed)
        all.addAll(ScriptAnalyzer.loadBridgeAlwaysInclude(context, scriptPath));

        // 3. Script @require annotations (e.g. # @require: wumin_ai)
        Set<String> scriptRequires = ScriptAnalyzer.parseRequires(scriptPath);
        if (!scriptRequires.isEmpty()) {
            all.addAll(scriptRequires);
            Log.i(TAG, "@require deps from script: " + scriptRequires);
        }

        Set<String> dynamicRequires = ScriptAnalyzer.parseDynamicImportRequires(scriptPath);
        if (!dynamicRequires.isEmpty()) {
            all.addAll(dynamicRequires);
            Log.i(TAG, "literal dynamic import deps from script: " + dynamicRequires);
        }

        Set<String> staticRequires = ScriptAnalyzer.parseStaticImportRequires(scriptPath);
        if (!staticRequires.isEmpty()) {
            all.addAll(staticRequires);
        }

        return all;
    }

    public DependencyScanResult scanDependencies(String scriptPath) {
        Set<String> alwaysInclude = buildAlwaysInclude(scriptPath);
        PythonDependencyResolver resolver = new PythonDependencyResolver(context, pythonHome);
        return resolver.scan(scriptPath, alwaysInclude);
    }

    public ResolvedDependencySet resolveDependencies(DependencyScanResult scan,
                                                     PackageSelection selection) {
        PythonDependencyResolver resolver = new PythonDependencyResolver(context, pythonHome);
        PackageSelection chosen = selection;
        if (chosen == null && scan != null) {
            chosen = PackageSelection.recommended(scan);
        }
        if (scan == null) {
            return new ResolvedDependencySet(true, Collections.emptySet(),
                    Collections.singletonList("dependency scan unavailable"));
        }
        return resolver.resolve(chosen, scan);
    }

    public File build(String scriptPath, String outputName, String packageName,
                      BuildCallback callback) throws Exception {
        return build(scriptPath, outputName,
                ApkBuildOptions.defaults(new File(scriptPath).getName(), packageName),
                callback);
    }

    public File build(String scriptPath, String outputName, ApkBuildOptions options,
                      BuildCallback callback) throws Exception {
        return build(scriptPath, outputName, options, null, null, callback);
    }

    public File build(String scriptPath, String outputName, ApkBuildOptions options,
                      DependencyScanResult scan, PackageSelection selection,
                      BuildCallback callback) throws Exception {
        callback.onProgress("analyzing dependencies...");
        if (options == null || !ApkBuildOptions.isValidPackageName(options.packageName)) {
            throw new IllegalArgumentException("invalid package name");
        }

        DependencyScanResult actualScan = scan != null ? scan : scanDependencies(scriptPath);
        validateStandalonePackagePolicy(actualScan);
        ResolvedDependencySet resolved = resolveDependencies(actualScan, selection);
        Set<String> modules = resolved.fullRuntime
                ? fullRuntimeModules(actualScan)
                : bridgePolicy.filterHostOnly(resolved.modules);
        validateStandaloneModules(modules);

        callback.onProgress(modules != null
                ? "need " + modules.size() + " modules"
                : (actualScan.unknownDynamicImports
                        ? "full runtime (dynamic imports)"
                        : "full runtime (analysis unavailable)"));
        for (String warning : resolved.warnings) {
            callback.onProgress("warning: " + warning);
        }

        callback.onProgress("packing...");
        File cacheDir = context.getCacheDir();
        String baseName = outputName.replaceAll("\\.apk$", "");
        File unsignedApk = new File(cacheDir, baseName + "_unsigned.apk");

        TemplateInflater.inflate(context, scriptPath, modules, pythonHome, unsignedApk,
                options);
        callback.onProgress("APK generated (" + (unsignedApk.length() / 1024) + " KB)");

        callback.onProgress("signing...");
        File keystore = new File(context.getFilesDir(), "apkbuilder.keystore");
        File outDir = resolveOutputDir(options, new File(scriptPath));
        File signedApk = new File(outDir, outputName);

        try {
            ApkSigner.sign(unsignedApk, signedApk, keystore);
            long diff = signedApk.length() - unsignedApk.length();
            callback.onProgress("signed +" + (diff / 1024) + " KB (V1+V2+V3)");
        } catch (Exception e) {
            callback.onProgress("signing failed: " + e.getMessage() + ", using unsigned");
            if (signedApk.exists()) signedApk.delete();
            if (!unsignedApk.renameTo(signedApk)) {
                copyFile(unsignedApk, signedApk);
            }
        }
        unsignedApk.delete();

        callback.onProgress("done! " + signedApk.getAbsolutePath());
        return signedApk;
    }

    private void validateStandalonePackagePolicy(DependencyScanResult scan) {
        if (scan == null) return;
        LinkedHashSet<String> detected = new LinkedHashSet<>();
        detected.addAll(scan.alwaysIncludeModules);
        detected.addAll(scan.requireModules);
        detected.addAll(scan.literalDynamicModules);
        detected.addAll(scan.analyzedModules);
        validateStandaloneModules(detected);
    }

    private void validateStandaloneModules(Set<String> modules) {
        Set<String> hostOnly = bridgePolicy.findHostOnly(modules);
        if (hostOnly.isEmpty()) return;
        String first = hostOnly.iterator().next();
        throw new IllegalArgumentException(bridgePolicy.errorFor(first));
    }

    private Set<String> fullRuntimeModules(DependencyScanResult scan) {
        LinkedHashSet<String> modules = new LinkedHashSet<>();
        if (scan == null || scan.availablePackages == null) {
            return modules;
        }

        for (String module : scan.availablePackages.keySet()) {
            modules.add(module);
        }
        modules.addAll(scan.alwaysIncludeModules);
        modules.addAll(scan.requireModules);
        modules.addAll(scan.literalDynamicModules);
        return bridgePolicy.filterHostOnly(modules);
    }

    private File resolveOutputDir(ApkBuildOptions options, File scriptFile) throws IOException {
        if (options != null && options.outputDir != null) {
            return ensureWritableDir(options.outputDir);
        }
        if (scriptFile != null && scriptFile.getParentFile() != null) {
            try {
                return ensureWritableDir(scriptFile.getParentFile());
            } catch (IOException ignored) {
                // Fall back to the legacy public output directory below.
            }
        }
        File ext = Environment.getExternalStorageDirectory();
        if (ext != null) {
            File dir = new File(ext, "WuminPy");
            try {
                return ensureWritableDir(dir);
            } catch (IOException ignored) {
                // Use internal storage as the final fallback.
            }
        }
        File internal = new File(context.getFilesDir(), "built_apks");
        return ensureWritableDir(internal);
    }

    private static File ensureWritableDir(File dir) throws IOException {
        if (dir == null) {
            throw new IOException("output directory is null");
        }
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("cannot create output directory: " + dir.getAbsolutePath());
        }
        if (!dir.isDirectory()) {
            throw new IOException("output path is not a directory: " + dir.getAbsolutePath());
        }
        File probe = File.createTempFile(".wuminpy", ".tmp", dir);
        if (!probe.delete()) {
            probe.deleteOnExit();
        }
        return dir;
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
    }

    public interface BuildCallback {
        void onProgress(String msg);
    }
}
