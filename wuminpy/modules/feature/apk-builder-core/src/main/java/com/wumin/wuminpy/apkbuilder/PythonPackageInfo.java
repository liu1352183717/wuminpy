package com.wumin.wuminpy.apkbuilder;

import java.io.File;

public final class PythonPackageInfo {
    public static final String SOURCE_STDLIB = "stdlib";
    public static final String SOURCE_SITE_PACKAGES = "site-packages";
    public static final String SOURCE_WUMIN_RUNTIME = "wumin-runtime";
    public static final String SOURCE_NATIVE_EXTENSION = "native-extension";

    public final String name;
    public final String source;
    public final File path;
    public final long sizeBytes;
    public final boolean nativeExtension;
    public final boolean required;

    public PythonPackageInfo(String name, String source, File path,
                             long sizeBytes, boolean nativeExtension, boolean required) {
        this.name = name;
        this.source = source;
        this.path = path;
        this.sizeBytes = sizeBytes;
        this.nativeExtension = nativeExtension;
        this.required = required;
    }
}
