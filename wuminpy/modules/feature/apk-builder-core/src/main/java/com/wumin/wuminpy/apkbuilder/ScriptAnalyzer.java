package com.wumin.wuminpy.apkbuilder;

import android.content.Context;
import android.util.Log;

import com.wumin.python.PythonRunner;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Analyze Python script dependencies via process-local modulefinder.
 * Also parses {@code # @require: pkg1, pkg2} annotations from the script
 * so that bridge packages using dynamic imports (like JavaClass()) are
 * guaranteed to be included.
 */
public class ScriptAnalyzer {
    private static final String TAG = "ScriptAnalyzer";
    private static final Pattern DYNAMIC_IMPORT_CALL = Pattern.compile(
            "\\b(?:importlib\\.import_module|__import__)\\s*\\(");
    private static final Pattern DYNAMIC_LITERAL_IMPORT = Pattern.compile(
            "\\b(?:importlib\\.import_module|__import__)\\s*\\(\\s*['\"]" +
                    "([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*)" +
                    "['\"]");
    private static final Pattern WUMIN_UI_IMPORT = Pattern.compile(
            "(?m)^\\s*(?:import\\s+wumin_ui(?:\\.|\\s|$)|from\\s+wumin_ui(?:\\.|\\s+import\\s+))");
    private static final Pattern WUMIN_UI2_IMPORT = Pattern.compile(
            "(?m)^\\s*(?:import\\s+wumin_ui2(?:\\.|\\s|$)|from\\s+wumin_ui2(?:\\.|\\s+import\\s+))");
    private static final Pattern STATIC_IMPORT = Pattern.compile(
            "(?m)^\\s*import\\s+([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*)");
    private static final Pattern STATIC_FROM_IMPORT = Pattern.compile(
            "(?m)^\\s*from\\s+([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*)\\s+import\\s+([^\\n#]+)");

    private static final String ANALYZER_TEMPLATE =
            "import sys, modulefinder, json\n" +
            "RESULT_FILE = '__RESULT_FILE__'\n" +
            "finder = modulefinder.ModuleFinder()\n" +
            "__PRESET_IMPORTS__\n" +
            "finder.run_script('__SCRIPT_PATH__')\n" +
            "result = []\n" +
            "for name, mod in sorted(finder.modules.items()):\n" +
            "    if mod.__file__:\n" +
            "        result.append(name)\n" +
            "for name in sorted(sys.modules):\n" +
            "    m = sys.modules[name]\n" +
            "    spec = getattr(m, '__spec__', None)\n" +
            "    if spec and spec.origin and 'lib-dynload' in (spec.origin or ''):\n" +
            "        result.append('SO:' + spec.name)\n" +
            "with open(RESULT_FILE, 'w') as f:\n" +
            "    json.dump(result, f)\n";

    /** Parse @require annotations from script source. */
    public static Set<String> parseRequires(String scriptPath) {
        Set<String> requires = new LinkedHashSet<>();
        try {
            List<String> lines = Files.readAllLines(new File(scriptPath).toPath(),
                    StandardCharsets.UTF_8);
            for (String line : lines) {
                String trimmed = line.trim();
                // Match: # @require: pkg1, pkg2, ...
                if (trimmed.startsWith("# @require:")) {
                    String deps = trimmed.substring("# @require:".length()).trim();
                    for (String pkg : deps.split(",")) {
                        pkg = pkg.trim();
                        if (!pkg.isEmpty()) requires.add(pkg);
                    }
                }
                // Stop scanning after non-comment / non-empty line (heuristic end of header)
                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) break;
            }
        } catch (IOException e) {
            Log.w(TAG, "Cannot read script for @require: " + scriptPath, e);
        }
        return requires;
    }

    /** Parse literal dynamic imports such as importlib.import_module("pkg.name"). */
    public static Set<String> parseDynamicImportRequires(String scriptPath) {
        Set<String> requires = new LinkedHashSet<>();
        String source = readSource(scriptPath);
        if (source.isEmpty()) return requires;

        Matcher matcher = DYNAMIC_LITERAL_IMPORT.matcher(source);
        while (matcher.find()) {
            String mod = matcher.group(1);
            if (mod != null && !mod.trim().isEmpty()) {
                requires.add(mod.trim());
            }
        }
        return requires;
    }

    /** Parse top-level static imports from the entry script. */
    public static Set<String> parseStaticImportRequires(String scriptPath) {
        Set<String> requires = new LinkedHashSet<>();
        String source = readSource(scriptPath);
        if (source.isEmpty()) return requires;

        Matcher importMatcher = STATIC_IMPORT.matcher(source);
        while (importMatcher.find()) {
            addImportedModule(requires, importMatcher.group(1));
        }

        Matcher fromMatcher = STATIC_FROM_IMPORT.matcher(source);
        while (fromMatcher.find()) {
            String base = fromMatcher.group(1);
            addImportedModule(requires, base);
            String names = fromMatcher.group(2);
            if (names == null) continue;
            for (String rawName : names.split(",")) {
                String name = rawName.trim();
                int asIndex = name.indexOf(" as ");
                if (asIndex > 0) {
                    name = name.substring(0, asIndex).trim();
                }
                if (name.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                    addImportedModule(requires, base + "." + name);
                }
            }
        }

        return requires;
    }

    /**
     * True when the script uses dynamic import with a non-literal argument.
     * In that case modulefinder can miss dependencies, so the builder should
     * prefer a full runtime package over a broken minimal APK.
     */
    public static boolean hasUnknownDynamicImports(String scriptPath) {
        String source = readSource(scriptPath);
        if (source.isEmpty()) return false;

        int calls = 0;
        Matcher callMatcher = DYNAMIC_IMPORT_CALL.matcher(source);
        while (callMatcher.find()) calls++;

        int literals = 0;
        Matcher literalMatcher = DYNAMIC_LITERAL_IMPORT.matcher(source);
        while (literalMatcher.find()) literals++;

        return calls > literals;
    }

    /** Read bridge_packages.json and return bridge packages required for this script. */
    public static Set<String> loadBridgeAlwaysInclude(Context context, String scriptPath) {
        Set<String> pkgs = new LinkedHashSet<>();
        boolean uiScript = isUiScript(scriptPath);
        boolean ui2Script = isUi2Script(scriptPath);
        try {
            InputStream in = context.getAssets().open("bridge_packages.json");
            String json = new String(readAll(in), StandardCharsets.UTF_8);
            JSONObject root = new JSONObject(json);
            JSONObject packages = root.getJSONObject("packages");
            Iterator<String> it = packages.keys();
            while (it.hasNext()) {
                String name = it.next();
                JSONObject pkg = packages.getJSONObject(name);
                if ("host_only".equals(pkg.optString("scope", ""))) {
                    continue;
                }
                if (pkg.optBoolean("always_include", false)) {
                    if ("wumin_ui".equals(name) && (!uiScript || ui2Script)) {
                        continue;
                    }
                    if ("wumin_ui2".equals(name) && !ui2Script) {
                        continue;
                    }
                    pkgs.add(name);
                    // Also include subpackages
                    JSONArray subs = pkg.optJSONArray("subpackages");
                    if (subs != null) {
                        for (int i = 0; i < subs.length(); i++) pkgs.add(subs.getString(i));
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not load bridge_packages.json, using built-in defaults", e);
            // Hardcoded fallback
            pkgs.add("wumin");
            if (ui2Script) pkgs.add("wumin_ui2");
            else if (uiScript) pkgs.add("wumin_ui");
        }
        return pkgs;
    }

    private static boolean isUiScript(String scriptPath) {
        if (scriptPath == null) return false;
        File script = new File(scriptPath);
        return script.getName().endsWith(".ui.py")
                || script.getName().endsWith(".ui2.py")
                || WUMIN_UI_IMPORT.matcher(readSource(scriptPath)).find()
                || WUMIN_UI2_IMPORT.matcher(readSource(scriptPath)).find();
    }

    private static boolean isUi2Script(String scriptPath) {
        if (scriptPath == null) return false;
        File script = new File(scriptPath);
        return script.getName().endsWith(".ui2.py")
                || WUMIN_UI2_IMPORT.matcher(readSource(scriptPath)).find();
    }

    /**
     * Analyze script dependencies.
     * Null return means analysis failed; caller should use full stdlib.
     */
    public static Set<String> analyze(String scriptPath, File pythonHome,
                                       Set<String> alwaysInclude) {
        Set<String> modules = new LinkedHashSet<>(alwaysInclude);

        try {
            File parentDir = pythonHome.getParentFile();
            File resultFile = new File(parentDir, "_analyzer_result.json");
            resultFile.delete();

            File analyzerFile = new File(parentDir, "_analyzer.py");

            StringBuilder presetImports = new StringBuilder();
            for (String mod : alwaysInclude) {
                if (!mod.contains(".") && !mod.startsWith("_")) {
                    presetImports.append("try: finder.import_hook('")
                            .append(mod)
                            .append("')\nexcept: pass\n");
                }
            }

            String code = ANALYZER_TEMPLATE
                    .replace("__RESULT_FILE__", resultFile.getAbsolutePath())
                    .replace("__SCRIPT_PATH__", scriptPath)
                    .replace("__PRESET_IMPORTS__", presetImports.toString());

            Files.write(analyzerFile.toPath(), code.getBytes(StandardCharsets.UTF_8));

            PythonRunner.runFileNative(
                    pythonHome.getAbsolutePath(),
                    new String[]{analyzerFile.getAbsolutePath()},
                    com.wumin.core.AppContext.get(),
                    false);

            if (resultFile.exists()) {
                String json = new String(Files.readAllBytes(resultFile.toPath()));
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    String entry = arr.getString(i).trim();
                    if (entry.isEmpty()) continue;
                    if (entry.startsWith("SO:")) {
                        modules.add(entry.substring(3));
                    } else {
                        modules.add(entry);
                    }
                }
                resultFile.delete();
                Log.i(TAG, "analysis done: " + modules.size() + " modules");
            } else {
                Log.w(TAG, "analyzer produced no result, fallback to full stdlib");
                return null;
            }

            analyzerFile.delete();
        } catch (Exception e) {
            Log.e(TAG, "dependency analysis failed, fallback to full stdlib", e);
            return null;
        }

        return modules;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static String readSource(String scriptPath) {
        try {
            return new String(Files.readAllBytes(new File(scriptPath).toPath()),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            Log.w(TAG, "Cannot read script source: " + scriptPath, e);
            return "";
        }
    }

    private static void addImportedModule(Set<String> modules, String module) {
        if (module == null) return;
        String value = module.trim();
        if (!value.isEmpty()) {
            modules.add(value);
        }
    }
}
