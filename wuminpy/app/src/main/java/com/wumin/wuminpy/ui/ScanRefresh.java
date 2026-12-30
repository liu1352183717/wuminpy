package com.wumin.wuminpy.ui;

/** One watch per scan. FileObserver and the UI thread race to schedule one follow-up. */
final class ScanRefresh {
    private boolean complete;
    private boolean changed;

    synchronized boolean changed() {
        if (changed) return false;
        changed = true;
        return complete;
    }

    synchronized boolean complete() {
        if (complete) return false;
        complete = true;
        return changed;
    }
}
