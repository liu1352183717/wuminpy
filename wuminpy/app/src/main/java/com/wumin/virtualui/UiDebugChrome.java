package com.wumin.virtualui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 悬浮 Activity 与虚拟屏预览共用的一套窗口 chrome：同样高度的深色标题栏、标题垂直居中、
 * 同样的 — / ✕ 按钮、同样的圆角描边（ViewOverlay 画在最上层，
 * 不会被圆角裁剪；border 可完整包住四角）。
 */
final class UiDebugChrome {

    static final int HEADER_BG = Color.argb(255, 28, 29, 33);
    static final int BORDER_COLOR = Color.argb(240, 86, 76, 98);
    static final float RADIUS_DP = 12f;
    /** 右下角不可见缩放到拖拽区边长（dp）：贴角、足够大，方便手指按到。 */
    static final int RESIZE_CORNER_DP = 56;

    private UiDebugChrome() {
    }

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static int headerHeight(Context context) {
        return dp(context, 40f);
    }

    static final class Header {
        LinearLayout view;
        TextView title;
        TextView minimize;
        TextView close;
    }

    static Header buildHeader(Context context, String titleText, int headerHeight,
                              View.OnClickListener onMinimize, View.OnClickListener onClose) {
        Header h = new Header();
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(HEADER_BG);
        bar.setPadding(dp(context, 12), 0, dp(context, 4), 0);

        TextView title = new TextView(context);
        title.setText(titleText);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        // 标题在整条 bar 里垂直居中、水平靠左（之前 float 的 TextView 高度 match_parent
        // 而默认 gravity 偏上，所以文字看起来贴着上边）。
        title.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        title.setIncludeFontPadding(false);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        TextView minimize = makeButton(context, "—", "最小化 / 展开", onMinimize);
        bar.addView(minimize, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView close = makeButton(context, "✕", "关闭", onClose);
        bar.addView(close, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        h.view = bar;
        h.title = title;
        h.minimize = minimize;
        h.close = close;
        return h;
    }

    private static TextView makeButton(Context context, String text, String desc,
                                       View.OnClickListener listener) {
        TextView b = new TextView(context);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(context, 10), 0, dp(context, 10), 0);
        b.setIncludeFontPadding(false);
        b.setContentDescription(desc);
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(listener);
        return b;
    }

    /**
     * 把描边画到 view 的 ViewOverlay（所有子视图之上），随布局更新 bounds。
     * 不消费触摸；描边画在圆角路径内侧，不会像 background stroke 那样被 clipToOutline 剪掉四角。
     */
    static BorderDrawable attachBorder(final View view, float density) {
        final BorderDrawable d = new BorderDrawable(density);
        view.getOverlay().add(d);
        d.setBounds(0, 0, view.getWidth(), view.getHeight());
        view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                d.setBounds(0, 0, r - l, b - t));
        return d;
    }

    static final class BorderDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float radius;
        private final float stroke;

        BorderDrawable(float density) {
            radius = RADIUS_DP * density;
            stroke = Math.max(1f, Math.round(1.5f * density));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(BORDER_COLOR);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float half = stroke / 2f;
            rect.set(b.left + half, b.top + half, b.right - half, b.bottom - half);
            canvas.drawRoundRect(rect, radius, radius, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
