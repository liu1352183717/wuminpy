package com.wumin.python;

import android.content.Context;
import android.os.Build;

import dalvik.system.DexClassLoader;

import com.wumin.core.AppConfig;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Runtime loader for external dex/jar/so/apk files.
 * Exposed to Python via the wumin bridge (JavaClass("com.wumin.python.DexLoader")).
 */
@SuppressWarnings("JniMissingFunction")
public class DexLoader {

    private static File optDir;

    private static final Map<String, ClassLoader> loaders = new HashMap<>();

    public static void init(Context context) {
        ensureInit(context);
    }

    private static void ensureInit(Context context) {
        if (optDir == null) {
            optDir = new File(context.getFilesDir(), "dex_opt");
            optDir.mkdirs();
        }
    }

    private static void ensureInit() {
        if (optDir == null) {
            ensureInit(com.wumin.core.AppContext.get());
        }
    }

    // ---- dex / jar ----

    /** Load a .dex or .jar and return its ClassLoader. */
    public static ClassLoader loadDex(String path) {
        ensureInit();
        String abs = resolvePath(path);
        ensureReadOnlyDex(new File(abs));
        ClassLoader cached = loaders.get(abs);
        if (cached != null) return cached;

        ClassLoader parent = DexLoader.class.getClassLoader();
        // On API 26+ use the parent that includes the app classpath
        ClassLoader cl = new DexClassLoader(abs, optDir.getAbsolutePath(), null, parent);
        loaders.put(abs, cl);
        return cl;
    }

    /** Remove a cached ClassLoader so next loadDex creates a fresh one. */
    public static void unloadDex(String path) {
        loaders.remove(resolvePath(path));
    }

    /** Clear all cached ClassLoaders and the optimized dex directory. */
    public static void clearAll() {
        ensureInit();
        loaders.clear();
        if (optDir != null && optDir.exists()) {
            for (File f : optDir.listFiles()) f.delete();
        }
    }

    /** Load a .dex or .jar and return all class names found inside. */
    public static List<String> listDexClasses(String path) {
        List<String> names = new ArrayList<>();
        String abs = resolvePath(path);
        try {
            dalvik.system.DexFile df = new dalvik.system.DexFile(abs);
            Enumeration<String> entries = df.entries();
            while (entries.hasMoreElements()) names.add(entries.nextElement());
            df.close();
        } catch (Exception e) {
            throw new RuntimeException("Failed to list classes in " + abs, e);
        }
        return names;
    }

    /** Load a .dex or .jar, then load a specific class from it by name. */
    public static Class<?> loadClass(String dexPath, String className) {
        try {
            return loadDex(dexPath).loadClass(className);
        } catch (ClassNotFoundException e) {
            throw new RuntimeException("Class not found: " + className + " in " + dexPath, e);
        }
    }

