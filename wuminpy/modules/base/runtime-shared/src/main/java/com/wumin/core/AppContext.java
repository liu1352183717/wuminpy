// AppContext.java
package com.wumin.core;

import android.content.Context;

public class AppContext {
    private static Context sApplicationContext;

    public static void init(Context context) {
        sApplicationContext = context.getApplicationContext();
    }

    public static Context get() {
        if (sApplicationContext == null) {
            throw new IllegalStateException("AppContext not initialized");
        }
        return sApplicationContext;
    }
}