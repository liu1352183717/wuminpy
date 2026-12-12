package com.wumin.wuminpy;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.hjq.permissions.permission.base.IPermission;
import com.hjq.permissions.permission.PermissionLists;
import com.hjq.permissions.XXPermissions;
import com.wumin.automation.AutoRuntime;
import com.wumin.core.AppConfig;
import com.wumin.core.effect.EffectRegistry;
import com.wumin.core.util.BackgroundPermissionHelper;
import com.wumin.core.util.NetUtil;
import com.wumin.debug.VSCodeDebugServer;
import com.wumin.service.ForegroundService;
import com.wumin.wuminpy.drawer.DrawerAdapter;
import com.wumin.wuminpy.drawer.DrawerMenuConfig;
import com.wumin.wuminpy.drawer.DrawerMenuItem;
import com.wumin.wuminpy.util.ThemeHelper;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;

/**
 * 处理抽屉菜单中所有开关和权限相关的逻辑。
 * 从 MainActivity 抽离以保持其精简。
 */
public class DrawerSwitchHandler {

    private final Activity activity;
    private final DrawerAdapter adapter;
    private final List<DrawerMenuItem> menuItems;

    public DrawerSwitchHandler(Activity activity, DrawerAdapter adapter, List<DrawerMenuItem> menuItems) {
        this.activity = activity;
        this.adapter = adapter;
        this.menuItems = menuItems;
    }

    // ── 开关动作表：新增开关只在这里注册一个动作，不再给四个方法各补一条 if ──
    private interface ToggleAction {
        void run(DrawerSwitchHandler handler, DrawerMenuItem item, boolean checked);
    }

    private interface SaveAction {
        void save(boolean checked);
    }

    private interface LoadAction {
        boolean load();
    }

    private interface PermissionCheck {
        boolean check(Activity activity);
    }

    private interface ColdStartAction {
        void run(DrawerSwitchHandler handler, DrawerMenuItem item, boolean saved);
    }

    private static final class DrawerSwitchAction {
        final ToggleAction toggle;
        final SaveAction save;
        final LoadAction load;
        final PermissionCheck permissionCheck;
        final boolean permissionItem;
        final ColdStartAction coldStart;

        DrawerSwitchAction(ToggleAction toggle, SaveAction save, LoadAction load,
                           PermissionCheck permissionCheck, boolean permissionItem,
                           ColdStartAction coldStart) {
            this.toggle = toggle;
            this.save = save;
            this.load = load;
            this.permissionCheck = permissionCheck;
            this.permissionItem = permissionItem;
            this.coldStart = coldStart;
        }
    }

    private static DrawerSwitchAction action(ToggleAction toggle, SaveAction save, LoadAction load,
                                             PermissionCheck check, boolean permissionItem,
                                             ColdStartAction coldStart) {
        return new DrawerSwitchAction(toggle, save, load, check, permissionItem, coldStart);
    }
    static boolean hasAction(int id) {
        return ACTIONS.containsKey(id);
    }

    static boolean isPermissionAction(int id) {
        DrawerSwitchAction action = ACTIONS.get(id);
        return action != null && action.permissionItem;
    }

    private static final Map<Integer, DrawerSwitchAction> ACTIONS = new HashMap<>();