    /** Create an instance of a class loaded from dex, using a no-arg constructor. */
    public static Object newInstance(String dexPath, String className) {
        try {
            return loadClass(dexPath, className).getDeclaredConstructor().newInstance();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** Create an instance with constructor arguments, choosing the overload by argument types. */
    public static Object newInstanceWithArgs(String dexPath, String className, Object... args) {
        Object[] safeArgs = args == null ? new Object[0] : args;
        try {
            Class<?> c = loadClass(dexPath, className);
            Constructor<?> ctor = resolveConstructor(c, safeArgs);
            ctor.setAccessible(true);
            return ctor.newInstance(ArgumentConverter.convertArguments(ctor, safeArgs));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** Package-private for unit tests: choose the best constructor by argument types. */
    static Constructor<?> resolveConstructor(Class<?> c, Object[] args) throws NoSuchMethodException {
        Object[] safeArgs = args == null ? new Object[0] : args;
        Constructor<?> best = null;
        int bestScore = -1;
        for (Constructor<?> ctor : c.getDeclaredConstructors()) {
            int score = MethodMatcher.calculateScore(ctor, safeArgs);
            if (score > bestScore) {
                bestScore = score;
                best = ctor;
            }
        }
        if (best == null) {
            throw new NoSuchMethodException("No constructor with " + safeArgs.length
                    + " args in " + c.getName());
        }
        return best;
    }

    // ---- .so 兼容入口 ----
    // native 库加载已移到 NativeLibLoader。但 Python 侧 wumin/loader.py 一直是
    // 按 "com.wumin.python.DexLoader" 取类并调 loadLibrary/loadLibraryName，
    // 直接删会让现有脚本的 loader.load_so() 失效。这里保留委托，新增代码
    // 请直接用 NativeLibLoader。

    /** @deprecated 用 {@link NativeLibLoader#loadLibrary(String)}。 */
    @Deprecated
    public static void loadLibrary(String path) {
        NativeLibLoader.loadLibrary(path);
    }

    /** @deprecated 用 {@link NativeLibLoader#loadLibraryName(String)}。 */
    @Deprecated
    public static void loadLibraryName(String name) {
        NativeLibLoader.loadLibraryName(name);
    }

    /** @deprecated 用 {@link NativeLibLoader#loadNativeLibsFromZip(String, String)}。 */
    @Deprecated
    public static void loadNativeLibsFromZip(String zipPath, String abi) {
        NativeLibLoader.loadNativeLibsFromZip(zipPath, abi);
    }

    // ---- APK ----

    /** Load classes and native libs from an APK. Returns the ClassLoader. */
    public static ClassLoader loadApk(String apkPath) {
        ensureInit();
        String abs = resolvePath(apkPath);
        ensureReadOnlyDex(new File(abs));
        ClassLoader cached = loaders.get(abs);
        if (cached != null) return cached;

        // Extract native libs first (if any)
        try {
            NativeLibLoader.loadNativeLibsFromZip(abs, Build.SUPPORTED_ABIS[0]);
        } catch (Exception ignored) {
            // APK may not contain native libs
        }

        ClassLoader cl = new DexClassLoader(abs, optDir.getAbsolutePath(), null,
                DexLoader.class.getClassLoader());
        loaders.put(abs, cl);
        return cl;
    }

    private static void ensureReadOnlyDex(File file) {
        if (file == null || !file.exists()) return;
        file.setWritable(false, false);
        file.setReadable(true, false);
    }

    /** Get the package name and version from an APK file. */
    public static Map<String, String> getApkInfo(String apkPath) {
        Map<String, String> info = new HashMap<>();
        String abs = resolvePath(apkPath);
        try {
            android.content.pm.PackageManager pm =
                    com.wumin.core.AppContext.get().getPackageManager();
            android.content.pm.PackageInfo pi = pm.getPackageArchiveInfo(abs, 0);
            if (pi != null) {
                info.put("packageName", pi.packageName);
                info.put("versionName", pi.versionName);
                info.put("versionCode", String.valueOf(pi.versionCode));
                if (pi.applicationInfo != null) {
                    info.put("appName", pm.getApplicationLabel(pi.applicationInfo).toString());
                }
            }
        } catch (Exception e) {
            info.put("error", e.getMessage());
        }
        return info;
    }

    // ---- reflection helpers for use from Python ----

    /** Get a list of all public method names of a class. */
    public static List<String> getMethods(Class<?> clazz) {
        List<String> names = new ArrayList<>();
        for (Method m : clazz.getMethods()) names.add(m.getName());
        return names;
    }

    /** Get a list of all public field names of a class. */
    public static List<String> getFields(Class<?> clazz) {
        List<String> names = new ArrayList<>();
        for (Field f : clazz.getFields()) names.add(f.getName());
        return names;
    }

    /** Get a static field value. */
    public static Object getFieldValue(Class<?> clazz, String fieldName) {
        try {
            return clazz.getField(fieldName).get(null);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** Call a static method, choosing the overload by argument types. */
    public static Object callStaticMethod(Class<?> clazz, String methodName, Object... args) {
        Object[] safeArgs = args == null ? new Object[0] : args;
        try {
            Method m = resolveStaticMethod(clazz, methodName, safeArgs);
            m.setAccessible(true);
            return m.invoke(null, ArgumentConverter.convertArguments(m, safeArgs));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }


    /** Package-private for unit tests: choose the best static method by argument types. */
    static Method resolveStaticMethod(Class<?> clazz, String methodName, Object[] args)
            throws NoSuchMethodException {
        Object[] safeArgs = args == null ? new Object[0] : args;
        Method best = null;
        int bestScore = -1;
        for (Method m : clazz.getMethods()) {
            if (!m.getName().equals(methodName) || m.isBridge()
                    || !Modifier.isStatic(m.getModifiers())) {
                continue;
            }
            int score = MethodMatcher.calculateScore(m, safeArgs);
            if (score > bestScore) {
                bestScore = score;
                best = m;
            }
        }
        if (best == null) {
            throw new NoSuchMethodException("Static method not found: " + methodName
                    + " with " + safeArgs.length + " args in " + clazz.getName());
        }
        return best;
    }

    // ---- internal ----

    /** 路径解析：包内共享给 {@link NativeLibLoader}。 */
    static String resolvePath(String path) {
        // If already absolute and exists, use as-is
        File f = new File(path);
        if (f.isAbsolute() && f.exists()) return f.getAbsolutePath();

        // Try common locations
        String[] prefixes = {
                "/sdcard/",
                AppConfig.getScriptDirPath() + File.separator,
                "/data/data/com.wumin.wuminpy/files/",
                "/data/data/com.wumin.wuminpy/files/usr/",
        };
        for (String prefix : prefixes) {
            File candidate = new File(prefix + path);
            if (candidate.exists()) return candidate.getAbsolutePath();
        }
        // Best effort: prepend pyscripts
        return new File(AppConfig.getScriptDirFile(), path).getAbsolutePath();
    }
}
