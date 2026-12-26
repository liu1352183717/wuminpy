package com.wumin.merminal

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BusyboxLinksTest {
    @Test fun acceptsCommandsButNeverTheExecutableOrAPath() {
        for (name in listOf("ls", "sha256sum", "[", "[[", "run-parts", "mkfs.ext2")) {
            assertTrue(name, BusyboxLinks.validName(name))
        }
        for (name in listOf("busybox", ".", "..", "", "../ls", "Invalid argument")) {
            assertFalse(name, BusyboxLinks.validName(name))
        }
    }

    @Test fun onlyMigratesNativeLinkOwnedByThisPackage() {
        fun legacy(path: String) = BusyboxLinks.legacyTarget(File(path), "com.wumin.test")
        assertTrue(legacy("/data/app/com.wumin.test-old/lib/arm64/libbusybox.so"))
        assertFalse(legacy("/data/app/com.wumin.test.other/lib/arm64/libbusybox.so"))
        assertFalse(legacy("/data/app/com.wumin.test-old/lib/arm64/libbusybox.so.bak"))
        assertFalse(legacy("/other/busybox-tools/ls"))
        assertFalse(legacy("/usr/bin/busybox"))
    }
}