    static {
        ACTIONS.put(DrawerMenuConfig.ID_PERM_OVERLAY, action(
                (h, item, on) -> h.requestPermission(item, on,
                        Arrays.asList(PermissionLists.getSystemAlertWindowPermission())),
                on -> AppConfig.INSTANCE.setPermissionOverlay(on),
                () -> AppConfig.INSTANCE.getPermissionOverlay(),
                a -> XXPermissions.isGrantedPermission(a,
                        PermissionLists.getSystemAlertWindowPermission()), true, null));

        ACTIONS.put(DrawerMenuConfig.ID_PERM_STORAGE, action(
                (h, item, on) -> h.requestPermission(item, on, Arrays.asList(
                        PermissionLists.getWriteExternalStoragePermission(),
                        PermissionLists.getReadExternalStoragePermission())),
                on -> AppConfig.INSTANCE.setPermissionStorage(on),
                () -> AppConfig.INSTANCE.getPermissionStorage(),
                a -> XXPermissions.isGrantedPermission(a,
                        PermissionLists.getWriteExternalStoragePermission()), true, null));

        ACTIONS.put(DrawerMenuConfig.ID_PERM_ACCESSIBILITY, action(
                DrawerSwitchHandler::toggleAccessibility,
                on -> AppConfig.INSTANCE.setPermissionAccessi(on),
                () -> AppConfig.INSTANCE.getPermissionAccessi(),
                a -> XXPermissions.isGrantedPermission(a,
                        PermissionLists.getBindAccessibilityServicePermission(
                                AutoRuntime.accessibilityServiceClass())), true, null));

        ACTIONS.put(DrawerMenuConfig.ID_PERM_FOREGROUND, action(
                (h, item, on) -> h.requestPermission(item, on,
                        Arrays.asList(PermissionLists.getNotificationServicePermission())),
                on -> AppConfig.INSTANCE.setPermissionForeground(on),
                () -> AppConfig.INSTANCE.getPermissionForeground(),
                a -> XXPermissions.isGrantedPermission(a,
                        PermissionLists.getNotificationServicePermission()), true, null));

        ACTIONS.put(DrawerMenuConfig.ID_PERM_BATTERY, action(
                (h, item, on) -> h.requestPermission(item, on,
                        Arrays.asList(PermissionLists.getRequestIgnoreBatteryOptimizationsPermission())),
                on -> AppConfig.INSTANCE.setBatteryOptimizations(on),
                () -> AppConfig.INSTANCE.getBatteryOptimizations(),
                a -> XXPermissions.isGrantedPermission(a,
                        PermissionLists.getRequestIgnoreBatteryOptimizationsPermission()), true, null));

        ACTIONS.put(DrawerMenuConfig.ID_PERM_BACKGROUND_POPUP, action(
                (h, item, on) -> {
                    XXPermissions.startPermissionActivity(h.activity);
                    h.saveSwitchState(item, on);
                },
                on -> AppConfig.INSTANCE.setBackgroundPopup(on),
                () -> AppConfig.INSTANCE.getBackgroundPopup(),
                BackgroundPermissionHelper::isAllowed, true, null));

        ACTIONS.put(DrawerMenuConfig.ID_FLOATING, action(
                (h, item, on) -> h.handleFloatingSwitch(item, on),
                on -> AppConfig.INSTANCE.setFlotEnabled(on),
                () -> AppConfig.INSTANCE.getFlotEnabled(),
                null, false,
                (h, item, saved) -> {
                    if (saved && h.activity instanceof MainActivity) {
                        ((MainActivity) h.activity).showFloat();
                    }
                }));

        ACTIONS.put(DrawerMenuConfig.ID_NOTIFICATION, action(
                (h, item, on) -> h.handleNotificationSwitch(item, on),
                on -> AppConfig.INSTANCE.setNotifiEnabled(on),
                () -> AppConfig.INSTANCE.getNotifiEnabled(),
                null, false,
                (h, item, saved) -> {
                    if (!saved) return;
                    Intent intent = new Intent(h.activity, ForegroundService.class);
                    intent.setAction(ForegroundService.ACTION_START);
                    h.activity.startService(intent);
                }));

        ACTIONS.put(DrawerMenuConfig.ID_THEME_FOLLOW_SYSTEM, action(
                (h, item, on) -> h.handleThemeSwitch(item, ThemeHelper.MODE_FOLLOW_SYSTEM, on),
                on -> AppConfig.INSTANCE.setThemeMode(ThemeHelper.MODE_FOLLOW_SYSTEM),
                () -> AppConfig.INSTANCE.getThemeMode() == ThemeHelper.MODE_FOLLOW_SYSTEM,
                null, false, null));
        ACTIONS.put(DrawerMenuConfig.ID_THEME_LIGHT, action(
                (h, item, on) -> h.handleThemeSwitch(item, ThemeHelper.MODE_LIGHT, on),
                on -> AppConfig.INSTANCE.setThemeMode(ThemeHelper.MODE_LIGHT),
                () -> AppConfig.INSTANCE.getThemeMode() == ThemeHelper.MODE_LIGHT,
                null, false, null));
        ACTIONS.put(DrawerMenuConfig.ID_THEME_NIGHT, action(
                (h, item, on) -> h.handleThemeSwitch(item, ThemeHelper.MODE_DARK, on),
                on -> AppConfig.INSTANCE.setThemeMode(ThemeHelper.MODE_DARK),
                () -> AppConfig.INSTANCE.getThemeMode() == ThemeHelper.MODE_DARK,
                null, false, null));

        ACTIONS.put(DrawerMenuConfig.ID_DEV_REMOTE, action(
                (h, item, on) -> h.handleDevRemote(on), null, () -> false, null, false, null));
        ACTIONS.put(DrawerMenuConfig.ID_DEV_USB, action(
                (h, item, on) -> h.handleDevUsb(on), null, () -> false, null, false, null));
        ACTIONS.put(DrawerMenuConfig.ID_DEV_WAKELOCK, action(
                (h, item, on) -> {
                    if (h.activity instanceof MainActivity) {
                        ((MainActivity) h.activity).setKeepScreenOn(on);
                    }
                    Toast.makeText(h.activity, on ? "屏幕将保持常亮" : "已取消屏幕常亮",
                            Toast.LENGTH_SHORT).show();
                    h.saveSwitchState(item, on);
                }, null, () -> false, null, false, null));
    }

