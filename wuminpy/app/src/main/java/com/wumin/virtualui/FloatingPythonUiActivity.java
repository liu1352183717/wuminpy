package com.wumin.virtualui;

import com.wumin.ui.PythonUIActivity;

/**
 * 宿主「悬浮界面」调试专用的 PythonUIActivity 子类：唯一区别是 manifest 里套了对话框主题
 * （android:theme=@style/Theme.Wuminpy.FloatingUi，windowIsFloating + windowIsTranslucent）。
 *
 * <p>必须有这个真实 Activity 子类（活动主题要在清单里声明才会生效；activity-alias 的 theme
 * 经实测被 manifest merger 丢掉、ActivityRecord 仍用目标的 NoActionBar 主题）。它继承
 * PythonUIActivity → BaseHostActivity，沿用全部统一宿主逻辑（生命周期事件、脚本线程、回收）。
 * 不新增行为，只是换主题。</p>
 */
public class FloatingPythonUiActivity extends PythonUIActivity {
}
