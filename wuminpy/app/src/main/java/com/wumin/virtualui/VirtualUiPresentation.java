package com.wumin.virtualui;

import android.app.Presentation;
import android.content.Context;
import android.os.Bundle;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * 跑在虚拟屏上的 Presentation，只负责提供全屏内容容器给 wumin.ui 挂根 View。
 *
 * <p>主题由 app 的 {@code Theme.Wuminpy.VirtualUi} 提供（windowIsFloating=false、
 * windowBackground 等），窗口铺满 1080x1920 虚拟屏。</p>
 */
final class VirtualUiPresentation extends Presentation {

    interface Listener {
        void onPresentationDismissed();
    }

    private FrameLayout contentContainer;
    private Listener listener;

    VirtualUiPresentation(Context outerContext, Display display, int themeResId) {
        super(outerContext, display, themeResId);
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout content = new FrameLayout(getContext());
        content.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(content);
        contentContainer = content;
        configureWindow();
        setOnDismissListener(dialog -> {
            if (listener != null) {
                listener.onPresentationDismissed();
            }
        });
    }

    private void configureWindow() {
        Window w = getWindow();
        if (w == null) {
            return;
        }
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setGravity(Gravity.TOP | Gravity.START);
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        WindowManager.LayoutParams lp = w.getAttributes();
        lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
        lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
        lp.dimAmount = 0f;
        w.setAttributes(lp);
    }

    /** 当前可用的内容容器；未 show 或已 dismiss 时可能为 null。 */
    View getContentRoot() {
        return contentContainer;
    }

    /** 把 wumin.ui 根 View 挂到虚拟屏窗口上（主线程调用）。 */
    void addScriptView(View view, ViewGroup.LayoutParams lp) {
        if (contentContainer == null) {
            throw new IllegalStateException("虚拟屏 Presentation 还没有内容容器（未 show）");
        }
        ViewParent parent = view.getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(view);
        }
        if (lp != null) {
            contentContainer.addView(view, lp);
        } else {
            contentContainer.addView(view);
        }
    }
}
