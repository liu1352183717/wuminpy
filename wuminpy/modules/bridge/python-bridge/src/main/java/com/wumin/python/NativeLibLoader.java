package com.wumin.python;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 运行时加载 native（.so）库。
 *
 * <p>从 {@link DexLoader} 拆出：DexLoader 负责「类」从哪加载（dex/jar/apk →
 * ClassLoader），本类负责「native 库」从哪加载（文件路径 / 库名 / 从 APK 内
 * 按 ABI 抽取）。两者的失败模式与排查手段完全不同（ClassNotFound vs
 * UnsatisfiedLinkError），放在一起看代码时容易混。
 *
 * <p>抽取目录与 DexLoader 的 dex 优化目录分开：{@code files/native_libs/<abi>/}。
 */
public final class NativeLibLoader {

    private static File nativeLibDir;

    private NativeLibLoader() {
    }

    private static synchronized File libDirFor(String abi) {
        if (nativeLibDir == null) {
            nativeLibDir = new File(com.wumin.core.AppContext.get().getFilesDir(), "native_libs");
        }
        File dir = abi == null || abi.isEmpty() ? nativeLibDir : new File(nativeLibDir, abi);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    /** 从文件路径加载 .so。 */
    public static void loadLibrary(String path) {
        System.load(DexLoader.resolvePath(path));
    }

    /** 按库名加载 .so（走 Android 标准搜索路径）。 */
    public static void loadLibraryName(String name) {
        System.loadLibrary(name);
    }

    /**
     * 从 ZIP/APK 里抽指定 ABI 的 .so 到私有目录并加载。
     *
     * <p>已存在的同名文件不覆盖：重复抽取会把正在被映射的 .so 写成半截文件。
     */
    public static void loadNativeLibsFromZip(String zipPath, String abi) {
        String abs = DexLoader.resolvePath(zipPath);
        File libDir = libDirFor(abi);

        try (ZipFile zf = new ZipFile(abs)) {
            Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.startsWith("lib/" + abi + "/") && name.endsWith(".so") && !entry.isDirectory()) {
                    String libName = name.substring(name.lastIndexOf('/') + 1);
                    File dest = new File(libDir, libName);
                    if (!dest.exists()) {
                        try (InputStream in = zf.getInputStream(entry);
                             FileOutputStream out = new FileOutputStream(dest)) {
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                        }
                    }
                    System.load(dest.getAbsolutePath());
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to extract native libs from " + abs, e);
        }
    }
}
