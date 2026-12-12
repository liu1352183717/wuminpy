package com.wumin.floating;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 悬浮球上的工具箱弹窗（无障碍设置、当前包名/活动、回主界面、退出）。
 *
 * 从 FloatingWindowService 抽出来：服务只负责"点中哪一项要做什么"，
 * 这里负责把弹窗搭出来并管理它的生命周期。
 */
public final class FloatingToolbox {

    /** 弹窗需要向服务询问的数据与行为。 */
    public interface Host {
        String foregroundPackage();

        String currentActivityInfo();

        /** 用户点了第 index 项；currentPkg 是弹窗打开时的前台包名。 */
        void onAction(int index, String currentPkg);
    }

    private final Context context;
    private final Host host;
    private final int bgColor;
    private final int textColor;
    private final int dividerColor;

    private android.app.Dialog dialog;

    public FloatingToolbox(Context context, Host host) {
        // 服务拿不到 Activity 主题，套一层 ThemedContext 才能跟随效果/背景/主色预设。
        this.context = com.wumin.core.ui.ThemedContext.wrap(context);
        this.host = host;
        this.bgColor = themeColor(this.context, "colorSurfaceContainerHigh",
                androidx.core.content.ContextCompat.getColor(this.context, com.wumin.core.R.color.theme_surface_container_high));
        this.textColor = themeColor(this.context, "colorOnSurface",
                androidx.core.content.ContextCompat.getColor(this.context, com.wumin.core.R.color.theme_on_surface));
        this.dividerColor = themeColor(this.context, "colorOutline",
                androidx.core.content.ContextCompat.getColor(this.context, com.wumin.core.R.color.theme_outline));
    }

    /** 主题属性优先，解析失败用调用方给的字面量兜底。 */
    private static int themeColor(Context ctx, String attr, int fallback) {
        TypedValue tv = new TypedValue();
        int resId = ctx.getResources().getIdentifier(attr, "attr", ctx.getPackageName());
        if (resId == 0 || !ctx.getTheme().resolveAttribute(resId, tv, true)) return fallback;
        if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return tv.data;
        }
        try {
            return androidx.core.content.ContextCompat.getColor(ctx, tv.resourceId);
        } catch (Exception e) {
            return fallback;
        }
    }

    public boolean isShowing() {
        return dialog != null;
    }

    public void show() {
        if (dialog != null) return;

        String currentPkg = host.foregroundPackage();
        String currentActivity = host.currentActivityInfo();

        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadius(dp(16));
        gd.setStroke(dp(1), dividerColor);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(gd);
        int padH = dp(24), padV = dp(12);
        root.setPadding(padH, padV, padH, padV);

        String[] items = {
                "打开无障碍设置",
                "当前包名: " + (currentPkg.isEmpty() ? "(未知)" : currentPkg),
                "当前活动: " + currentActivity,
                "打开主界面",
                "退出悬浮窗"
        };

        for (int i = 0; i < items.length; i++) {
            if (i > 0) {
                View divider = new View(context);
                divider.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
                divider.setBackgroundColor(dividerColor);
                root.addView(divider);
            }
            final int idx = i;
            TextView tv = new TextView(context);
            tv.setText(items[i]);
            tv.setTextColor(textColor);
            tv.setTextSize(15);
            tv.setPadding(0, dp(12), 0, dp(12));
            tv.setOnClickListener(v -> {
                dismiss();
                host.onAction(idx, currentPkg);
            });
            root.addView(tv);
        }

        android.app.Dialog d = new android.app.Dialog(context);
        d.setContentView(root);
        d.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
        d.getWindow().setDimAmount(0f);
        d.getWindow().setBackgroundDrawable(new ColorDrawable(0x00000000));
        d.setOnDismissListener(x -> dialog = null);
        d.show();
        dialog = d;
    }

    public void dismiss() {
        if (dialog != null) {
            dialog.dismiss();
            dialog = null;
        }
    }

    private int dp(int dps) {
        return (int) (dps * context.getResources().getDisplayMetrics().density + 0.5f);
    }
}