    // ═══════════════════════════════════════════════════════
    // 抽屉开关分发
    // ═══════════════════════════════════════════════════════

    public void onSwitchChanged(DrawerMenuItem item, boolean isChecked) {
        // 界面效果是单选组，统一按槽位处理，不为每个效果注册动作
        int effectSlot = DrawerMenuConfig.effectSlotOf(item.id);
        if (effectSlot >= 0) {
            handleEffectSwitch(item, effectSlot, isChecked);
            return;
        }
        DrawerSwitchAction action = ACTIONS.get(item.id);
        if (action != null && action.toggle != null) action.toggle.run(this, item, isChecked);
    }

    // ═══════════════════════════════════════════════════════
    // 开关状态持久化
    // ═══════════════════════════════════════════════════════

    public void saveSwitchState(DrawerMenuItem item, boolean isChecked) {
        DrawerSwitchAction action = ACTIONS.get(item.id);
        if (action != null && action.save != null) action.save.save(isChecked);
    }

    public void restoreSwitchState(List<DrawerMenuItem> items, boolean isColdStart) {
        for (DrawerMenuItem item : items) {
            if (item.type != DrawerMenuItem.TYPE_CHILD_SWITCH) {
                if (item.children != null && !item.children.isEmpty()) {
                    restoreSwitchState(item.children, isColdStart);
                }
                continue;
            }
            int effectSlot = DrawerMenuConfig.effectSlotOf(item.id);
            boolean saved = effectSlot >= 0
                    ? EffectRegistry.isActive(effectSlot)
                    : loadSwitchConfig(item.id);
            item.isChecked = saved;

            if (isColdStart) {
                DrawerSwitchAction action = ACTIONS.get(item.id);
                if (action != null && action.coldStart != null && saved) {
                    action.coldStart.run(this, item, saved);
                }
            }
        }
    }

    public void refreshSwitchStates() {
        refreshRecursive(menuItems);
    }

    // ═══════════════════════════════════════════════════════
    // UI 辅助
    // ═══════════════════════════════════════════════════════

    /** 互斥开关弹回——修改另一个开关的 UI 状态 */
    public void setSwitchUIState(int targetId, boolean isChecked) {
        for (DrawerMenuItem parent : menuItems) {
            if (parent.children == null) continue;
            for (int i = 0; i < parent.children.size(); i++) {
                DrawerMenuItem child = parent.children.get(i);
                if (child.id == targetId && child.isChecked != isChecked) {
                    child.isChecked = isChecked;
                    adapter.notifyDataSetChanged();
                    return;
                }
            }
        }
    }

    public void rollbackSwitch(DrawerMenuItem item) {
        item.isChecked = false;
        int index = menuItems.indexOf(item);
        if (index != -1) adapter.notifyItemChanged(index);
        boolean actual = checkPermissionState(item.id);
        saveSwitchState(item, actual);
    }

    // ═══════════════════════════════════════════════════════
    // 内部实现
    // ═══════════════════════════════════════════════════════

    private void toggleAccessibility(DrawerMenuItem item, boolean isChecked) {
        List<IPermission> accPerms = Arrays.asList(
                PermissionLists.getBindAccessibilityServicePermission(AutoRuntime.accessibilityServiceClass()));
        if (isChecked) {
            XXPermissions.with(activity).permissions(accPerms).request((grantedList, deniedList) -> {
                if (deniedList.isEmpty()) {
                    Toast.makeText(activity, "无障碍服务已开启", Toast.LENGTH_SHORT).show();
                    saveSwitchState(item, true);
                } else {
                    rollbackSwitch(item);
                }
            });
        } else {
            if (XXPermissions.isGrantedPermissions(activity, accPerms)) {
                Toast.makeText(activity, "请在无障碍设置中关闭服务", Toast.LENGTH_LONG).show();
                activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                rollbackSwitch(item);
            } else {
                saveSwitchState(item, false);
            }
        }
    }

