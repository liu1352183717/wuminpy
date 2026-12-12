package com.wumin.wuminpy;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.wumin.wuminpy.drawer.DrawerMenuConfig;

import org.junit.Test;

public class DrawerSwitchActionTableTest {
    @Test
    public void everySwitchHasOneAction() {
        int[] ids = {
                DrawerMenuConfig.ID_PERM_OVERLAY,
                DrawerMenuConfig.ID_PERM_STORAGE,
                DrawerMenuConfig.ID_PERM_ACCESSIBILITY,
                DrawerMenuConfig.ID_PERM_FOREGROUND,
                DrawerMenuConfig.ID_PERM_BATTERY,
                DrawerMenuConfig.ID_PERM_BACKGROUND_POPUP,
                DrawerMenuConfig.ID_FLOATING,
                DrawerMenuConfig.ID_NOTIFICATION,
                DrawerMenuConfig.ID_THEME_FOLLOW_SYSTEM,
                DrawerMenuConfig.ID_THEME_LIGHT,
                DrawerMenuConfig.ID_THEME_NIGHT,
                DrawerMenuConfig.ID_DEV_REMOTE,
                DrawerMenuConfig.ID_DEV_USB,
                DrawerMenuConfig.ID_DEV_WAKELOCK
        };
        for (int id : ids) assertTrue(DrawerSwitchHandler.hasAction(id));
        assertFalse(DrawerSwitchHandler.hasAction(DrawerMenuConfig.ID_DEV_TUTORIAL));
    }

    @Test
    public void permissionSwitchesAreMarked() {
        assertTrue(DrawerSwitchHandler.isPermissionAction(DrawerMenuConfig.ID_PERM_STORAGE));
        assertTrue(DrawerSwitchHandler.isPermissionAction(DrawerMenuConfig.ID_PERM_ACCESSIBILITY));
        assertFalse(DrawerSwitchHandler.isPermissionAction(DrawerMenuConfig.ID_FLOATING));
        assertFalse(DrawerSwitchHandler.isPermissionAction(DrawerMenuConfig.ID_THEME_LIGHT));
    }
}
