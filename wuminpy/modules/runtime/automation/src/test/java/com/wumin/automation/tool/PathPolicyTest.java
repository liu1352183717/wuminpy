package com.wumin.automation.tool;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PathPolicyTest {

    private static final String FILES = "/data/user/0/com.wumin.wuminpy/files";

    @Test
    public void allowsSdcard() {
        assertTrue(PathPolicy.isAllowed("/sdcard", FILES));
        assertTrue(PathPolicy.isAllowed("/sdcard/Download/a.txt", FILES));
        assertTrue(PathPolicy.isAllowed("/storage/emulated/0/DCIM/x.jpg", FILES));
    }

    @Test
    public void allowsAppFiles() {
        assertTrue(PathPolicy.isAllowed(FILES, FILES));
        assertTrue(PathPolicy.isAllowed(FILES + "/home/tools/a.py", FILES));
    }

    @Test
    public void rejectsOutside() {
        assertFalse(PathPolicy.isAllowed("/data/data/com.other/files/x", FILES));
        assertFalse(PathPolicy.isAllowed("/sdcardx/a", FILES));
        assertFalse(PathPolicy.isAllowed(FILES + "x/a", FILES));
        assertFalse(PathPolicy.isAllowed("/system/etc/hosts", FILES));
    }

    @Test
    public void rejectsNull() {
        assertFalse(PathPolicy.isAllowed(null, FILES));
        assertFalse(PathPolicy.isAllowed("/sdcard/a", null));
    }
}
