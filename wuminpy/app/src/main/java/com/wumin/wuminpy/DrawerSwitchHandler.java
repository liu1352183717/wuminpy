package com.wumin.wuminpy;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.hjq.permissions.permission.base.IPermission;
import com.hjq.permissions.permission.PermissionLists;
import com.hjq.permissions.XXPermissions;
import com.wumin.core.AppConfig;
import com.wumin.core.effect.EffectRegistry;
import com.wumin.core.ShizukuApi;
import com.wumin.core.util.BackgroundPermissionHelper;
import com.wumin.core.util.NetUtil;
import com.wumin.debug.VSCodeDebugServer;
import com.wumin.wuminpy.drawer.DrawerAdapter;
import com.wumin.wuminpy.drawer.DrawerMenuConfig;
import com.wumin.wuminpy.drawer.DrawerMenuItem;
import com.wumin.wuminpy.keepalive.KeepAliveGuard;
import com.wumin.wuminpy.util.AccessibilitySwitchHelper;
import com.wumin.wuminpy.util.ThemeHelper;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;

/**
 * 处理抽屉菜单中所有开关和权限相关的逻辑。
 * 从 MainActivity 抽离以保持其精简。
 */
public class DrawerSwitchHandler {

    private static final java.util.concurrent.ExecutorService ACCESSIBILITY_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "accessibility-toggle");
                thread.setDaemon(true);
                return thread;
            });

    private final Activity activity;
    private final DrawerAdapter adapter;
    private final List<DrawerMenuItem> menuItems;
    private boolean accessibilityTogglePending;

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
                (h, item, on) -> h.requestPermission(item, on,
                        Arrays.asList(storagePermissions())),
                on -> AppConfig.INSTANCE.setPermissionStorage(on),
                () -> AppConfig.INSTANCE.getPermissionStorage(),
                DrawerSwitchHandler::isStorageGranted, true, null));

        ACTIONS.put(DrawerMenuConfig.ID_PERM_ACCESSIBILITY, action(
                DrawerSwitchHandler::toggleAccessibility,
                on -> AppConfig.INSTANCE.setPermissionAccessi(on),
                () -> AppConfig.INSTANCE.getPermissionAccessi(),
                AccessibilitySwitchHelper::isEnabled, true, null));

        ACTIONS.put(DrawerMenuConfig.ID_PERM_FOREGROUND, action(
                (h, item, on) -> h.requestPermission(item, on,
                        Arrays.asList(PermissionLists.getNotificationServicePermission())),
                on -> AppConfig.INSTANCE.setPermissionForeground(on),
                () -> AppConfig.INSTANCE.getPermissionForeground(),
                a -> XXPermissions.isGrantedPermission(a,
                        PermissionLists.getNotificationServicePermission()), true, null));

        ACTIONS.put(DrawerMenuConfig.ID_PERM_BATTERY, action(
                (h, item, on) -> h.handleBatteryOptimizationSwitch(item, on),
                on -> AppConfig.INSTANCE.setBatteryOptimizations(on),
                () -> AppConfig.INSTANCE.getBatteryOptimizations(),
                DrawerSwitchHandler::isIgnoringBatteryOptimizations, true, null));

        ACTIONS.put(DrawerMenuConfig.ID_PERM_BACKGROUND_POPUP, action(
                (h, item, on) -> {
                    XXPermissions.startPermissionActivity(h.activity);
                    h.saveSwitchState(item, on);
                },
                on -> AppConfig.INSTANCE.setBackgroundPopup(on),
                () -> AppConfig.INSTANCE.getBackgroundPopup(),
                BackgroundPermissionHelper::isAllowed, true, null));

        ACTIONS.put(DrawerMenuConfig.ID_PERM_SHIZUKU, action(
                DrawerSwitchHandler::toggleShizuku,
                on -> { },
                () -> false,
                a -> ShizukuApi.hasPermission(), true, null));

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
        // 保活默认常开、没有单独开关：每次回到前台都试着校准聚合前台服务。
        // 进程还活着但服务曾被系统回收时会重试拉起；已存活时无副作用。
        // 缺少通知权限或后台启动受限时不弹窗、不阻断使用，只静默放弃本次尝试。
        try {
            com.wumin.core.ServiceNotificationCenter.setKeepAliveRequested(
                    activity, true);
            KeepAliveGuard.ensurePeriodic(activity);
        } catch (Throwable ignored) {
        }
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
                    adapter.notifyItemById(targetId);
                    return;
                }
            }
        }
    }

    public void rollbackSwitch(DrawerMenuItem item) {
        item.isChecked = false;
        adapter.notifyItemFor(item);
        boolean actual = checkPermissionState(item.id);
        saveSwitchState(item, actual);
    }

    // ═══════════════════════════════════════════════════════
    // 内部实现
    // ═══════════════════════════════════════════════════════

    private void toggleAccessibility(DrawerMenuItem item, boolean isChecked) {
        final Context appContext = activity.getApplicationContext();
        if (AccessibilitySwitchHelper.isEnabled(appContext) == isChecked) {
            saveSwitchState(item, isChecked);
            return;
        }
        boolean silent = AccessibilitySwitchHelper.hasWriteSecureSettings(appContext)
                || AccessibilitySwitchHelper.canUseShizuku();
        if (!silent) {
            Toast.makeText(activity, isChecked
                    ? "请在系统设置中开启 WuminPy 无障碍服务"
                    : "请在无障碍设置中关闭服务", Toast.LENGTH_LONG).show();
            openAccessibilitySettings(activity);
            rollbackSwitch(item);
            return;
        }
        if (accessibilityTogglePending) {
            rollbackSwitch(item);
            return;
        }
        accessibilityTogglePending = true;
        final Activity owner = activity;
        ACCESSIBILITY_EXECUTOR.execute(() -> {
            boolean ok = false;
            try {
                ok = AccessibilitySwitchHelper.setEnabledSilently(appContext, isChecked);
            } catch (Throwable t) {
                Log.w("DrawerSwitchHandler", "切换无障碍服务失败", t);
            }
            final boolean silentOk = ok;
            new Handler(Looper.getMainLooper()).post(() -> {
                accessibilityTogglePending = false;
                if (owner.isFinishing() || owner.isDestroyed()) return;
                boolean actual = AccessibilitySwitchHelper.isEnabled(appContext);
                item.isChecked = actual;
                adapter.notifyItemFor(item);
                saveSwitchState(item, actual);
                if (actual == isChecked) {
                    Toast.makeText(owner, isChecked ? "无障碍服务已开启" : "无障碍服务已关闭",
                            Toast.LENGTH_SHORT).show();
                } else {
                    if (!silentOk) {
                        Log.w("DrawerSwitchHandler", "静默切换无障碍服务失败，转手动设置");
                    }
                    Toast.makeText(owner, isChecked
                                    ? "无法静默开启，请在系统设置中手动打开无障碍服务"
                                    : "无法静默关闭，请在系统设置中手动关闭无障碍服务",
                            Toast.LENGTH_LONG).show();
                    openAccessibilitySettings(owner);
                }
            });
        });
    }

    private static void openAccessibilitySettings(Activity activity) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Exception e) {
            Toast.makeText(activity, "无法打开无障碍设置", Toast.LENGTH_SHORT).show();
        }
    }

    private static void toggleShizuku(DrawerSwitchHandler h, DrawerMenuItem item, boolean isChecked) {
        if (!isChecked) {
            Toast.makeText(h.activity, "请在 Shizuku 管理器中撤销授权", Toast.LENGTH_LONG).show();
            ShizukuApi.openManager();
            h.rollbackSwitch(item);
            return;
        }
        if (!ShizukuApi.isInstalled()) {
            Toast.makeText(h.activity, "未检测到 Shizuku，请先安装并激活", Toast.LENGTH_LONG).show();
            h.rollbackSwitch(item);
            return;
        }
        if (!ShizukuApi.isAvailable()) {
            Toast.makeText(h.activity, "Shizuku 服务未运行，请先启动服务", Toast.LENGTH_LONG).show();
            ShizukuApi.openManager();
            h.rollbackSwitch(item);
            return;
        }
        if (ShizukuApi.hasPermission()) {
            h.saveSwitchState(item, true);
            return;
        }
        if (ShizukuApi.requestPermission()) {
            h.saveSwitchState(item, true);
            Toast.makeText(h.activity, "请在 Shizuku 弹窗中允许授权", Toast.LENGTH_SHORT).show();
        } else {
            h.rollbackSwitch(item);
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

    /** Android 11+ 需要「所有文件访问」；旧系统仍用读写外部存储权限。 */
    private static IPermission[] storagePermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return new IPermission[]{PermissionLists.getManageExternalStoragePermission()};
        }
        return new IPermission[]{
                PermissionLists.getWriteExternalStoragePermission(),
                PermissionLists.getReadExternalStoragePermission()};
    }

    private static boolean isStorageGranted(Activity activity) {
        return XXPermissions.isGrantedPermissions(activity, Arrays.asList(storagePermissions()));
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

    /**
     * 「忽略电池优化」：状态以 PowerManager 的真实白名单为准。
     * 开启时发系统豁免请求，用户返回后由 refreshSwitchStates() 重新核对；
     * 关闭时只能跳到系统列表让用户手动恢复优化，不能由应用自行改写。
     */
    private void handleBatteryOptimizationSwitch(DrawerMenuItem item, boolean isChecked) {
        boolean ignored = isIgnoringBatteryOptimizations(activity);
        if (isChecked) {
            if (ignored) {
                saveSwitchState(item, true);
                return;
            }
            if (!requestIgnoreBatteryOptimizations(activity)) {
                rollbackSwitch(item);
                Toast.makeText(activity, "无法打开电池优化设置，请在系统设置中手动允许",
                        Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (!ignored) {
            saveSwitchState(item, false);
            return;
        }
        Toast.makeText(activity, "请在系统设置中恢复对 WuminPy 的电池优化", Toast.LENGTH_LONG).show();
        openBatteryOptimizationSettings(activity);
        rollbackSwitch(item);
    }

    private static boolean isIgnoringBatteryOptimizations(Context context) {
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    private static boolean requestIgnoreBatteryOptimizations(Activity activity) {
        Intent request = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
        request.setData(Uri.parse("package:" + activity.getPackageName()));
        if (tryStartActivity(activity, request)) return true;
        return tryStartActivity(activity, new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
    }

    private static void openBatteryOptimizationSettings(Activity activity) {
        if (!tryStartActivity(activity, new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) {
            Intent details = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            details.setData(Uri.parse("package:" + activity.getPackageName()));
            tryStartActivity(activity, details);
        }
    }

    private static boolean tryStartActivity(Activity activity, Intent intent) {
        try {
            activity.startActivity(intent);
            return true;
        } catch (Exception ignored) {
            return false;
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
            adapter.notifyItemFor(item);
            return;
        }
        updateThemeSwitchStates(item.id);
        if (AppConfig.INSTANCE.getThemeMode() != mode) {
            applyTheme(mode);
        }
    }

    private void updateThemeSwitchStates(int checkedId) {
        setThemeSwitchState(DrawerMenuConfig.ID_THEME_FOLLOW_SYSTEM, checkedId == DrawerMenuConfig.ID_THEME_FOLLOW_SYSTEM);
        setThemeSwitchState(DrawerMenuConfig.ID_THEME_LIGHT, checkedId == DrawerMenuConfig.ID_THEME_LIGHT);
        setThemeSwitchState(DrawerMenuConfig.ID_THEME_NIGHT, checkedId == DrawerMenuConfig.ID_THEME_NIGHT);
    }

    /**
     * 界面效果切换（单选）。见 docs/archive/effect-system-plan.md §6。
     *
     * <p>与日夜模式一致：写配置后重建当前界面，冷启动时由 BaseEffectActivity 在
     * setContentView 之前套用，所以首帧就是目标效果。这里不认识任何具体效果，
     * 只认槽位。</p>
     */
    private void handleEffectSwitch(DrawerMenuItem item, int slot, boolean isChecked) {
        if (!isChecked) {
            // 单选组不能"关掉"，点已选项视为保持
            item.isChecked = true;
            adapter.notifyItemFor(item);
            return;
        }
        if (EffectRegistry.isActive(slot)) {
            adapter.notifyItemFor(item);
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
                    if (child.isChecked != checked) {
                        child.isChecked = checked;
                        adapter.notifyItemById(targetId);
                    }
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

        android.view.View form = android.view.LayoutInflater.from(activity).inflate(
                com.wumin.core.ui.R.layout.view_theme_input_dialog, null);
        final com.google.android.material.textfield.TextInputLayout inputLayout =
                form.findViewById(com.wumin.core.ui.R.id.theme_dialog_input_layout_1);
        final com.google.android.material.textfield.TextInputEditText input =
                form.findViewById(com.wumin.core.ui.R.id.theme_dialog_input_edit_1);
        form.findViewById(com.wumin.core.ui.R.id.theme_dialog_input_layout_2)
                .setVisibility(android.view.View.GONE);
        inputLayout.setHint("监听端口");
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setText(String.valueOf(savedPort));

        new AlertDialog.Builder(activity)
                .setTitle("配置无线调试")
                .setMessage("本机 IP: " + ip + "\n请输入监听端口：")
                .setView(form)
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
