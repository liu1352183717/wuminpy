package com.wumin.wuminpy.ui;

import java.util.Arrays;
import java.util.List;

import com.google.android.material.appbar.MaterialToolbar;
import com.wumin.core.ui.accent.AccentPreset;
import com.wumin.core.ui.accent.AccentStore;
import com.wumin.core.ui.BaseHostActivity;
import com.wumin.wuminpy.R;

import android.os.Bundle;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/** 自定义配色：日间/夜间各一套预设，选中即生效（重建当前页）。 */
public class AccentPresetsActivity extends BaseHostActivity {

    private final List<AccentPreset> all = Arrays.asList(AccentPreset.values());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageLayout(R.layout.activity_accent_presets);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        if (toolbar != null) {
            toolbar.setTitle(R.string.accent_page_title);
            toolbar.setNavigationOnClickListener(v -> finish());
        }

        boolean night = isNight();
        RecyclerView day = findViewById(R.id.list_day);
        RecyclerView nightList = findViewById(R.id.list_night);
        bind(day, false);
        bind(nightList, true);
        bindBg(findViewById(R.id.list_bg_day), false);
        bindBg(findViewById(R.id.list_bg_night), true);
        if (night) {
            Toast.makeText(this, R.string.accent_night_hint, Toast.LENGTH_SHORT).show();
        }
    }

    private boolean isNight() {
        return com.wumin.core.effect.EffectManager.isNight(this);
    }

    private void bind(RecyclerView list, boolean night) {
        if (list == null) {
            return;
        }
        list.setLayoutManager(new LinearLayoutManager(this));
        AccentPreset current = AccentStore.get(this, night);
        list.setAdapter(new AccentSwatchAdapter(all, current, preset -> pick(preset, night)));
    }

    private void bindBg(RecyclerView list, boolean night) {
        if (list == null) {
            return;
        }
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(new BgSwatchAdapter(
                AccentStore.getBg(this, night),
                bg -> {
                    AccentStore.setBg(this, night, bg);
                    Toast.makeText(this, R.string.accent_applied, Toast.LENGTH_SHORT).show();
                    applyAndRefresh();
                }));
    }

    private void pick(@NonNull AccentPreset preset, boolean night) {
        AccentStore.set(this, night, preset);
        Toast.makeText(this, R.string.accent_applied, Toast.LENGTH_SHORT).show();
        applyAndRefresh();
    }

    /**
     * 存完色后统一刷新。
     *
     * <p>背景档决定框架资源的深浅（日间模式也可能选 ink/navy）：深浅真的翻转时，
     * AppCompat 会自己重建所有在活页面，这里就不能再 rebuild 一次，否则连重建两轮会闪。</p>
     */
    private void applyAndRefresh() {
        boolean flipped = com.wumin.core.ui.accent.ThemeRuntime.applyNightMode(
                this, com.wumin.core.AppConfig.INSTANCE.getThemeMode());
        if (!flipped) {
            com.wumin.core.ui.accent.ThemeReloader.recreateAll();
        }
        finish();
    }
}
