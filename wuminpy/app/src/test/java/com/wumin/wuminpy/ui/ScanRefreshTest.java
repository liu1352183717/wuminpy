package com.wumin.wuminpy.ui;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class ScanRefreshTest {
    @Test public void changeBeforePublicationTriggersOneFollowUp() {
        ScanRefresh scan = new ScanRefresh();
        assertFalse(scan.changed());
        assertFalse(scan.changed());
        assertTrue(scan.complete());
        assertFalse(scan.changed());
    }

    @Test public void changesAfterPublicationAreCoalesced() {
        ScanRefresh scan = new ScanRefresh();
        assertFalse(scan.complete());
        assertTrue(scan.changed());
        assertFalse(scan.changed());
    }
}
