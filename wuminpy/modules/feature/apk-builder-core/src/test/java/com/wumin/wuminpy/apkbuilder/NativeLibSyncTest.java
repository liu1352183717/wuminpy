package com.wumin.wuminpy.apkbuilder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNotNull;

import java.io.File;
import java.nio.file.Files;

import org.junit.Test;

/** 独立模板自带的 native 桥必须与宿主预编译产物逐字节一致，防止旧 .so 被打包。 */
public class NativeLibSyncTest {
    private static File findRepoRoot() {
        File dir = new File(System.getProperty("user.dir")).getAbsoluteFile();
        while (dir != null) {
            File host = new File(dir, "python/src/main/jniLibs/arm64-v8a/libwuminpy.so");
            File template = new File(dir, "standalone-template/jniLibs/arm64-v8a/libwuminpy.so");
            if (host.isFile() && template.isFile()) {
                return dir;
            }
            dir = dir.getParentFile();
        }
        return null;
    }

    @Test
    public void standaloneTemplateUsesSameNativeBridge() throws Exception {
        File root = findRepoRoot();
        assertNotNull("找不到 wuminpy 仓库根目录（含两处 libwuminpy.so）", root);
        byte[] host = Files.readAllBytes(
                new File(root, "python/src/main/jniLibs/arm64-v8a/libwuminpy.so").toPath());
        byte[] template = Files.readAllBytes(
                new File(root, "standalone-template/jniLibs/arm64-v8a/libwuminpy.so").toPath());
        assertArrayEquals("standalone-template 的 libwuminpy.so 与宿主不一致", host, template);
    }
}
