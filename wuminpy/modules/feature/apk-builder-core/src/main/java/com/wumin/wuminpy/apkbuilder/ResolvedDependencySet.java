package com.wumin.wuminpy.apkbuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class ResolvedDependencySet {
    public final boolean fullRuntime;
    public final Set<String> modules;
    public final List<String> warnings;

    public ResolvedDependencySet(boolean fullRuntime, Set<String> modules, List<String> warnings) {
        this.fullRuntime = fullRuntime;
        this.modules = Collections.unmodifiableSet(new LinkedHashSet<>(
                modules == null ? Collections.emptySet() : modules));
        this.warnings = Collections.unmodifiableList(new ArrayList<>(
                warnings == null ? Collections.emptyList() : warnings));
    }
}
