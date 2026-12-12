package com.wumin.core.ui.accent;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

/** Tracks live activities so a theme change can recreate them without restarting the task. */
public final class ThemeReloader {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Entry> LIVE = new ArrayList<>();

    private ThemeReloader() {
    }

    /** 一个登记项：要重建的活 Activity，以及它是否愿意被重建。 */
    private static final class Entry {
        final WeakReference<Activity> ref;
        final boolean reload;

        Entry(Activity activity, boolean reload) {
            this.ref = new WeakReference<>(activity);
            this.reload = reload;
        }
    }

    /**
     * 登记一个活着的页面。
     *
     * @param reloadOnThemeChange 全屏自绘页（终端、脚本 UI 宿主）传 false：它们自己画背景，
     *                            重建会打断正在跑的任务，配色切换时宁可让它们保持原样。
     */
    public static void register(Activity activity, boolean reloadOnThemeChange) {
        synchronized (LIVE) {
            LIVE.add(new Entry(activity, reloadOnThemeChange));
        }
    }

    public static void unregister(Activity activity) {
        synchronized (LIVE) {
            LIVE.removeIf(entry -> {
                Activity a = entry.ref.get();
                return a == null || a == activity;
            });
        }
    }

    /** Recreate every live activity on the main thread; the top one becomes visible with new theme. */
    public static void recreateAll() {
        MAIN.post(() -> {
            List<Activity> targets = new ArrayList<>();
            synchronized (LIVE) {
                LIVE.removeIf(entry -> entry.ref.get() == null);
                for (Entry entry : LIVE) {
                    Activity a = entry.ref.get();
                    if (entry.reload && a != null && !a.isFinishing() && !a.isDestroyed()) {
                        targets.add(a);
                    }
                }
            }
            for (Activity a : targets) {
                a.recreate();
            }
        });
    }
}
