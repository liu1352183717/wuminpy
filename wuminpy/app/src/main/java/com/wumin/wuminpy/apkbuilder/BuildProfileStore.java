package com.wumin.wuminpy.apkbuilder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public final class BuildProfileStore {
    public static final String PROJECT_CONFIG = "wumin_project.json";
    public static final String BUILD_REPORT = "build-report.json";

    private BuildProfileStore() {}

    public static boolean isProjectDir(File dir) {
        return dir != null && dir.isDirectory() && new File(dir, PROJECT_CONFIG).isFile();
    }

    public static File singleBuildConfig(File scriptFile) {
        String name = scriptFile.getName();
        return new File(scriptFile.getParentFile(), "." + name + ".build.json");
    }

    public static Profile loadForScript(File scriptFile) {
        JSONObject root = defaultRoot(false, scriptFile.getName());
        return new Profile(false, null, scriptFile, null, root);
    }

    public static Profile loadForProject(File projectDir) {
        File config = new File(projectDir, PROJECT_CONFIG);
        JSONObject root = readJson(config);
        if (root == null) {
            root = defaultRoot(true, projectDir.getName());
        }
        String entry = root.optString("entry", "main.py");
        File entryFile = new File(projectDir, entry);
        return new Profile(true, projectDir, entryFile, config, root);
    }

    public static File createProject(File parentDir, String name) throws Exception {
        File projectDir = new File(parentDir, name);
        if (!projectDir.mkdir()) {
            throw new IllegalStateException("project directory already exists or cannot be created");
        }

        File main = new File(projectDir, "main.py");
        writeText(main, "print('Hello from WuminPy project')\n");

        JSONObject root = defaultRoot(true, name);
        root.put("entry", "main.py");
        writeJson(new File(projectDir, PROJECT_CONFIG), root);
        return projectDir;
    }

    private static JSONObject defaultRoot(boolean project, String baseName) {
        String cleanName = baseName == null ? "script" : baseName.replaceFirst("\\.py$", "");
        JSONObject build = new JSONObject();
        try {
            build.put("packageName", ApkBuildOptions.packageFromScriptName(cleanName));
            build.put("appName", cleanName.trim().isEmpty() ? "Python Script" : cleanName);
            build.put("versionName", "1.0");
            build.put("pythonPackageMode", "RECOMMENDED");
            build.put("obfuscateSource", false);
            build.put("permissions", new JSONArray());
            build.put("pythonModules", new JSONArray());
            build.put("plugins", new JSONArray());

            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("type", project ? "wuminpy-project" : "wuminpy-build");
            root.put("build", build);
            return root;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static JSONObject readJson(File file) {
        if (file == null || !file.isFile()) return null;
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return new JSONObject(out.toString("UTF-8"));
        } catch (Exception ignored) {
            return null;
        }
    }

    public static void writeJson(File file, JSONObject json) throws Exception {
        writeText(file, json.toString(2));
    }

    private static void writeText(File file, String text) throws Exception {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static final class Profile {
        public final boolean project;
        public final File projectDir;
        public final File entryFile;
        public final File configFile;
        public final JSONObject root;

        Profile(boolean project, File projectDir, File entryFile, File configFile, JSONObject root) {
            this.project = project;
            this.projectDir = projectDir;
            this.entryFile = entryFile;
            this.configFile = configFile;
            this.root = root;
        }

        public JSONObject build() {
            JSONObject build = root.optJSONObject("build");
            if (build == null) {
                build = new JSONObject();
                try { root.put("build", build); } catch (Exception ignored) {}
            }
            return build;
        }

        public String getString(String key, String fallback) {
            return build().optString(key, fallback);
        }

        public boolean getBoolean(String key, boolean fallback) {
            return build().optBoolean(key, fallback);
        }

        public List<String> getStringList(String key) {
            JSONArray array = build().optJSONArray(key);
            List<String> result = new ArrayList<>();
            if (array == null) return result;
            for (int i = 0; i < array.length(); i++) {
                String value = array.optString(i, null);
                if (value != null && !value.trim().isEmpty()) result.add(value);
            }
            return result;
        }

        public void setString(String key, String value) {
            try { build().put(key, value); } catch (Exception ignored) {}
        }

        public void setBoolean(String key, boolean value) {
            try { build().put(key, value); } catch (Exception ignored) {}
        }

        public void setStringList(String key, Collection<String> values) {
            JSONArray array = new JSONArray();
            if (values != null) {
                for (String value : values) {
                    if (value != null && !value.trim().isEmpty()) array.put(value);
                }
            }
            try { build().put(key, array); } catch (Exception ignored) {}
        }

        public void save() throws Exception {
            if (!project || configFile == null) return;
            writeJson(configFile, root);
        }

        public File reportFile() {
            if (project && projectDir != null) return new File(projectDir, BUILD_REPORT);
            return null;
        }
    }
}
