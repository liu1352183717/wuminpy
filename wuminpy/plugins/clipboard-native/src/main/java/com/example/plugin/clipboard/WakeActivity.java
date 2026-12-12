package com.example.plugin.clipboard;

import android.app.Activity;
import android.os.Bundle;

/**
 * 透明唤醒 Activity — 解决 ColorOS/OxygenOS 对从未启动过的应用
 * 禁止 bindService 的限制。
 *
 * 宿主在 bindService 前启动此 Activity，ColorOS 即认为该应用"已被用户使用"，
 * 后续 bindService 即可成功。此 Activity 启动后立即 finish，用户无感知。
 */
public class WakeActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 立即结束，用户不可见
        finish();
    }
}
