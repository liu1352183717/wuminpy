package com.wumin.python;

import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.Display;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public class ScriptWindowManager implements WindowManager {
    private final WindowManager realWm;
    // 🌟 账本：记录这个脚本添加的所有 View
    private final List<View> myViews = new CopyOnWriteArrayList<>();

    public ScriptWindowManager(WindowManager realWm) {
        this.realWm = realWm;
    }

    @Override
    public void addView(View view, ViewGroup.LayoutParams params) {
        realWm.addView(view, params); // 真干活
        myViews.add(view);            // 偷偷记账
    }

    @Override
    public void removeView(View view) {
        realWm.removeView(view);
        myViews.remove(view);
    }

    @Override
    public void updateViewLayout(View view, ViewGroup.LayoutParams params) {
        realWm.updateViewLayout(view, params);
    }

    @Override
    public void removeViewImmediate(View view) {
        realWm.removeViewImmediate(view);
        myViews.remove(view);
    }

    @Override
    public Display getDefaultDisplay() {
        return realWm.getDefaultDisplay();
    }

    // 🌟 杀招：一键清理名下所有 View
    public void forceCleanup() {
        for (View v : myViews) {
            try {
                realWm.removeView(v); // 强制从屏幕上拔掉
            } catch (Exception e) {
                // 忽略已经被移除或异常的 View
            }
        }
        myViews.clear();
    }
}