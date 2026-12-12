package com.example.plugin.network;

import android.app.Activity;
import android.os.Bundle;

/**
 * 透明唤醒 Activity — 绕过 ColorOS/OxygenOS 自启动管控。
 * 启动后立即 finish，用户无感知。
 */
public class WakeActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        finish();
    }
}
