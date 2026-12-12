package com.wumin.wuminpy;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.os.Bundle;

import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.wumin.wuminpy.drawer.DrawerAdapter;
import com.wumin.wuminpy.drawer.DrawerDividerItemDecoration;
import com.wumin.wuminpy.drawer.DrawerMenuConfig;
import com.wumin.wuminpy.drawer.DrawerMenuItem;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 侧边抽屉：构建菜单、恢复开关状态、保存展开状态。
 *
 * 从 MainActivity 抽出来，Activity 只需要知道"点了哪一项要跳哪"。
 */
public final class DrawerController {

    public interface Host {
        void onNavigate(int itemId);
    }

    // 侧边栏顺序与默认展开项变更后，旧的分组展开状态会盖掉新默认值。
    // 换一个存储名做一次性重置，之后再按用户操作正常持久化。
    private static final String PREF_DRAWER_EXPANDED = "drawer_expanded_v2";

    private final Activity activity;
    private final Host host;

    private DrawerAdapter adapter;
    private List<DrawerMenuItem> menuItems;
    private DrawerSwitchHandler switchHandler;

    public DrawerController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void setup(RecyclerView recycler, Bundle savedInstanceState) {
        boolean isColdStart = (savedInstanceState == null);
        // 冷启动也要读持久化状态。这里原本是 `isColdStart ? null : loadExpandedState()`，
        // 等于每次冷启动都把用户展开过的分组丢掉、再按默认展开权限组——
        // 用户会看到"我明明展开过，重启又变回去了"。
        Map<Integer, Boolean> expandedMap = loadExpandedState();

        menuItems = DrawerMenuConfig.build(expandedMap);
        adapter = new DrawerAdapter(menuItems, new DrawerAdapter.OnMenuItemClickListener() {
            @Override
            public void onParentClick(DrawerMenuItem parent) {
                host.onNavigate(parent.id);
            }

            @Override
            public void onChildClick(DrawerMenuItem child) {
                host.onNavigate(child.id);
            }

            @Override
            public void onSwitchChanged(DrawerMenuItem item, boolean checked) {
                switchHandler.onSwitchChanged(item, checked);
            }
        });
        switchHandler = new DrawerSwitchHandler(activity, adapter, menuItems);
        switchHandler.restoreSwitchState(menuItems, isColdStart);

        recycler.setLayoutManager(new LinearLayoutManager(activity));
        recycler.setAdapter(adapter);
        Drawable divider = ContextCompat.getDrawable(activity, R.drawable.divider);
        recycler.addItemDecoration(new DrawerDividerItemDecoration(divider, adapter));
    }

    /** Activity onResume 调用：同步各开关的真实状态。 */
    public void refreshStates() {
        if (switchHandler != null) switchHandler.refreshSwitchStates();
    }

    /** Activity onPause 调用：记住哪些分组是展开的。 */
    public void saveExpandedState() {
        if (menuItems == null) return;
        SharedPreferences prefs = activity.getSharedPreferences(PREF_DRAWER_EXPANDED, Activity.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        for (DrawerMenuItem item : menuItems) {
            if (item.type == DrawerMenuItem.TYPE_PARENT) {
                editor.putBoolean(String.valueOf(item.id), item.isExpanded);
            }
        }
        editor.apply();
    }

    public DrawerAdapter getAdapter() {
        return adapter;
    }

    private Map<Integer, Boolean> loadExpandedState() {
        SharedPreferences prefs = activity.getSharedPreferences(PREF_DRAWER_EXPANDED, Activity.MODE_PRIVATE);
        Map<Integer, Boolean> map = new HashMap<>();
        for (int id : DrawerMenuConfig.getParentIds()) {
            // 首次启动（没有存过值）一律折叠。默认展开「权限服务」会把 6 个权限开关
            // 摊在首屏，把「更多设置 / 关于」挤出屏幕——抽屉首屏应该是入口，不是开关面板。
            map.put(id, prefs.getBoolean(String.valueOf(id), false));
        }
        return map;
    }
}
