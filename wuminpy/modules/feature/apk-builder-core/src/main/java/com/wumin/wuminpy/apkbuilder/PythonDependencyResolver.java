package com.wumin.wuminpy.apkbuilder;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PythonDependencyResolver {
    private static final String TAG = "PythonDependencyResolver";
    private static final Pattern IMPORT_PATTERN = Pattern.compile(
            "(?m)^\\s*import\\s+([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*)");
    private static final Pattern FROM_IMPORT_PATTERN = Pattern.compile(
            "(?m)^\\s*from\\s+([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*)\\s+import\\s+");
    private static final int MAX_PARSED_FILES = 600;

    private final Context context;
    private final File pythonHome;
    private final PythonPackageScanner packageScanner = new PythonPackageScanner();

    public PythonDependencyResolver(Context context, File pythonHome) {
        this.context = context.getApplicationContext();
        this.pythonHome = pythonHome;
    }

    public DependencyScanResult scan(String scriptPath, Set<String> alwaysInclude) {
        Map<String, PythonPackageInfo> available = packageScanner.scan(pythonHome);
        Set<String> requireModules = ScriptAnalyzer.parseRequires(scriptPath);
        Set<String> literalDynamicModules = ScriptAnalyzer.parseDynamicImportRequires(scriptPath);
        Set<String> staticModules = ScriptAnalyzer.parseStaticImportRequires(scriptPath);
        requireModules = new LinkedHashSet<>(requireModules);
        requireModules.addAll(staticModules);
        boolean unknownDynamicImports = ScriptAnalyzer.hasUnknownDynamicImports(scriptPath);
        Set<String> analyzedModules = Collections.emptySet();
        boolean analysisUnavailable = false;
        List<String> warnings = new ArrayList<>();

        if (!unknownDynamicImports) {
            Set<String> analyzed = ScriptAnalyzer.analyze(scriptPath, pythonHome, alwaysInclude);
            if (analyzed == null) {
                analysisUnavailable = true;
                warnings.add("dependency analysis unavailable; full runtime will be used");
            } else {
                analyzedModules = analyzed;
            }
        } else {
            warnings.add("unknown dynamic import detected; full runtime will be used");
        }

        warnMissing(available, requireModules, warnings);
        warnMissing(available, literalDynamicModules, warnings);

        return new DependencyScanResult(available, alwaysInclude, analyzedModules,
                requireModules, literalDynamicModules, unknownDynamicImports,
                analysisUnavailable, warnings);
    }

    public ResolvedDependencySet resolve(PackageSelection selection, DependencyScanResult scan) {
        List<String> warnings = new ArrayList<>(scan.warnings);
        if (selection.mode == PackageSelection.Mode.FULL_RUNTIME || scan.shouldUseFullRuntime()) {
            return new ResolvedDependencySet(true, Collections.emptySet(), warnings);
        }

        LinkedHashSet<String> resolved = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        for (String module : selection.selectedModules) {
            addModule(module, resolved, queue, selection.excludedModules);
        }

        int parsedFiles = 0;
        while (!queue.isEmpty()) {
            String module = topLevel(queue.removeFirst());
            PythonPackageInfo info = scan.availablePackages.get(module);
            if (info == null || info.nativeExtension) continue;
            if (!info.path.exists()) continue;

            List<File> pyFiles = pythonFiles(info.path);
            for (File file : pyFiles) {
                if (++parsedFiles > MAX_PARSED_FILES) {
                    warnings.add("dependency closure scan stopped after " + MAX_PARSED_FILES
                            + " files; use full runtime if imports are missed");
                    return new ResolvedDependencySet(false, resolved, warnings);
                }
                for (String imported : parseImports(file)) {
                    String root = topLevel(imported);
                    if (scan.availablePackages.containsKey(root)) {
                        addModule(root, resolved, queue, selection.excludedModules);
                        addModule(imported, resolved, queue, selection.excludedModules);
                    }
                }
            }
        }

        return new ResolvedDependencySet(false, resolved, warnings);
    }

    private static void warnMissing(Map<String, PythonPackageInfo> available, Set<String> modules,
                                    List<String> warnings) {
        for (String module : modules) {
            String root = topLevel(module);
            if (!root.isEmpty() && !available.containsKey(root)) {
                warnings.add("module not found in runtime: " + module);
            }
        }
    }

    private static void addModule(String module, Set<String> resolved, Deque<String> queue,
                                  Set<String> excluded) {
        String root = topLevel(module);
        if (root.isEmpty() || excluded.contains(root)) return;
        if (resolved.add(root)) {
            queue.add(root);
        }
        if (!root.equals(module) && !excluded.contains(module) && resolved.add(module)) {
            queue.add(module);
        }
    }

    private static String topLevel(String module) {
        if (module == null) return "";
        String trimmed = module.trim();
        int dot = trimmed.indexOf('.');
        return dot > 0 ? trimmed.substring(0, dot) : trimmed;
    }

    private static List<File> pythonFiles(File path) {
        List<File> result = new ArrayList<>();
        collectPythonFiles(path, result);
        return result;
    }

    private static void collectPythonFiles(File file, List<File> result) {
        if (file == null || !file.exists()) return;
        if (file.isFile() && file.getName().endsWith(".py")) {
            result.add(file);
            return;
        }
        if (!file.isDirectory()) return;
        File[] children = file.listFiles();
        if (children == null) return;
        for (File child : children) {
            if ("__pycache__".equals(child.getName())) continue;
            collectPythonFiles(child, result);
        }
    }

    private static Set<String> parseImports(File pyFile) {
        LinkedHashSet<String> imports = new LinkedHashSet<>();
        String source;
        try {
            source = new String(Files.readAllBytes(pyFile.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Log.w(TAG, "cannot read python file: " + pyFile, e);
            return imports;
        }

        Matcher importMatcher = IMPORT_PATTERN.matcher(source);
        while (importMatcher.find()) {
            imports.add(importMatcher.group(1));
        }
        Matcher fromMatcher = FROM_IMPORT_PATTERN.matcher(source);
        while (fromMatcher.find()) {
            String module = fromMatcher.group(1);
            if (!module.startsWith(".")) {
                imports.add(module);
            }
        }
        return imports;
    }
}
