package com.wumin.python;

import android.content.Context;
import android.content.ContextWrapper;
import android.view.WindowManager;

public class ScriptContextWrapper extends ContextWrapper {
    private ScriptWindowManager spyWindowManager;

    public ScriptContextWrapper(Context base) {
        super(base);
    }

    @Override
    public Object getSystemService(String name) {
        // 🚨 拦截对 WindowManager 的获取
        if (Context.WINDOW_SERVICE.equals(name)) {
            if (spyWindowManager == null) {
                // 获取真实的 WindowManager，并给它套上间谍外壳
                WindowManager realWm = (WindowManager) super.getSystemService(name);
                spyWindowManager = new ScriptWindowManager(realWm);
            }
            return spyWindowManager; // 把间谍交出去！
        }
        return super.getSystemService(name);
    }

    // 供 Service 调用的收尸接口
    public void cleanupZombies() {
        if (spyWindowManager != null) {
            spyWindowManager.forceCleanup();
        }
    }
}