package com.wumin.floating;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

/**
 * 悬浮球上的科幻 HUD 工具箱：查看前台应用、打开无障碍设置、复制包名、回到主界面或退出。
 *
 * <p>只读取无障碍服务已提供的轻量状态，不执行 dumpsys。前台包名不可用时显示明确原因
 * 并隐藏复制动作；深色半透明面板配当前主题色派生的霓虹描边，与悬浮球/扇形菜单保持同一视觉语言。</p>
 */
public final class FloatingToolbox {
    public static final int ACTION_ACCESSIBILITY = 0;
    public static final int ACTION_COPY_PACKAGE = 1;
    public static final int ACTION_OPEN_MAIN = 2;
    public static final int ACTION_EXIT = 3;

    /** 弹窗需要向服务询问的数据与行为。 */
    public interface Host {
        /** 当前前台包名；不可用时返回空字符串，不得返回 null。 */
        String foregroundPackage();

        boolean accessibilityConnected();

        /** 用户点了某个动作；工具箱已经先收起。 */
        void onAction(int index, String currentPkg);
    }

    private final Context context;
    private final Host host;
    private android.app.Dialog dialog;

    public FloatingToolbox(Context context, Host host) {
        this.context = com.wumin.core.ui.ThemedContext.wrap(context);
        this.host = host;
    }

    public boolean isShowing() {
        return dialog != null && dialog.isShowing();
    }

    public void show() {
        if (dialog != null) return;

        String pkg = host.foregroundPackage();
        pkg = pkg == null ? "" : pkg.trim();
        boolean connected = host.accessibilityConnected();
        FloatingHudPalette palette = FloatingHudPalette.from(context);

        GradientDrawable panel = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{
                        ColorUtils.setAlphaComponent(palette.panelTop, 0xFC),
                        ColorUtils.setAlphaComponent(palette.panelBottom, 0xFC)});
        panel.setCornerRadius(dp(18));
        panel.setStroke(Math.max(1, dp(1)), ColorUtils.setAlphaComponent(palette.accent, 0xAA));

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(panel);
        int padH = dp(20);
        root.setPadding(padH, dp(15), padH, dp(8));

        TextView overline = new TextView(context);
        overline.setText("WUMIN // FLOAT HUD");
        overline.setTextColor(palette.titleText);
        overline.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        overline.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        overline.setLetterSpacing(0.14f);
        root.addView(overline);

        TextView title = new TextView(context);
        title.setText("悬浮工具箱");
        title.setTextColor(palette.titleText);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLetterSpacing(0.04f);
        title.setPadding(0, dp(2), 0, dp(10));
        root.addView(title);

        TextView status = new TextView(context);
        status.setText(connected ? "● ONLINE · 当前前台应用" : "○ OFFLINE · 无障碍服务未连接");
        status.setTextColor(connected ? palette.actionAccents[2] : palette.actionAccents[4]);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        status.setTypeface(Typeface.MONOSPACE);
        status.setLetterSpacing(0.04f);
        root.addView(status);

        TextView info = new TextView(context);
        if (!pkg.isEmpty()) {
            info.setText(pkg);
            info.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            info.setTextColor(palette.titleText);
            info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            info.setTextIsSelectable(true);
        } else {
            info.setText(connected ? "暂未获取到前台应用" : "开启后可读取并复制当前前台包名");
            info.setTextColor(palette.mutedText);
            info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        }
        info.setPadding(0, dp(5), 0, dp(12));
        root.addView(info);

        addDivider(root, palette);
        addAction(root, "▸  打开无障碍设置", ACTION_ACCESSIBILITY, palette.titleText, pkg, palette);
        if (!pkg.isEmpty()) {
            addAction(root, "▸  复制前台包名", ACTION_COPY_PACKAGE, palette.actionAccents[2], pkg, palette);
        }
        addAction(root, "▸  打开主界面", ACTION_OPEN_MAIN, palette.softText, pkg, palette);
        addAction(root, "×  退出悬浮窗", ACTION_EXIT, palette.actionAccents[4], pkg, palette);

        android.app.Dialog d = new android.app.Dialog(context);
        d.setContentView(root);
        d.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
        d.getWindow().setDimAmount(0f);
        d.getWindow().setBackgroundDrawable(new ColorDrawable(0x00000000));
        int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
        int dialogWidth = Math.max(dp(240), Math.min(dp(316), screenWidth - dp(32)));
        d.getWindow().setLayout(dialogWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        d.setOnDismissListener(x -> {
            if (dialog == d) dialog = null;
        });
        d.show();
        dialog = d;
    }

    private void addDivider(LinearLayout root, FloatingHudPalette palette) {
        View divider = new View(context);
        divider.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        divider.setBackgroundColor(ColorUtils.setAlphaComponent(palette.accent, 0x3D));
        root.addView(divider);
    }

    private void addAction(LinearLayout root, String label, int action, int color,
                           String pkg, FloatingHudPalette palette) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setGravity(android.view.Gravity.CENTER_VERTICAL);
        tv.setMinHeight(dp(48));
        tv.setPadding(dp(4), dp(12), dp(4), dp(12));
        tv.setLetterSpacing(0.025f);
        int ripple = selectableBackgroundRes();
        if (ripple != 0) {
            tv.setBackgroundResource(ripple);
            tv.setBackgroundTintList(ColorStateList.valueOf(
                    ColorUtils.setAlphaComponent(palette.accent, 0x55)));
        }
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setOnClickListener(v -> {
            dismiss();
            host.onAction(action, pkg);
        });
        root.addView(tv);
    }

    private int selectableBackgroundRes() {
        TypedValue out = new TypedValue();
        if (context.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackground, out, true)) {
            return out.resourceId;
        }
        return 0;
    }

    public void dismiss() {
        android.app.Dialog current = dialog;
        dialog = null;
        if (current != null) {
            try {
                current.dismiss();
            } catch (RuntimeException ignored) {
                // 窗口可能已因权限/进程生命周期被系统移除，忽略重复 dismiss。
            }
        }
    }

    private int dp(int dps) {
        return (int) (dps * context.getResources().getDisplayMetrics().density + 0.5f);
    }
}
