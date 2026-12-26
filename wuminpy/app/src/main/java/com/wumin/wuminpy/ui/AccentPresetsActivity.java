package com.wumin.wuminpy.ui;

import java.util.Arrays;
import java.util.List;

import com.google.android.material.card.MaterialCardView;
import com.wumin.core.AppConfig;
import com.wumin.core.effect.EffectRegistry;
import com.wumin.core.ui.BaseHostActivity;
import com.wumin.core.ui.accent.AccentPreset;
import com.wumin.core.ui.accent.AccentStore;
import com.wumin.core.ui.accent.ThemeReloader;
import com.wumin.core.ui.accent.ThemeRuntime;
import com.wumin.wuminpy.R;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 配色方案页（2026-12-25 改版，参考系统「主题」页）。
 *
 * <p>页面分三块：明暗（浅色/深色/跟随系统三张预览卡）、配色（主色圆点 + 背景色块，
 * 右上角切换正在编辑日间还是夜间）、界面效果（默认/玻璃/高对比三张示意卡）。
 * 选完不退出页面，就地重建并按新主题刷新；编辑中的日/夜侧与滚动位置通过
 * {@link #onSaveInstanceState(Bundle)} 保留。</p>
 */
public class AccentPresetsActivity extends BaseHostActivity {

    private static final String STATE_EDITING_NIGHT = "editing_night";
    private static final int ACCENT_COLUMNS = 5;
    private static final int EFFECT_COLUMNS = 3;

    private final List<AccentPreset> accents = Arrays.asList(AccentPreset.values());
    private boolean editingNight;

    private RecyclerView listAccent;
    private RecyclerView listBg;
    private TextView sideDay;
    private TextView sideNight;

    private MaterialCardView modeLightCard;
    private MaterialCardView modeDarkCard;
    private MaterialCardView modeSystemCard;
    private TextView modeLightLabel;
    private TextView modeDarkLabel;
    private TextView modeSystemLabel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageLayout(R.layout.activity_accent_presets);

        editingNight = savedInstanceState != null
                ? savedInstanceState.getBoolean(STATE_EDITING_NIGHT, isActiveNight())
                : isActiveNight();

        ImageButton back = findViewById(R.id.btn_back);
        back.setOnClickListener(v -> finish());

        bindModeOptions();

        listAccent = findViewById(R.id.list_accent);
        listAccent.setLayoutManager(new GridLayoutManager(this, ACCENT_COLUMNS));
        listAccent.setItemAnimator(null);
        listBg = findViewById(R.id.list_bg);
        listBg.setLayoutManager(new GridLayoutManager(this, ACCENT_COLUMNS));
        listBg.setItemAnimator(null);

        RecyclerView listEffect = findViewById(R.id.list_effect);
        listEffect.setLayoutManager(new GridLayoutManager(this, EFFECT_COLUMNS));
        listEffect.setItemAnimator(null);
        listEffect.setAdapter(new EffectOptionAdapter(this::pickEffect));

        sideDay = findViewById(R.id.side_day);
        sideNight = findViewById(R.id.side_night);
        sideDay.setOnClickListener(v -> selectPaletteSide(false));
        sideNight.setOnClickListener(v -> selectPaletteSide(true));

        bindPaletteSide(editingNight);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        outState.putBoolean(STATE_EDITING_NIGHT, editingNight);
        super.onSaveInstanceState(outState);
    }

    /** 当前实际生效的是夜间配色吗（跟随系统时按真实系统夜间状态）。 */
    private boolean isActiveNight() {
        return ThemeRuntime.nightPalette(AppConfig.INSTANCE.getThemeMode());
    }

    // ── 明暗：浅色 / 深色 / 跟随系统 ──────────────────────────────

    private void bindModeOptions() {
        ThemePreviewView lightPreview = findViewById(R.id.mode_light_preview);
        lightPreview.setMode(ThemePreviewView.MODE_LIGHT);
        ThemePreviewView darkPreview = findViewById(R.id.mode_dark_preview);
        darkPreview.setMode(ThemePreviewView.MODE_DARK);
        ThemePreviewView systemPreview = findViewById(R.id.mode_system_preview);
        systemPreview.setMode(ThemePreviewView.MODE_SYSTEM);

        modeLightCard = findViewById(R.id.mode_light_card);
        modeDarkCard = findViewById(R.id.mode_dark_card);
        modeSystemCard = findViewById(R.id.mode_system_card);
        modeLightLabel = findViewById(R.id.mode_light_label);
        modeDarkLabel = findViewById(R.id.mode_dark_label);
        modeSystemLabel = findViewById(R.id.mode_system_label);

        findViewById(R.id.mode_light).setOnClickListener(
                v -> selectThemeMode(ThemeRuntime.MODE_LIGHT));
        findViewById(R.id.mode_dark).setOnClickListener(
                v -> selectThemeMode(ThemeRuntime.MODE_DARK));
        findViewById(R.id.mode_system).setOnClickListener(
                v -> selectThemeMode(ThemeRuntime.MODE_FOLLOW_SYSTEM));

        updateModeCards();
    }

    private void selectThemeMode(int mode) {
        if (AppConfig.INSTANCE.getThemeMode() == mode) {
            return;
        }
        AppConfig.INSTANCE.setThemeMode(mode);
        // 主色/背景预设的日/夜侧跟着新的明暗选择走。
        editingNight = ThemeRuntime.nightPalette(mode);
        boolean flipped = ThemeRuntime.applyNightMode(this, mode);
        if (!flipped) {
            ThemeReloader.recreateAll();
        }
    }

    private void updateModeCards() {
        int mode = AppConfig.INSTANCE.getThemeMode();
        int primary = themeColor(androidx.appcompat.R.attr.colorPrimary);
        int variant = themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant);
        int outline = themeColor(com.google.android.material.R.attr.colorOutlineVariant);
        styleModeCard(modeLightCard, modeLightLabel,
                mode == ThemeRuntime.MODE_LIGHT, primary, variant, outline);
        styleModeCard(modeDarkCard, modeDarkLabel,
                mode == ThemeRuntime.MODE_DARK, primary, variant, outline);
        styleModeCard(modeSystemCard, modeSystemLabel,
                mode == ThemeRuntime.MODE_FOLLOW_SYSTEM, primary, variant, outline);
    }

    private void styleModeCard(MaterialCardView card, TextView label, boolean selected,
                               int primary, int variant, int outline) {
        float density = getResources().getDisplayMetrics().density;
        card.setStrokeColor(selected ? primary : outline);
        card.setStrokeWidth(Math.max(1, Math.round((selected ? 2f : 1f) * density)));
        label.setTextColor(selected ? primary : variant);
        label.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        card.setSelected(selected);
    }

    // ── 配色：主色圆点 + 背景色块（日间/夜间分别保存） ───────────

    private void selectPaletteSide(boolean night) {
        if (editingNight == night) {
            return;
        }
        bindPaletteSide(night);
    }

    private void bindPaletteSide(boolean night) {
        editingNight = night;
        sideDay.setSelected(!night);
        sideNight.setSelected(night);

        Context paletteContext = createPaletteContext(night);
        listAccent.setAdapter(new AccentSwatchAdapter(paletteContext, accents,
                AccentStore.get(this, night), this::pickAccent));
        // 背景色块始终按各档的「标志色」显示（米白/淡雅灰/浅紫/墨黑/深蓝）。
        // 夜间资源里这五档全部是深底暗色，照夜间资源取色会五块看起来全是黑的；
        // 这里用日间资源取预览色只为识别档位，真正应用夜间背景仍走夜间表面色。
        Context bgPreviewContext = createPaletteContext(false);
        listBg.setAdapter(new BgSwatchAdapter(bgPreviewContext,
                AccentStore.getBg(this, night), this::pickBg));
    }

    /**
     * 取指定日/夜档的预览色。用配置覆盖过的上下文去取颜色资源，这样在日间模式下
     * 编辑夜间配色时，圆点显示的也是夜间那套颜色，而不是当前页面的资源值。
     */
    private Context createPaletteContext(boolean night) {
        Configuration cfg = new Configuration(getResources().getConfiguration());
        cfg.uiMode = (cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (night ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return createConfigurationContext(cfg);
    }

    private void pickAccent(@NonNull AccentPreset preset) {
        if (AccentStore.get(this, editingNight) == preset) {
            return;
        }
        AccentStore.set(this, editingNight, preset);
        applyPaletteChange();
    }

    private void pickBg(@NonNull com.wumin.core.ui.accent.BgPreset preset) {
        if (AccentStore.getBg(this, editingNight) == preset) {
            return;
        }
        AccentStore.setBg(this, editingNight, preset);
        applyPaletteChange();
    }

    /**
     * 配色写盘后立即生效：背景档深浅可能翻转，此时由 AppCompat 自动重建；
     * 否则用 ThemeReloader 重建所有活页面。本页不 finish，重建后留在原地。
     */
    private void applyPaletteChange() {
        boolean flipped = ThemeRuntime.applyNightMode(this, AppConfig.INSTANCE.getThemeMode());
        if (!flipped) {
            ThemeReloader.recreateAll();
        }
    }

    // ── 界面效果：默认 / 玻璃 / 高对比 ───────────────────────────

    private void pickEffect(int slot) {
        if (EffectRegistry.currentIndex() == slot) {
            return;
        }
        EffectRegistry.setCurrentByIndex(slot);
        ThemeReloader.recreateAll();
    }

    private int themeColor(int attr) {
        TypedValue tv = new TypedValue();
        if (getTheme().resolveAttribute(attr, tv, true)) {
            return tv.resourceId != 0 ? ContextCompat.getColor(this, tv.resourceId) : tv.data;
        }
        return 0;
    }
}
