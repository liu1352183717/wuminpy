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

import com.wumin.core.effect.EffectRegistry;

/**
 * 「界面效果」三张卡片里的迷你界面示意图。
 *
 * <p>全部颜色取自当前主题属性（surface / primary / onSurface 等）再按插画需要调透明度，
 * 不写死十六进制色值；所以切主色、背景档、日夜后示意图会跟着变，三种效果的视觉差异
 * 也一眼能分辨：默认=实底卡片，玻璃=叠层半透明面板，高对比=粗描边 + 实色栏。</p>
 */
public class EffectPreviewView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final RectF screen = new RectF();
    private String effectId = EffectRegistry.ID_DEFAULT;

    public EffectPreviewView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public void setEffectId(String id) {
        String next = id == null ? EffectRegistry.ID_DEFAULT : id;
        if (!next.equals(effectId)) {
            effectId = next;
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
        screen.set(inset, inset, w - inset, h - inset);
        float radius = dp(15f);
        if (EffectRegistry.ID_GLASS.equals(effectId)) {
            drawGlass(canvas, screen, radius);
        } else if (EffectRegistry.ID_HIGH_CONTRAST.equals(effectId)) {
            drawContrast(canvas, screen, radius);
        } else {
            drawDefault(canvas, screen, radius);
        }
    }

    private void drawDefault(Canvas canvas, RectF b, float radius) {
        int surface = themeColor(com.google.android.material.R.attr.colorSurface);
        int container = themeColor(com.google.android.material.R.attr.colorPrimaryContainer);
        int onContainer = themeColor(com.google.android.material.R.attr.colorOnPrimaryContainer);
        int primary = themeColor(androidx.appcompat.R.attr.colorPrimary);
        int outline = themeColor(com.google.android.material.R.attr.colorOutlineVariant);
        int onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface);
        int onSurfaceVariant = themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(surface);
        canvas.drawRoundRect(b, radius, radius, paint);

        canvas.save();
        clipScreen(canvas, b, radius);

        // 顶栏色块 + 主色圆点 + 标题短条
        float bandH = b.height() * 0.34f;
        paint.setColor(container);
        canvas.drawRect(b.left, b.top, b.right, b.top + bandH, paint);
        paint.setColor(primary);
        float avatarX = b.left + b.width() * 0.20f;
        float bandCenter = b.top + bandH / 2f;
        canvas.drawCircle(avatarX, bandCenter, dp(3.4f), paint);
        paint.setColor(ColorUtils.setAlphaComponent(onContainer, 180));
        drawPill(canvas, b.left + b.width() * 0.32f, bandCenter - dp(1.7f),
                b.left + b.width() * 0.62f, bandCenter + dp(1.7f));

        // 正文三行
        paint.setColor(ColorUtils.setAlphaComponent(onSurfaceVariant, 130));
        drawLines(canvas, b, dp(3.8f), new float[]{0.48f, 0.60f, 0.72f},
                new float[]{0.64f, 0.48f, 0.56f});

        // 右下角主色按钮
        paint.setColor(primary);
        drawPill(canvas, b.left + b.width() * 0.62f, b.top + b.height() * 0.79f,
                b.right - b.width() * 0.12f, b.top + b.height() * 0.90f);
        paint.setColor(ColorUtils.setAlphaComponent(onSurface, 230));
        canvas.drawCircle(b.left + b.width() * 0.68f, b.top + b.height() * 0.845f,
                dp(1.6f), paint);

        canvas.restore();
        strokeScreen(canvas, b, radius, outline, dp(1f));
    }

    private void drawGlass(Canvas canvas, RectF b, float radius) {
        int surface = themeColor(com.google.android.material.R.attr.colorSurface);
        int containerHigh = themeColor(com.google.android.material.R.attr.colorSurfaceContainerHigh);
        int primary = themeColor(androidx.appcompat.R.attr.colorPrimary);
        int primaryContainer = themeColor(com.google.android.material.R.attr.colorPrimaryContainer);
        int outline = themeColor(com.google.android.material.R.attr.colorOutlineVariant);
        int onSurfaceVariant = themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(surface);
        canvas.drawRoundRect(b, radius, radius, paint);

        canvas.save();
        clipScreen(canvas, b, radius);

        // 背景两团柔色光晕
        paint.setColor(ColorUtils.setAlphaComponent(primary, 70));
        canvas.drawCircle(b.right - b.width() * 0.12f, b.top + b.height() * 0.20f,
                b.width() * 0.30f, paint);
        paint.setColor(ColorUtils.setAlphaComponent(primaryContainer, 150));
        canvas.drawCircle(b.left + b.width() * 0.18f, b.bottom - b.height() * 0.14f,
                b.width() * 0.28f, paint);

        // 后面一层玻璃板
        RectF back = new RectF(b.left + b.width() * 0.09f, b.top + b.height() * 0.17f,
                b.left + b.width() * 0.64f, b.top + b.height() * 0.55f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ColorUtils.setAlphaComponent(surface, 185));
        canvas.drawRoundRect(back, dp(9f), dp(9f), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1f));
        paint.setColor(ColorUtils.setAlphaComponent(onSurfaceVariant, 80));
        canvas.drawRoundRect(back, dp(9f), dp(9f), paint);

        // 前面一层玻璃板 + 内部内容
        RectF front = new RectF(b.left + b.width() * 0.28f, b.top + b.height() * 0.30f,
                b.right - b.width() * 0.08f, b.bottom - b.height() * 0.11f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ColorUtils.setAlphaComponent(containerHigh, 230));
        canvas.drawRoundRect(front, dp(10f), dp(10f), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1f));
        paint.setColor(ColorUtils.setAlphaComponent(onSurfaceVariant, 95));
        canvas.drawRoundRect(front, dp(10f), dp(10f), paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(primary);
        canvas.drawCircle(front.left + front.width() * 0.22f, front.top + front.height() * 0.30f,
                dp(3.2f), paint);
        paint.setColor(ColorUtils.setAlphaComponent(onSurfaceVariant, 150));
        drawPill(canvas, front.left + front.width() * 0.40f, front.top + front.height() * 0.30f - dp(1.8f),
                front.right - front.width() * 0.14f, front.top + front.height() * 0.30f + dp(1.8f));
        drawPill(canvas, front.left + front.width() * 0.16f, front.top + front.height() * 0.58f,
                front.right - front.width() * 0.34f, front.top + front.height() * 0.58f + dp(3.4f));

        canvas.restore();
        strokeScreen(canvas, b, radius, outline, dp(1f));
    }

    private void drawContrast(Canvas canvas, RectF b, float radius) {
        int surface = themeColor(com.google.android.material.R.attr.colorSurface);
        int primary = themeColor(androidx.appcompat.R.attr.colorPrimary);
        int onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(surface);
        canvas.drawRoundRect(b, radius, radius, paint);

        canvas.save();
        clipScreen(canvas, b, radius);

        // 实色顶栏，不放透明度
        float bandH = b.height() * 0.31f;
        paint.setColor(onSurface);
        canvas.drawRect(b.left, b.top, b.right, b.top + bandH, paint);
        paint.setColor(primary);
        canvas.drawCircle(b.left + b.width() * 0.19f, b.top + bandH / 2f, dp(3.6f), paint);
        paint.setColor(surface);
        drawPill(canvas, b.left + b.width() * 0.31f, b.top + bandH / 2f - dp(1.8f),
                b.left + b.width() * 0.60f, b.top + bandH / 2f + dp(1.8f));

        // 粗实线正文
        paint.setColor(onSurface);
        drawLines(canvas, b, dp(4.6f), new float[]{0.47f, 0.60f, 0.73f},
                new float[]{0.64f, 0.48f, 0.56f});

        // 粗描边按钮
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.8f));
        RectF button = new RectF(b.left + b.width() * 0.58f, b.top + b.height() * 0.79f,
                b.right - b.width() * 0.10f, b.top + b.height() * 0.91f);
        canvas.drawRoundRect(button, button.height() / 2f, button.height() / 2f, paint);

        canvas.restore();
        strokeScreen(canvas, b, radius, onSurface, dp(2f));
    }

    private void drawLines(Canvas canvas, RectF b, float height, float[] ys, float[] widths) {
        for (int i = 0; i < ys.length; i++) {
            float y = b.top + b.height() * ys[i];
            canvas.drawRoundRect(b.left + b.width() * 0.13f, y,
                    b.left + b.width() * (0.13f + widths[i]), y + height,
                    height / 2f, height / 2f, paint);
        }
    }

    private void drawPill(Canvas canvas, float left, float top, float right, float bottom) {
        canvas.drawRoundRect(left, top, right, bottom,
                (bottom - top) / 2f, (bottom - top) / 2f, paint);
    }

    private void clipScreen(Canvas canvas, RectF b, float radius) {
        clipPath.reset();
        clipPath.addRoundRect(b, radius, radius, Path.Direction.CW);
        canvas.clipPath(clipPath);
    }

    private void strokeScreen(Canvas canvas, RectF b, float radius, int color, float width) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setColor(color);
        canvas.drawRoundRect(b, radius, radius, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private int themeColor(int attrId) {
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
