package com.wumin.core.util;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

import java.util.Locale;

/**
 * 通用“后台弹出界面”权限检测与引导工具类
 * 调用方式：
 *   1. 检测：if (!BackgroundPermissionHelper.isAllowed(context)) { ... }
 *   2. 引导：BackgroundPermissionHelper.openSetting(context);
 */
public class BackgroundPermissionHelper {

    // ---- 核心：根据厂商映射策略 ----
    private static final String TAG = "BackgroundPermission";
    private static ICheckStrategy sStrategy;

    private static ICheckStrategy getStrategy() {
        if (sStrategy != null) return sStrategy;
        String brand = Build.MANUFACTURER.toLowerCase(Locale.ROOT);
        // 品牌归一化处理
        if (brand.contains("xiaomi") || brand.contains("redmi")) {
            sStrategy = new XiaomiStrategy();
        } else if (brand.contains("huawei")) {
            sStrategy = new HuaweiStrategy();
        } else if (brand.contains("honor")) {
            sStrategy = new HonorStrategy();
        } else if (brand.contains("oppo") || brand.contains("oneplus") || brand.contains("realme")) {
            sStrategy = new OppoStrategy();
        } else if (brand.contains("vivo") || brand.contains("iqoo")) {
            sStrategy = new VivoStrategy();
        } else if (brand.contains("samsung")) {
            sStrategy = new SamsungStrategy();
        } else {
            sStrategy = new DefaultStrategy();  // 其他品牌兜底
        }
        Log.d(TAG, "当前策略: " + sStrategy.getClass().getSimpleName());
        return sStrategy;
    }

    /** 检测“后台弹出界面”是否已允许 */
    public static boolean isAllowed(Context context) {
        return getStrategy().isAllowed(context);
    }

    /** 跳转到对应的权限设置页，供用户手动开启 */
    public static void openSetting(Context context) {
        getStrategy().openSetting(context);
    }

    // ---------- 策略接口 ----------
    public interface ICheckStrategy {
        boolean isAllowed(Context context);
        void openSetting(Context context);
    }

    // ---------- 具体厂商实现 ----------

    /** 小米 / MIUI */
    static class XiaomiStrategy implements ICheckStrategy {
        @Override
        public boolean isAllowed(Context context) {
            return checkAppOps(context, "android:background_start_activity");
        }
        @Override
        public void openSetting(Context context) {
            try {
                Intent intent = new Intent("miui.intent.action.APP_PERM_EDITOR");
                intent.setClassName("com.miui.securitycenter",
                        "com.miui.permcenter.permissions.PermissionsEditorActivity");
                intent.putExtra("extra_pkgname", context.getPackageName());
                context.startActivity(intent);
            } catch (Exception e) {
                openAppDetails(context);
            }
        }
    }

    /** OPPO / OnePlus / Realme (ColorOS) */
    static class OppoStrategy implements ICheckStrategy {
        @Override
        public boolean isAllowed(Context context) {
            return checkAppOps(context, "android:background_start_activity");
        }
        @Override
        public void openSetting(Context context) {
            try {
                Intent intent = new Intent("com.coloros.securitypermission.permission.PermissionActivity");
                intent.putExtra("packageName", context.getPackageName());
                context.startActivity(intent);
            } catch (Exception e) {
                openAppDetails(context);
            }
        }
    }

