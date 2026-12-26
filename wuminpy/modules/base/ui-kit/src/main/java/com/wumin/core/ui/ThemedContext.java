package com.wumin.core.ui;

import com.wumin.core.AppConfig;
import com.wumin.core.effect.EffectRegistry;
import com.wumin.core.effect.EffectSpec;
import com.wumin.core.ui.accent.AccentStore;
import com.wumin.core.ui.accent.ThemeRuntime;

import android.content.Context;
import android.view.ContextThemeWrapper;

/**
 * 给「不是 Activity 的视图树」准备一个叠好主题的 Context。
 *
 * <p>Activity 走 {@link BaseHostActivity#onCreate} 会把效果 overlay、背景预设、主色预设
 * 依次 applyStyle 到自己的主题上；但悬浮聊天、AI 内容视图、程序化创建的对话框用的是
 * {@code applicationContext} 或裸 {@code Theme.Wuminpy}，只有基础主题、没有这三层叠加，
 * 于是同一个应用里会出现「主界面是玫红、AI 面板还是默认蓝」这类不一致。
 *
 * <p>把叠色逻辑收敛到这里，凡是要 inflate 或 new 控件的非 Activity 场景都从
 * {@code ThemedContext.wrap(ctx)} 取 Context。
 */
public final class ThemedContext {

    private ThemedContext() {
    }

    /** 基础主题 + 效果 overlay + 背景预设 + 主色预设，全部按当前日/夜取值。 */
    public static Context wrap(Context base) {
        ContextThemeWrapper wrapper = new ContextThemeWrapper(base, com.wumin.core.R.style.Theme_Wuminpy);
        boolean night = ThemeRuntime.nightPalette(AppConfig.INSTANCE.getThemeMode());

        EffectSpec spec = EffectRegistry.current();
        if (spec != null && spec.overlay != 0) {
            wrapper.getTheme().applyStyle(spec.overlay, true);
        }
        wrapper.getTheme().applyStyle(AccentStore.getBg(wrapper, night).overlayRes(), true);
        wrapper.getTheme().applyStyle(AccentStore.get(wrapper, night).overlayRes(), true);
        return wrapper;
    }
}
