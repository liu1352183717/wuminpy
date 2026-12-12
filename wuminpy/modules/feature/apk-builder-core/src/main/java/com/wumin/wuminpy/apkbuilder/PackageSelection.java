package com.wumin.wuminpy.apkbuilder;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public final class PackageSelection {
    public enum Mode {
        MINIMAL,
        RECOMMENDED,
        FULL_RUNTIME
    }

    public final Mode mode;
    public final Set<String> selectedModules;
    public final Set<String> excludedModules;

    public PackageSelection(Mode mode, Set<String> selectedModules, Set<String> excludedModules) {
        this.mode = mode == null ? Mode.RECOMMENDED : mode;
        this.selectedModules = immutableSet(selectedModules);
        this.excludedModules = immutableSet(excludedModules);
    }

    public static PackageSelection recommended(DependencyScanResult scan) {
        LinkedHashSet<String> modules = new LinkedHashSet<>();
        modules.addAll(scan.alwaysIncludeModules);
        modules.addAll(scan.analyzedModules);
        modules.addAll(scan.requireModules);
        modules.addAll(scan.literalDynamicModules);
        return new PackageSelection(
                scan.shouldUseFullRuntime() ? Mode.FULL_RUNTIME : Mode.RECOMMENDED,
                modules,
                Collections.emptySet());
    }

    private static Set<String> immutableSet(Set<String> input) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(
                input == null ? Collections.emptySet() : input));
    }
}
