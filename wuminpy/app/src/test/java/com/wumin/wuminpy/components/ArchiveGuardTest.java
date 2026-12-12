package com.wumin.wuminpy.components;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ArchiveGuardTest {

    @Test
    public void acceptsNormalEntries() {
        assertTrue(ArchiveGuard.isSafeEntry("lib/libonnxruntime.so"));
        assertTrue(ArchiveGuard.isSafeEntry("android-ndk-r29/toolchains/llvm"));
        assertTrue(ArchiveGuard.isSafeEntry("file.txt"));
    }

    @Test
    public void rejectsAbsolutePaths() {
        assertFalse(ArchiveGuard.isSafeEntry("/etc/passwd"));
        assertFalse(ArchiveGuard.isSafeEntry("\\windows\\system32"));
        assertFalse(ArchiveGuard.isSafeEntry("C:/temp/x"));
    }

    @Test
    public void rejectsTraversal() {
        assertFalse(ArchiveGuard.isSafeEntry("../evil.txt"));
        assertFalse(ArchiveGuard.isSafeEntry("a/../../evil.txt"));
        assertFalse(ArchiveGuard.isSafeEntry("ok/../evil.txt"));
        assertFalse(ArchiveGuard.isSafeEntry("a\\..\\evil.txt"));
        assertFalse(ArchiveGuard.isSafeEntry(".."));
    }

    @Test
    public void rejectsEmptyOrNull() {
        assertFalse(ArchiveGuard.isSafeEntry(""));
        assertFalse(ArchiveGuard.isSafeEntry("   "));
        assertFalse(ArchiveGuard.isSafeEntry(null));
    }
}
