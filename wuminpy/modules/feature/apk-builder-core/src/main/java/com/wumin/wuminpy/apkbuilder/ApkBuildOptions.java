package com.wumin.wuminpy.apkbuilder;

import com.wumin.core.plugin.PluginDescriptor;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class ApkBuildOptions {

    /** 唯一构造入口；不要再加重载构造器。 */
    public static Builder builder(String packageName, String appName, String versionName, int versionCode) {
        return new Builder(packageName, appName, versionName, versionCode);
    }
    public final String packageName;
    public final String appName;
    public final String versionName;
    public final int versionCode;
    public final List<File> bundledPlugins;
    public final List<PluginDescriptor> bundledPluginDescriptors;
    public final List<File> mergedPlugins;
    public final List<String> requestedPermissions;
    public final File outputDir;
    public final boolean obfuscateSource;

    /** 只由 Builder 构造；参数较多时不要再加重载构造器。 */
    private ApkBuildOptions(String packageName, String appName, String versionName, int versionCode,
                            List<File> bundledPlugins,
                            List<PluginDescriptor> bundledPluginDescriptors,
                            List<File> mergedPlugins,
                            List<String> requestedPermissions,
                            File outputDir,
                            boolean obfuscateSource) {
        this.packageName = packageName;
        this.appName = appName;
        this.versionName = versionName;
        this.versionCode = versionCode;
        this.bundledPlugins = bundledPlugins == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(bundledPlugins));
        this.bundledPluginDescriptors = bundledPluginDescriptors == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(bundledPluginDescriptors));
        this.mergedPlugins = mergedPlugins == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(mergedPlugins));
        this.requestedPermissions = requestedPermissions == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(requestedPermissions));
        this.outputDir = outputDir;
        this.obfuscateSource = obfuscateSource;
    }

    public static ApkBuildOptions defaults(String scriptName, String packageName) {
        String base = scriptName == null ? "script" : scriptName.replaceFirst("\\.py$", "");
        String appName = base.trim().isEmpty() ? "Python Script" : base;
        return builder(packageName, appName, "1.0", 1).build();
    }

    /** 不可变构建器：复制传入列表，避免调用方后续修改影响构建参数。 */
    public static final class Builder {
        private final String packageName;
        private final String appName;
        private final String versionName;
        private final int versionCode;
        private List<File> bundledPlugins = Collections.emptyList();
        private List<PluginDescriptor> bundledPluginDescriptors = Collections.emptyList();
        private List<File> mergedPlugins = Collections.emptyList();
        private List<String> requestedPermissions = Collections.emptyList();
        private File outputDir;
        private boolean obfuscateSource;

        private Builder(String packageName, String appName, String versionName, int versionCode) {
            this.packageName = packageName;
            this.appName = appName;
            this.versionName = versionName;
            this.versionCode = versionCode;
        }

        public Builder bundledPlugins(List<File> value) {
            this.bundledPlugins = value == null ? Collections.emptyList() : value;
            return this;
        }

        public Builder bundledPluginDescriptors(List<PluginDescriptor> value) {
            this.bundledPluginDescriptors = value == null ? Collections.emptyList() : value;
            return this;
        }

        public Builder mergedPlugins(List<File> value) {
            this.mergedPlugins = value == null ? Collections.emptyList() : value;
            return this;
        }

        public Builder requestedPermissions(List<String> value) {
            this.requestedPermissions = value == null ? Collections.emptyList() : value;
            return this;
        }

        public Builder outputDir(File value) {
            this.outputDir = value;
            return this;
        }

        public Builder obfuscateSource(boolean value) {
            this.obfuscateSource = value;
            return this;
        }

        public ApkBuildOptions build() {
            return new ApkBuildOptions(packageName, appName, versionName, versionCode,
                    bundledPlugins, bundledPluginDescriptors, mergedPlugins,
                    requestedPermissions, outputDir, obfuscateSource);
        }
    }

    public static boolean isValidPackageName(String packageName) {
        if (packageName == null) return false;
        String value = packageName.trim();
        if (value.length() < 3 || !value.contains(".")) return false;
        String[] parts = value.split("\\.");
        for (String part : parts) {
            if (part.isEmpty()) return false;
            char first = part.charAt(0);
            if (!(first >= 'a' && first <= 'z') && !(first >= 'A' && first <= 'Z')) return false;
            for (int i = 1; i < part.length(); i++) {
                char c = part.charAt(i);
                boolean ok = (c >= 'a' && c <= 'z')
                        || (c >= 'A' && c <= 'Z')
                        || (c >= '0' && c <= '9')
                        || c == '_';
                if (!ok) return false;
            }
        }
        return true;
    }

    public static String packageFromScriptName(String scriptName) {
        String base = scriptName == null ? "script" : scriptName.replaceFirst("\\.py$", "");
        base = base.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "");
        if (base.isEmpty()) base = "script";
        if (base.charAt(0) >= '0' && base.charAt(0) <= '9') base = "s" + base;
        return "com.wumin.script." + base;
    }
}
