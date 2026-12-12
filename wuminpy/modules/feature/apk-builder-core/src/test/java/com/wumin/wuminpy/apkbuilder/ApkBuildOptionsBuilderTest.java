package com.wumin.wuminpy.apkbuilder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class ApkBuildOptionsBuilderTest {
    @Test
    public void builderKeepsAllFields() {
        File output = new File("build");
        File plugin = new File("plugin.apk");
        ApkBuildOptions options = ApkBuildOptions.builder("com.example.demo", "Demo", "2.0", 7)
                .bundledPlugins(Arrays.asList(plugin))
                .requestedPermissions(Arrays.asList("android.permission.INTERNET"))
                .outputDir(output)
                .obfuscateSource(true)
                .build();
        assertEquals("com.example.demo", options.packageName);
        assertEquals("Demo", options.appName);
        assertEquals("2.0", options.versionName);
        assertEquals(7, options.versionCode);
        assertEquals(1, options.bundledPlugins.size());
        assertEquals(1, options.requestedPermissions.size());
        assertEquals(output, options.outputDir);
        assertTrue(options.obfuscateSource);
    }

    @Test
    public void builderCopiesMutableLists() {
        List<String> permissions = new ArrayList<>(Arrays.asList("a"));
        ApkBuildOptions options = ApkBuildOptions.builder("com.example.demo", "Demo", "1.0", 1)
                .requestedPermissions(permissions)
                .build();
        permissions.add("b");
        assertEquals(1, options.requestedPermissions.size());
    }

    @Test
    public void builderToleratesNullLists() {
        ApkBuildOptions options = ApkBuildOptions.builder("com.example.demo", "Demo", "1.0", 1)
                .bundledPlugins(null)
                .mergedPlugins(null)
                .requestedPermissions(null)
                .build();
        assertTrue(options.bundledPlugins.isEmpty());
        assertTrue(options.mergedPlugins.isEmpty());
        assertTrue(options.requestedPermissions.isEmpty());
        assertNull(options.outputDir);
    }
}
