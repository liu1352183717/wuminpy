package com.wumin.wuminpy.drawer;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.view.View;

import androidx.drawerlayout.widget.DrawerLayout;

import com.wumin.core.effect.EffectManager;
import com.wumin.core.effect.EffectRegistry;
import com.wumin.core.effect.EffectSpec;

/**
 * 抽屉抓帧磨砂的接线。见 docs/archive/effect-system-plan.md §4.1b。
 *
 * <p>任何页面只要有一块 {@link DrawerLayout} 和一块"要被磨砂的面板"，
 * 调一次 {@link #bind(DrawerLayout, View)} 就有磨砂效果，不需要知道是哪个效果：
 * 是否抓帧、抓完怎么调色，全部由 {@link EffectSpec} 决定。</p>
 *
 * <p>只在打开抽屉时抓一帧、模糊、缓存；滑动过程复用同一张位图，
 * 不进每帧渲染管线——这是本机（API 29 没有 RenderEffect）能做到"真玻璃"的唯一路径。</p>
 */
public final class FrostDrawerBinder {

    private FrostDrawerBinder() {
    }

    public static void bind(DrawerLayout drawerLayout, View panel) {
        if (drawerLayout == null || panel == null) return;
        drawerLayout.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            private boolean captured;

            @Override
            public void onDrawerSlide(View drawerView, float slideOffset) {
                if (captured || slideOffset <= 0.02f) return;
                if (!EffectRegistry.current().usesCaptureFrost()) return;
                captured = true;
                // 放到下一帧：别和抽屉动画抢同一帧的预算
                drawerLayout.post(() -> capture(drawerLayout, panel));
            }

            @Override
            public void onDrawerClosed(View drawerView) {
                captured = false;
            }
        });
    }

    private static void capture(DrawerLayout drawerLayout, View panel) {
        Activity activity = (Activity) drawerLayout.getContext();
        EffectSpec spec = EffectRegistry.current();
        if (!spec.usesCaptureFrost()) return;
        Bitmap bitmap = EffectManager.frostBehind(activity, drawerLayout, panel, spec);
        if (bitmap == null) return;
        panel.setBackground(new BitmapDrawable(drawerLayout.getResources(), bitmap));
    }
}