    private void requestPermission(DrawerMenuItem item, boolean isChecked, List<IPermission> list) {
        if (isChecked) {
            XXPermissions.with(activity).permissions(list).request((grantedList, deniedList) -> {
                boolean allGranted = deniedList.isEmpty();
                if (allGranted) {
                    Toast.makeText(activity, "权限获取成功", Toast.LENGTH_SHORT).show();
                    saveSwitchState(item, true);
                } else {
                    XXPermissions.startPermissionActivity(activity);
                    rollbackSwitch(item);
                }
            });
        } else {
            if (XXPermissions.isGrantedPermissions(activity, list)) {
                Toast.makeText(activity, "请在系统设置中手动关闭权限", Toast.LENGTH_LONG).show();
                XXPermissions.startPermissionActivity(activity);
                rollbackSwitch(item);
            } else {
                saveSwitchState(item, false);
            }
        }
    }

    private boolean loadSwitchConfig(int itemId) {
        DrawerSwitchAction action = ACTIONS.get(itemId);
        return action != null && action.load != null && action.load.load();
    }

    private boolean checkPermissionState(int itemId) {
        DrawerSwitchAction action = ACTIONS.get(itemId);
        return action != null && action.permissionCheck != null && action.permissionCheck.check(activity);
    }

    private void refreshRecursive(List<DrawerMenuItem> items) {
        for (DrawerMenuItem item : items) {
            if (item.type == DrawerMenuItem.TYPE_CHILD_SWITCH && isPermissionItem(item.id)) {
                boolean actual = checkPermissionState(item.id);
                if (item.isChecked != actual) {
                    item.isChecked = actual;
                    saveSwitchState(item, actual);
                    int index = menuItems.indexOf(item);
                    if (index != -1) adapter.notifyItemChanged(index);
                }
            }
            if (item.children != null && !item.children.isEmpty()) {
                refreshRecursive(item.children);
            }
        }
    }

    private static boolean isPermissionItem(int id) {
        DrawerSwitchAction action = ACTIONS.get(id);
        return action != null && action.permissionItem;
    }

    // ═══════════════════════════════════════════════════════
    // 各开关的具体处理
    // ═══════════════════════════════════════════════════════

    private void handleFloatingSwitch(DrawerMenuItem item, boolean isChecked) {
        if (isChecked) {
            if (Settings.canDrawOverlays(activity)) {
                if (activity instanceof MainActivity) ((MainActivity) activity).showFloat();
                saveSwitchState(item, true);
            } else {
                rollbackSwitch(item);
                Toast.makeText(activity, "请打开悬浮窗权限", Toast.LENGTH_LONG).show();
            }
        } else {
            if (activity instanceof MainActivity) ((MainActivity) activity).hideFloat();
            saveSwitchState(item, false);
        }
    }

