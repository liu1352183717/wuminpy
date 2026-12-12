package com.wumin.wuminpy.plugin;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 用户手动放行插件的状态管理测试。 */
public class PluginTrustTest {

    @Test
    public void defaultIsNotTrusted() {
        assertFalse(PluginTrust.isApproved("com.example.never_approved"));
        assertFalse(PluginTrust.isApproved(null));
    }

    @Test
    public void approveAndRevoke() {
        PluginTrust.approve("com.example.a");
        assertTrue(PluginTrust.isApproved("com.example.a"));

        PluginTrust.revoke("com.example.a");
        assertFalse(PluginTrust.isApproved("com.example.a"));
    }

    @Test
    public void approvingNullIsIgnored() {
        PluginTrust.approve(null);
        assertFalse(PluginTrust.isApproved(null));
    }
}
