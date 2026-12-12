package com.example.plugin.installedhello;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 插件自身的调试 Activity。
 * 启动此 Activity 表示插件 APK 已正确安装。
 * 实际的插件功能由 HelloPluginService 提供，由宿主通过 AIDL 调用。
 */
public class MainActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        layout.setPadding(48, 48, 48, 48);
        layout.setBackgroundColor(Color.parseColor("#1A1A2E"));

        TextView title = new TextView(this);
        title.setText("Installed APK Hello Plugin");
        title.setTextSize(20);
        title.setTextColor(Color.WHITE);
        title.setPadding(0, 0, 0, 16);
        layout.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        String[][] rows = {
                {"插件 ID", "com.example.installed_hello"},
                {"版本", "1.0.0"},
                {"类型", "apk_native (独立安装, AIDL IPC)"},
                {"包名", getPackageName()},
                {"进程 ID", String.valueOf(android.os.Process.myPid())},
                {"", ""},
                {"状态", "等待宿主激活..."},
                {"", ""},
                {"说明", "此插件由宿主 App 通过 PackageManager"},
                {"", "自动发现并 bindService 后激活。"},
                {"", "所有功能通过 AIDL 接口调用。"},
        };

        for (String[] row : rows) {
            LinearLayout rowLayout = new LinearLayout(this);
            rowLayout.setOrientation(LinearLayout.HORIZONTAL);
            rowLayout.setPadding(0, 4, 0, 4);

            TextView label = new TextView(this);
            label.setText(row[0]);
            label.setTextSize(13);
            label.setTextColor(Color.parseColor("#888888"));
            label.setMinWidth(240);
            rowLayout.addView(label);

            TextView value = new TextView(this);
            value.setText(row[1]);
            value.setTextSize(13);
            value.setTextColor(Color.parseColor("#E0E0E0"));
            rowLayout.addView(value);

            layout.addView(rowLayout);
        }

        setContentView(layout);
    }
}