    private void handleNotificationSwitch(DrawerMenuItem item, boolean isChecked) {
        if (isChecked) {
            if (XXPermissions.isGrantedPermission(activity, PermissionLists.getNotificationServicePermission())) {
                Intent intent = new Intent(activity, ForegroundService.class);
                intent.setAction(ForegroundService.ACTION_START);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    activity.startForegroundService(intent);
                } else {
                    activity.startService(intent);
                }
                saveSwitchState(item, true);
            } else {
                rollbackSwitch(item);
                Toast.makeText(activity, "请打开通知权限", Toast.LENGTH_SHORT).show();
            }
        } else {
            Intent intent = new Intent(activity, ForegroundService.class);
            intent.setAction(ForegroundService.ACTION_STOP);
            activity.startService(intent);
            saveSwitchState(item, false);
        }
    }

    private void applyTheme(int mode) {
        ThemeHelper.setThemeMode(mode);
        // 深浅资源跟背景档走：日间模式选了 ink/navy 时这里可能仍要夜间资源，
        // 所以按实际深浅再校正一次，别只用 theme_mode 推出来的那个值。
        com.wumin.core.ui.accent.ThemeRuntime.applyNightMode(activity, mode);
        activity.recreate();
    }

    private void handleThemeSwitch(DrawerMenuItem item, int mode, boolean isChecked) {
        if (!isChecked) {
            item.isChecked = true;
            adapter.notifyDataSetChanged();
            return;
        }
        updateThemeSwitchStates(item.id);
        if (AppConfig.INSTANCE.getThemeMode() != mode) {
            applyTheme(mode);
        } else {
            adapter.notifyDataSetChanged();
        }
    }

    private void updateThemeSwitchStates(int checkedId) {
        setThemeSwitchState(DrawerMenuConfig.ID_THEME_FOLLOW_SYSTEM, checkedId == DrawerMenuConfig.ID_THEME_FOLLOW_SYSTEM);
        setThemeSwitchState(DrawerMenuConfig.ID_THEME_LIGHT, checkedId == DrawerMenuConfig.ID_THEME_LIGHT);
        setThemeSwitchState(DrawerMenuConfig.ID_THEME_NIGHT, checkedId == DrawerMenuConfig.ID_THEME_NIGHT);
    }

    /**
     * 界面效果切换（单选）。见 docs/effect-system-plan.md §6。
     *
     * <p>与日夜模式一致：写配置后重建当前界面，冷启动时由 BaseEffectActivity 在
     * setContentView 之前套用，所以首帧就是目标效果。这里不认识任何具体效果，
     * 只认槽位。</p>
     */
    private void handleEffectSwitch(DrawerMenuItem item, int slot, boolean isChecked) {
        if (!isChecked) {
            // 单选组不能"关掉"，点已选项视为保持
            item.isChecked = true;
            adapter.notifyDataSetChanged();
            return;
        }
        if (EffectRegistry.isActive(slot)) {
            adapter.notifyDataSetChanged();
            return;
        }
        EffectRegistry.setCurrentByIndex(slot);
        activity.recreate();
    }

    private void setThemeSwitchState(int targetId, boolean checked) {
        for (DrawerMenuItem parent : menuItems) {
            if (parent.children == null) continue;
            for (DrawerMenuItem child : parent.children) {
                if (child.id == targetId) {
                    child.isChecked = checked;
                    return;
                }
            }
        }
    }

    private void handleDevRemote(boolean isChecked) {
        if (isChecked) {
            showLanConfigDialog();
        } else {
            VSCodeDebugServer server = VSCodeDebugServer.getInstance();
            if (server.isRunning() && server.getCurrentMode() == VSCodeDebugServer.DebugMode.LAN) {
                server.stop();
                Toast.makeText(activity, "无线调试已关闭", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void handleDevUsb(boolean isChecked) {
        if (isChecked) {
            VSCodeDebugServer.getInstance().start(VSCodeDebugServer.DebugMode.ADB, 8080);
            Toast.makeText(activity, "USB 调试模式已开启 (8080)", Toast.LENGTH_SHORT).show();
            setSwitchUIState(DrawerMenuConfig.ID_DEV_REMOTE, false);
        } else {
            VSCodeDebugServer server = VSCodeDebugServer.getInstance();
            if (server.isRunning() && server.getCurrentMode() == VSCodeDebugServer.DebugMode.ADB) {
                server.stop();
                Toast.makeText(activity, "USB 调试已关闭", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void showLanConfigDialog() {
        String ip = NetUtil.getLocalIpAddress(activity);
        if (ip == null) {
            Toast.makeText(activity, "请先连接 Wi-Fi！", Toast.LENGTH_SHORT).show();
            setSwitchUIState(DrawerMenuConfig.ID_DEV_REMOTE, false);
            return;
        }

        SharedPreferences prefs = activity.getSharedPreferences("WuminPyConfig", android.content.Context.MODE_PRIVATE);
        int savedPort = prefs.getInt("lan_port", 8080);

        EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(savedPort));

        new AlertDialog.Builder(activity)
                .setTitle("配置无线调试")
                .setMessage("本机 IP: " + ip + "\n请输入监听端口：")
                .setView(input)
                .setCancelable(false)
                .setPositiveButton("启动", (d, w) -> {
                    String portStr = input.getText().toString();
                    if (portStr.isEmpty()) portStr = "8080";
                    int port = Integer.parseInt(portStr);
                    prefs.edit().putInt("lan_port", port).apply();
                    VSCodeDebugServer.getInstance().start(VSCodeDebugServer.DebugMode.LAN, port);
                    Toast.makeText(activity, "无线调试已启动\n" + ip + ":" + port, Toast.LENGTH_LONG).show();
                    setSwitchUIState(DrawerMenuConfig.ID_DEV_USB, false);
                })
                .setNegativeButton("取消", (d, w) -> setSwitchUIState(DrawerMenuConfig.ID_DEV_REMOTE, false))
                .show();
    }
}
