package com.wumin.ui;

import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.res.Configuration;

/** Tracks configuration only while a UI event sink is attached. */
public final class UiConfigurationObserver implements ComponentCallbacks {
    private final Runnable dispatch;
    private Context application;

    public UiConfigurationObserver(Runnable dispatch) {
        this.dispatch = dispatch;
    }

    // Called under the owning host's event lock.
    public void attach(Context context) {
        if (application != null) return;
        application = context.getApplicationContext();
        application.registerComponentCallbacks(this);
    }

    public void detach() {
        if (application == null) return;
        application.unregisterComponentCallbacks(this);
        application = null;
    }

    @Override public void onConfigurationChanged(Configuration config) {
        // Re-read the host resources on the script thread. A virtual display
        // can have different metrics from the application configuration.
        dispatch.run();
    }

    @Override public void onLowMemory() {}
}