    /** vivo / iQOO */
    static class VivoStrategy implements ICheckStrategy {
        @Override
        public boolean isAllowed(Context context) {
            // vivo 主要也是看 background_start_activity，但部分旧机型可能没有，退回电池优化检查
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                int mode = checkSingleOp(context, "android:background_start_activity");
                if (mode != AppOpsManager.MODE_ALLOWED && mode != AppOpsManager.MODE_DEFAULT) {
                    // mode == MODE_IGNORED 或 MODE_ERRORED
                    return false;
                }
            }
            return isIgnoringBatteryOptimizations(context); // 兜底检查电池白名单
        }
        @Override
        public void openSetting(Context context) {
            try {
                Intent intent = new Intent("com.vivo.permissionmanager.permission.BackgroundActivityPermissionActivity");
                intent.putExtra("packagename", context.getPackageName());
                context.startActivity(intent);
            } catch (Exception e) {
                openAppDetails(context);
            }
        }
    }

    /** 华为 / HarmonyOS */
    static class HuaweiStrategy implements ICheckStrategy {
        @Override
        public boolean isAllowed(Context context) {
            // 华为无直接 op 可以检测，尝试通用的 background_start_activity 作为参考
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                int mode = checkSingleOp(context, "android:background_start_activity");
                if (mode == AppOpsManager.MODE_IGNORED) return false;
            }
            // 进一步检查电池优化白名单
            return isIgnoringBatteryOptimizations(context);
        }
        @Override
        public void openSetting(Context context) {
            // 华为/荣耀引导到“应用启动管理”
            try {
                Intent intent = new Intent("huawei.intent.action.HSM_BOOTAPP_MANAGER");
                context.startActivity(intent);
            } catch (Exception e) {
                openAppDetails(context);
            }
        }
    }

    /** 荣耀 / MagicOS (与华为相似但可能略有差异) */
    static class HonorStrategy extends HuaweiStrategy {
        @Override
        public void openSetting(Context context) {
            try {
                Intent intent = new Intent("com.hihonor.action.APP_STARTUP_SETTINGS");
                context.startActivity(intent);
            } catch (Exception e) {
                super.openSetting(context);
            }
        }
    }

    /** 三星 / One UI */
    static class SamsungStrategy implements ICheckStrategy {
        @Override
        public boolean isAllowed(Context context) {
            return isIgnoringBatteryOptimizations(context);
        }
        @Override
        public void openSetting(Context context) {
            openAppDetails(context);
        }
    }

    /** 未适配厂商的默认策略 */
    static class DefaultStrategy implements ICheckStrategy {
        @Override
        public boolean isAllowed(Context context) {
            // 尝试通用 op 检测，如果没有则默认通过
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                int mode = checkSingleOp(context, "android:background_start_activity");
                if (mode == AppOpsManager.MODE_IGNORED) return false;
            }
            return true;
        }
        @Override
        public void openSetting(Context context) {
            openAppDetails(context);
        }
    }

    // ---------- 基础检测方法 ----------

    /** 批量检查多个 op，任一为 IGNORED 则返回 false */
    private static boolean checkAppOps(Context context, String... ops) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT) return true;
        AppOpsManager appOps = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
        int uid = android.os.Process.myUid();
        String pkg = context.getPackageName();

        for (String op : ops) {
            int mode = unsafeCheckOp(appOps, op, uid, pkg);
            if (mode == AppOpsManager.MODE_ALLOWED) return true;
        }
        return false;
    }

    /** 检查单个 op 的状态 */
    private static int checkSingleOp(Context context, String op) {
        AppOpsManager appOps = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
        return unsafeCheckOp(appOps, op, android.os.Process.myUid(), context.getPackageName());
    }

    /** 安全调用 AppOpsManager.unsafeCheckOpNoThrow，兼容低版本和隐藏 API */
    @SuppressWarnings("JavaReflectionMemberAccess")
    private static int unsafeCheckOp(AppOpsManager appOps, String op, int uid, String pkg) {
        if (op == null) return AppOpsManager.MODE_ALLOWED;
        try {
            // 使用隐藏 API unsafeCheckOpNoThrow
            if (Build.VERSION.SDK_INT >= 29) {
                return (int) AppOpsManager.class
                        .getDeclaredMethod("unsafeCheckOpNoThrow", String.class, int.class, String.class)
                        .invoke(appOps, op, uid, pkg);
            } else {
                // 低版本没有 unsafe 方法，直接调用 checkOpNoThrow
                // 注意：低版本 checkOpNoThrow 可能返回 MODE_DEFAULT 而不是准确值，可酌情处理
                return appOps.checkOpNoThrow(op, uid, pkg);
            }
        } catch (Exception e) {
            // 如果反射失败，尝试直接调用 checkOpNoThrow
            try {
                return appOps.checkOpNoThrow(op, uid, pkg);
            } catch (Exception ex) {
                return AppOpsManager.MODE_ALLOWED; // 保守策略：认为允许
            }
        }
    }

    /** 检查是否已忽略电池优化（常用作后台权限的辅助判断） */
    private static boolean isIgnoringBatteryOptimizations(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            return pm.isIgnoringBatteryOptimizations(context.getPackageName());
        }
        return true; // 低版本不限制
    }

    /** 通用跳转到应用详情页 */
    private static void openAppDetails(Context context) {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.parse("package:" + context.getPackageName()));
        context.startActivity(intent);
    }
}