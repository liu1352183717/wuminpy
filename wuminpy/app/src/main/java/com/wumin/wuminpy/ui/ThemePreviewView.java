package com.wumin.wuminpy.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.wumin.wuminpy.R;

/**
 * 「明暗」三张卡片里的小屏预览插画：浅色 / 深色 / 跟随系统（左右分屏）。
 *
 * <p>插画主体颜色是固定的示意色（浅屏永远浅、深屏永远深），只有底部小圆点
 * 取当前主题主色，这样切换 Accent 时预览也跟着换色，但浅色和深色两张图始终
 * 不会长得一样。</p>
 */
public class ThemePreviewView extends View {

    public static final int MODE_LIGHT = 0;
    public static final int MODE_DARK = 1;
    public static final int MODE_SYSTEM = 2;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final RectF rect = new RectF();
    private int mode = MODE_LIGHT;

    public ThemePreviewView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public void setMode(int mode) {
        if (this.mode != mode) {
            this.mode = mode;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float inset = dp(1.5f);
        rect.set(inset, inset, w - inset, h - inset);
        float radius = dp(14.5f);
        if (mode == MODE_SYSTEM) {
            drawMock(canvas, rect, radius, true);
            canvas.save();
            clipPath.reset();
            clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW);
            canvas.clipPath(clipPath);
            canvas.clipRect(w / 2f, 0f, w, h);
            drawMock(canvas, rect, radius, false);
            canvas.restore();
        } else {
            drawMock(canvas, rect, radius, mode == MODE_LIGHT);
        }
    }

    private void drawMock(Canvas canvas, RectF bounds, float radius, boolean light) {
        int bg = color(light ? R.color.theme_preview_light_bg : R.color.theme_preview_dark_bg);
        int pill = color(light ? R.color.theme_preview_light_pill : R.color.theme_preview_dark_pill);
        int strong = color(light ? R.color.theme_preview_light_strong : R.color.theme_preview_dark_strong);
        int line = color(light ? R.color.theme_preview_light_line : R.color.theme_preview_dark_line);
        int accent = resolveColor(androidx.appcompat.R.attr.colorPrimary);
        if (!light) {
            accent = ColorUtils.blendARGB(accent, Color.WHITE, 0.35f);
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(bg);
        canvas.drawRoundRect(bounds, radius, radius, paint);

        float w = bounds.width();
        float h = bounds.height();
        float left = bounds.left;
        float top = bounds.top;

        // 顶部小胶囊
        float pillW = w * 0.26f;
        float pillH = dp(3.5f);
        float pillTop = top + h * 0.115f;
        paint.setColor(pill);
        canvas.drawRoundRect(left + (w - pillW) / 2f, pillTop,
                left + (w + pillW) / 2f, pillTop + pillH, pillH / 2f, pillH / 2f, paint);

        // 标题短条
        float barH = dp(5f);
        paint.setColor(strong);
        float titleTop = top + h * 0.29f;
        canvas.drawRoundRect(left + w * 0.14f, titleTop,
                left + w * 0.58f, titleTop + barH, barH / 2f, barH / 2f, paint);

        // 正文三行
        paint.setColor(line);
        float lineH = dp(4f);
        float[] ys = {0.46f, 0.58f, 0.70f};
        float[] widths = {0.62f, 0.46f, 0.54f};
        for (int i = 0; i < ys.length; i++) {
            float y = top + h * ys[i];
            canvas.drawRoundRect(left + w * 0.14f, y,
                    left + w * (0.14f + widths[i]), y + lineH,
                    lineH / 2f, lineH / 2f, paint);
        }

        // 底部输入胶囊 + 主色小圆点
        float bottomLeft = left + w * 0.13f;
        float bottomRight = left + w * 0.87f;
        float bottomTop = top + h * 0.80f;
        float bottomH = h * 0.115f;
        paint.setColor(pill);
        canvas.drawRoundRect(bottomLeft, bottomTop, bottomRight, bottomTop + bottomH,
                bottomH / 2f, bottomH / 2f, paint);
        paint.setColor(accent);
        canvas.drawCircle(bottomRight - bottomH * 0.62f, bottomTop + bottomH / 2f,
                bottomH * 0.30f, paint);
    }

    private int color(int resId) {
        return ContextCompat.getColor(getContext(), resId);
    }

    private int resolveColor(int attrId) {
        TypedValue tv = new TypedValue();
        if (getContext().getTheme().resolveAttribute(attrId, tv, true)) {
            return tv.resourceId != 0 ? ContextCompat.getColor(getContext(), tv.resourceId) : tv.data;
        }
        return Color.GRAY;
    }

    private float dp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }
}
