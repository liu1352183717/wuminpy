package com.wumin.wuminpy.apkbuilder;

import android.content.Context;
import java.io.File;

/**
 * Centralized Python path constants shared across ApkBuilder,
 * TemplateInflater, and ScriptAnalyzer.
 *
 * When upgrading Python, only PYTHON_VER needs to change.
 */
public final class PythonPaths {
    private PythonPaths() {}

    /** CPython version string used in directory paths. */
    public static final String PYTHON_VER = "python3.14";

    /** Relative lib path: lib/python3.14 */
    public static final String LIB_REL = "lib/" + PYTHON_VER;

    /** Relative lib-dynload path: lib/python3.14/lib-dynload */
    public static final String DYNLOAD_REL = LIB_REL + "/lib-dynload";

    /** Asset base path inside the APK: assets/python/lib/python3.14 */
    public static final String ASSETS_BASE = "assets/python/" + LIB_REL;

    /** Asset path for cacert: assets/python/lib/python3.14/certifi/cacert.pem */
    public static final String CACERT_ASSET = ASSETS_BASE + "/certifi/cacert.pem";

    /** Runtime Python home (after extraction): filesDir/usr */
    public static File pythonHome(Context context) {
        return new File(context.getFilesDir(), "usr");
    }

    /** Runtime stdlib dir: filesDir/usr/lib/python3.14 */
    public static File stdlibDir(Context context) {
        return new File(pythonHome(context), LIB_REL);
    }

    /** Runtime dynload dir: filesDir/usr/lib/python3.14/lib-dynload */
    public static File dynloadDir(Context context) {
        return new File(pythonHome(context), DYNLOAD_REL);
    }
}
