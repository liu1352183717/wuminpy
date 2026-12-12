package com.wumin.wuminpy.apkbuilder;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;

public final class DependencyScanResult {
    public final Map<String, PythonPackageInfo> availablePackages;
    public final Set<String> alwaysIncludeModules;
    public final Set<String> analyzedModules;
    public final Set<String> requireModules;
    public final Set<String> literalDynamicModules;
    public final boolean unknownDynamicImports;
    public final boolean analysisUnavailable;
    public final List<String> warnings;

    public DependencyScanResult(Map<String, PythonPackageInfo> availablePackages,
                                Set<String> alwaysIncludeModules,
                                Set<String> analyzedModules,
                                Set<String> requireModules,
                                Set<String> literalDynamicModules,
                                boolean unknownDynamicImports,
                                boolean analysisUnavailable,
                                List<String> warnings) {
        this.availablePackages = Collections.unmodifiableMap(new LinkedHashMap<>(availablePackages));
        this.alwaysIncludeModules = immutableSet(alwaysIncludeModules);
        this.analyzedModules = immutableSet(analyzedModules);
        this.requireModules = immutableSet(requireModules);
        this.literalDynamicModules = immutableSet(literalDynamicModules);
        this.unknownDynamicImports = unknownDynamicImports;
        this.analysisUnavailable = analysisUnavailable;
        this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
    }

    public boolean shouldUseFullRuntime() {
        return unknownDynamicImports || analysisUnavailable;
    }

    private static Set<String> immutableSet(Set<String> input) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(input));
    }
}
