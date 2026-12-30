package com.wumin.core.ui;

import com.wumin.core.AppConfig;
import com.wumin.core.effect.EffectManager;
import com.wumin.core.effect.EffectRegistry;
import com.wumin.core.effect.EffectSpec;
import com.wumin.core.ui.accent.AccentStore;
import com.wumin.core.ui.accent.ThemeReloader;
import com.wumin.core.ui.accent.ThemeRuntime;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.LayoutRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * 页面外壳唯一基类（原 BaseEffectActivity 已并入，2026-12-12）。
 *
 * <p>承担三件事，页面只写业务：</p>
 * <ol>
 *   <li>效果层：onCreate 里按 EffectSpec 叠主题 overlay；onContentChanged 里把渐变/玻璃背景铺满整窗。</li>
 *   <li>页壳：布局带 {@code @id/app_bar} / {@code @id/toolbar} 时自动去阴影、吃状态栏内边距。</li>
 *   <li>底色：默认效果下把窗口、状态栏、导航栏、页面根视图统一刷成同一个 surfaceContainer，
 *       避免「状态栏一条、顶栏一条、内容一条」的多段底色。</li>
 * </ol>
 *
 * <p>脚本宿主（PythonUIActivity）与终端页自己画满屏，覆写
 * {@link #paintsPageBackground()} 返回 false 即可跳过第 3 步。</p>
 */
public abstract class BaseHostActivity extends AppCompatActivity {

    private boolean customInsets;
    private View contentRoot;
    private boolean backdropInstalled;

    /** 密集文本页（日志、崩溃日志、代码区）应返回 false：半透明底会让文字随背景渐变发灰。 */
    protected boolean participatesInEffect() {
        return true;
    }

    /** 本页实际生效的效果：不参与效果的页面固定用默认效果（实底）。 */
    protected final EffectSpec currentEffect() {
        return participatesInEffect() ? EffectRegistry.current() : EffectRegistry.DEFAULT;
    }

    /** 页面自己处理系统栏（Compose / 游戏 / 终端）。返回 true 时基类不再给内容根补内边距。 */
    protected boolean handlesOwnInsets() {
        return false;
    }

    /**
     * 本页是否跟随 App 的配色（背景档 + 主色）。
     *
     * <p>用户自己画的界面（脚本 UI 宿主）返回 false：窗口和控件用基准主题的 surface，
     * 只按日/夜给深浅资源，不再叠 App 的背景与主色 overlay —— 否则脚本里写死的颜色
     * 会和 App 配色打架（例如日间 + ink 背景，脚本页面被带成深底）。</p>
     */
    protected boolean followsAppPalette() {
        return true;
    }

    /** 页面是否由基类统一铺底色；全屏自绘页返回 false。 */
    protected boolean paintsPageBackground() {
        return true;
    }

    /**
     * 配色/主题切换时是否重建本页。
     *
     * <p>默认跟随 {@link #paintsPageBackground()}：自己画满屏的页面（终端、脚本 UI 宿主）
     * 重建会打断正在运行的任务，配色切换时让它们保持原样。</p>
     */
    protected boolean reloadsOnThemeChange() {
        return paintsPageBackground();
    }

    /**
     * 不跟 App 配色的页面（脚本 UI 宿主）：把本 Activity 的资深深浅钉在<b>浅色</b>。
     *
     * <p>脚本界面由用户代码自绘，颜色通常写死（浅底深字）。若是跟着 App 走，
     * 夜间模式或深背景档下会变成深底深字。这里连同 {@code App.onCreate} 里的
     * {@code MODE_NIGHT_NO} 双保险：AppCompat 会在 attach 之后按 delegate 重新包一层
     * Configuration，所以两处都要设。</p>
     */
    @Override
    protected void attachBaseContext(Context newBase) {
        if (followsAppPalette()) {
            super.attachBaseContext(newBase);
            return;
        }
        Configuration cfg = new Configuration(newBase.getResources().getConfiguration());
        cfg.uiMode = (cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | Configuration.UI_MODE_NIGHT_NO;
        super.attachBaseContext(newBase.createConfigurationContext(cfg));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (followsAppPalette()) {
            // 深浅资源要跟背景档走：日间模式也可能选了 ink/navy，
            // 不先同步的话对话框、菜单、框架文字会拿到浅色资源里的深字（深底深字）。
            ThemeRuntime.applyNightMode(this, AppConfig.INSTANCE.getThemeMode());
            EffectSpec spec = currentEffect();
            if (spec.overlay != 0) {
                // 用 applyStyle 叠加，不要 setTheme 整体替换：后者会丢掉 manifest 里的 NoActionBar 等基础设定。
                getTheme().applyStyle(spec.overlay, true);
            }
            applyBgOverlay();
            applyAccentOverlay();
        }
        // 不跟 App 配色的页面（脚本宿主）不走上面这条路：它的深浅由 attachBaseContext
        // 里的 Configuration 决定，这里既不动 AppCompatDelegate，也不叠背景/主色 overlay。
        // 窗口内容统一延伸到系统栏区域。与效果无关，必须无条件做：
        // 否则背景层铺不到状态栏下面，玻璃效果顶部会断一条。
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        // 登记到 ThemeReloader：配色页选完色后靠它重建活页面，否则已经画好的页面不会变。
        ThemeReloader.register(this, reloadsOnThemeChange());
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void onDestroy() {
        ThemeReloader.unregister(this);
        super.onDestroy();
    }

    /** 同一个 Activity 内只判一次模式：背景、主色必须取同一侧，否则切夜间会串。 */
    private boolean isNightMode() {
        // 这里判的是"主色/背景取哪一档"（用户选的日/夜），不是资源深浅：
        // 日间模式也可能选 ink/navy 这种深色背景档，深浅由 ThemeRuntime 单独同步给 AppCompat，
        // 两者解耦，否则日间 + 深背景时会把主色偷偷换成夜间档。
        int mode = AppConfig.INSTANCE.getThemeMode();
        return ThemeRuntime.nightPalette(mode);
    }

    /** 应用用户选择的日/夜背景 overlay；只覆盖 surface 系，不影响效果层。 */
    private void applyBgOverlay() {
        getTheme().applyStyle(AccentStore.getBg(this, isNightMode()).overlayRes(), true);
    }

    private void applyAccentOverlay() {
        getTheme().applyStyle(AccentStore.get(this, isNightMode()).overlayRes(), true);
    }

    /** 用布局当页面骨架：setContentView + 接线。 */
    protected void setPageLayout(@LayoutRes int layoutRes) {
        setContentView(layoutRes);
        applyPageChrome();
    }

    /** 自己 setContentView（例如 ViewBinding）之后调用，接线顶栏与系统栏配色。 */
    protected void applyPageChrome() {
        View appBar = findViewById(R.id.app_bar);
        if (appBar != null) {
            appBar.setElevation(0f);
            appBar.setStateListAnimator(null);
            applySystemBarInsets(appBar, null, null);
        }
        // 默认效果下把顶栏与状态栏刷成同一个实色：否则会出现「状态栏一条、顶栏一条、内容一条」。
        if (paintsPageBackground() && EffectRegistry.current() == EffectRegistry.DEFAULT) {
            int solid = resolveColor(com.google.android.material.R.attr.colorSurface);
            if (solid == 0) solid = resolveColor(com.google.android.material.R.attr.colorSurface);
            if (solid != 0) {
                if (appBar != null) appBar.setBackgroundColor(solid);
                getWindow().setStatusBarColor(solid);
            }
        }        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .setAppearanceLightStatusBars(!EffectManager.isNight(this));
    }

    @Override
    public void onContentChanged() {
        super.onContentChanged();
        ViewGroup content = findViewById(android.R.id.content);
        if (content == null || content.getChildCount() == 0) return;
        contentRoot = content.getChildAt(0);
        if (!followsAppPalette()) {
            // 脚本自己的界面：不铺 App 的背景层，窗口底色就是基准主题的 surface。
            installDefaultInsets();
            return;
        }
        if (!backdropInstalled) {
            backdropInstalled = true;
            EffectManager.installBackdrop(this, contentRoot, currentEffect());
        }
        installDefaultInsets();
        if (paintsPageBackground() && EffectRegistry.current() == EffectRegistry.DEFAULT) {
            applySolidBackground(content);
        }
    }

    /**
     * 默认效果：把窗口、系统栏、页面根视图刷成同一个 surfaceContainer 实色。
     * 玻璃等效果下不刷：它们要的是 EffectManager 铺的渐变/研磨背景。
     */
    private void applySolidBackground(ViewGroup content) {
        int solid = resolveColor(com.google.android.material.R.attr.colorSurface);
        if (solid == 0) solid = resolveColor(com.google.android.material.R.attr.colorSurface);
        if (solid == 0) return;
        getWindow().setStatusBarColor(solid);
        getWindow().setNavigationBarColor(solid);
        getWindow().setBackgroundDrawable(new ColorDrawable(solid));
        for (int i = 0; i < content.getChildCount(); i++) {
            content.getChildAt(i).setBackgroundColor(solid);
        }
    }

    /** 把当前效果的背景层铺满整个窗口。onContentChanged 已自动做，只有需要在 setContentView 之前接管时才用。 */
    protected void installBackdrop(View root) {
        backdropInstalled = true;
        EffectManager.installBackdrop(this, root, currentEffect());
    }

    /** 页面级系统栏内边距：顶栏、侧边抽屉、底栏。传 null 表示没有这一段。 */
    protected void applySystemBarInsets(View appBar, View sidePanel, View bottomBar) {
        customInsets = true;
        if (contentRoot != null) contentRoot.setPadding(0, 0, 0, 0);

        final int bottomTop = bottomBar == null ? 0 : bottomBar.getPaddingTop();
        final int bottomBottom = bottomBar == null ? 0 : bottomBar.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(getWindow().getDecorView(), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            if (appBar != null) appBar.setPadding(0, bars.top, 0, 0);
            if (sidePanel != null) sidePanel.setPadding(0, bars.top, 0, bars.bottom);
            if (bottomBar != null) {
                bottomBar.setPadding(0, bottomTop, 0, bottomBottom + bars.bottom);
            }
            return insets;
        });
    }

    /**
     * 临时接管系统栏颜色与图标明暗（品牌启动画面等），调用方应在结束后用保存的原值再调用一次恢复。
     * 页面不直接写 Window 颜色，保证系统栏着色仍由基类统一收口。
     */
    protected final void applyTemporarySystemBars(int statusColor, int navigationColor,
                                                  boolean lightStatusIcons, boolean lightNavigationIcons) {
        getWindow().setStatusBarColor(statusColor);
        getWindow().setNavigationBarColor(navigationColor);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .setAppearanceLightStatusBars(lightStatusIcons);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .setAppearanceLightNavigationBars(lightNavigationIcons);
    }

    /** 默认行为：整块内容避开系统栏；页面调了 applySystemBarInsets 就让位。 */
    private void installDefaultInsets() {
        if (customInsets || handlesOwnInsets()) return;
        ViewCompat.setOnApplyWindowInsetsListener(getWindow().getDecorView(), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            if (!customInsets && contentRoot != null) {
                contentRoot.setPadding(0, bars.top, 0, bars.bottom);
            }
            return insets;
        });
    }

    /** 解析主题属性为实际颜色；解析不到返回 0，交给系统默认。 */
    private int resolveColor(int attr) {
        TypedValue value = new TypedValue();
        if (!getTheme().resolveAttribute(attr, value, true)) return 0;
        return value.resourceId != 0 ? ContextCompat.getColor(this, value.resourceId) : value.data;
    }
}
