package com.wumin.automation;

import com.wumin.logger.AppLog;

import java.lang.reflect.Method;

public final class InspectorBridge {
    private static final String TAG = "InspectorBridge";
    private static final String INSPECTOR_CLASS = "com.wumin.automation.InspectorManager";

    public interface InspectorListener {
        void onStateChanged(boolean isInspecting);
    }

    private InspectorBridge() {
    }

    public static boolean isAvailable() {
        return findInspectorClass() != null;
    }

    public static boolean start(InspectorListener listener) {
        Class<?> clazz = findInspectorClass();
        if (clazz == null) {
            return false;
        }
        try {
            Method method = clazz.getMethod("start", InspectorListener.class);
            method.invoke(null, listener);
            return true;
        } catch (Exception e) {
            AppLog.w(TAG, "start inspector failed", e);
            return false;
        }
    }

    public static boolean stop() {
        Class<?> clazz = findInspectorClass();
        if (clazz == null) {
            return false;
        }
        try {
            Method method = clazz.getMethod("stop");
            method.invoke(null);
            return true;
        } catch (Exception e) {
            AppLog.w(TAG, "stop inspector failed", e);
            return false;
        }
    }

    public static boolean startAndWait(InspectorListener listener, long timeoutMs) {
        Class<?> clazz = findInspectorClass();
        if (clazz == null) {
            return false;
        }
        try {
            Method method = clazz.getMethod("startAndWait", InspectorListener.class, long.class);
            Object result = method.invoke(null, listener, timeoutMs);
            return result instanceof Boolean && (Boolean) result;
        } catch (Exception e) {
            AppLog.w(TAG, "start inspector failed", e);
            return false;
        }
    }

    public static boolean stopAndWait(long timeoutMs) {
        Class<?> clazz = findInspectorClass();
        if (clazz == null) {
            return false;
        }
        try {
            Method method = clazz.getMethod("stopAndWait", long.class);
            Object result = method.invoke(null, timeoutMs);
            return result instanceof Boolean && (Boolean) result;
        } catch (Exception e) {
            AppLog.w(TAG, "stop inspector failed", e);
            return false;
        }
    }

    public static boolean isInspecting() {
        Class<?> clazz = findInspectorClass();
        if (clazz == null) {
            return false;
        }
        try {
            Method method = clazz.getMethod("isInspecting");
            Object result = method.invoke(null);
            return result instanceof Boolean && (Boolean) result;
        } catch (Exception e) {
            AppLog.w(TAG, "query inspector failed", e);
            return false;
        }
    }

    private static Class<?> findInspectorClass() {
        try {
            return Class.forName(INSPECTOR_CLASS);
        } catch (ClassNotFoundException e) {
            return null;
        }
    }
}
