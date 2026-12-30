package com.wumin.wuminpy.splash;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.wumin.wuminpy.R;

/**
 * 与桌面图标同源的启动动画：第 0 帧是深蓝底 + 白色 W（与系统启动预览窗逐像素对齐），
 * 随后深蓝色块收缩成图标块，露出当前主题背景；网格、光晕、圆环、下划线、字标后缀与
 * 副标题都由当前主题的 Accent / onSurface / 背景表面实时派生，白色 W 与黄色圆点保留品牌识别。
 */
public final class SplashOverlayView extends View {
    private static final float VIEWPORT = 108f;
    private static final long ANIM_MS = 520L;

    private final float density;
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tilePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tileStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint underlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wordPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wordAccentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint taglinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint statusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path wPath = new Path();

    private final int colorBrandBg;
    private final int colorBlue;
    private final int colorWhite;
    private final int colorYellow;
    private final int colorSurface;
    private final int colorOnSurface;
    private final int colorOnSurfaceVariant;
    private final int accentVivid;
    private final int accentInk;
    private final boolean lightSurface;
    private final int gridColor;
    private final float startLogoBoxSize;

    private float centerX;
    private float centerY;
    private float logoLeft;
    private float logoTop;
    private float coordScale = 1f;
    private float logoBoxSize;
    private float progress;
    private String statusText;

    private ValueAnimator animator;
    private Runnable finishCallback;

    public SplashOverlayView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        colorBrandBg = ContextCompat.getColor(context, R.color.palette_splash_bg);
        colorBlue = ContextCompat.getColor(context, R.color.palette_splash_blue);
        colorWhite = ContextCompat.getColor(context, R.color.palette_splash_white);
        colorYellow = ContextCompat.getColor(context, R.color.palette_splash_yellow);
        int fallbackPrimary = ContextCompat.getColor(context, R.color.palette_splash_blue);
        int fallbackSoft = ContextCompat.getColor(context, R.color.palette_splash_text_soft);
        colorSurface = resolveColor(context, "colorSurface", colorBrandBg);
        colorOnSurface = resolveColor(context, "colorOnSurface", colorWhite);
        colorOnSurfaceVariant = resolveColor(context, "colorOnSurfaceVariant", fallbackSoft);
        int primary = resolveColor(context, "colorPrimary", fallbackPrimary);
        lightSurface = ColorUtils.calculateLuminance(colorSurface) > 0.5;

        float[] hsv = new float[3];
        Color.colorToHSV(primary, hsv);
        boolean neutral = hsv[1] < 0.25f;
        if (neutral) {
            accentVivid = Color.HSVToColor(new float[]{
                    hsv[0], Math.min(0.30f, hsv[1] + 0.12f), lightSurface ? 0.56f : 0.92f});
            accentInk = lightSurface ? primary : accentVivid;
        } else {
            accentVivid = Color.HSVToColor(new float[]{hsv[0], Math.max(0.72f, hsv[1]), 1.0f});
            accentInk = lightSurface
                    ? ColorUtils.blendARGB(primary, colorOnSurface, 0.18f) : accentVivid;
        }
        gridColor = ColorUtils.setAlphaComponent(colorOnSurface, lightSurface ? 0x1F : 0x24);
        // Android 12+ 官方 SplashScreen 会把图标放大到约 270dp 展示；第 0 帧按同尺寸绘制再收缩，避免交接跳变。
        startLogoBoxSize = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? dp(270f) : dp(132f);

        logoBoxSize = dp(132f);
        setWillNotDraw(false);
        setClickable(true);
        setFocusable(false);

        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(Math.max(1f, dp(0.6f)));
        gridPaint.setColor(gridColor);

        glowPaint.setStyle(Paint.Style.FILL);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(dp(1.1f));
        ringPaint.setColor(accentVivid);

        tilePaint.setStyle(Paint.Style.FILL);
        tilePaint.setColor(colorBrandBg);
        tileStrokePaint.setStyle(Paint.Style.STROKE);
        tileStrokePaint.setStrokeWidth(dp(1.4f));
        tileStrokePaint.setColor(accentVivid);

        wPaint.setStyle(Paint.Style.STROKE);
        wPaint.setStrokeCap(Paint.Cap.ROUND);
        wPaint.setStrokeJoin(Paint.Join.ROUND);
        wPaint.setColor(colorWhite);

        underlinePaint.setStyle(Paint.Style.STROKE);
        underlinePaint.setStrokeCap(Paint.Cap.ROUND);
        underlinePaint.setColor(accentVivid);

        dotGlowPaint.setStyle(Paint.Style.FILL);
        dotGlowPaint.setColor(colorYellow);
        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(colorYellow);

        Typeface display = Typeface.create("sans-serif-black", Typeface.BOLD);
        wordPaint.setTypeface(display);
        wordPaint.setTextSize(sp(31f));
        wordPaint.setColor(colorOnSurface);
        wordAccentPaint.setTypeface(display);
        wordAccentPaint.setTextSize(sp(31f));
        wordAccentPaint.setColor(accentInk);

        taglinePaint.setTypeface(Typeface.MONOSPACE);
        taglinePaint.setTextSize(sp(9.5f));
        taglinePaint.setLetterSpacing(0.16f);
        taglinePaint.setColor(colorOnSurfaceVariant);
        statusPaint.setTypeface(Typeface.MONOSPACE);
        statusPaint.setTextSize(sp(10.5f));
        statusPaint.setLetterSpacing(0.06f);
        statusPaint.setColor(colorOnSurfaceVariant);
        setContentDescription(context.getString(R.string.app_name));
    }

    private static int resolveColor(Context ctx, String attr, int fallback) {
        TypedValue tv = new TypedValue();
        int resId = ctx.getResources().getIdentifier(attr, "attr", ctx.getPackageName());
        if (resId == 0 || !ctx.getTheme().resolveAttribute(resId, tv, true)) return fallback;
        if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return tv.data;
        }
        try {
            return ContextCompat.getColor(ctx, tv.resourceId);
        } catch (Exception e) {
            return fallback;
        }
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                getResources().getDisplayMetrics());
    }

    private float mapX(float viewportX) {
        return logoLeft + viewportX * coordScale;
    }

    private float mapY(float viewportY) {
        return logoTop + viewportY * coordScale;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        centerX = w / 2f;
        centerY = h / 2f;
        logoBoxSize = dp(132f);
        coordScale = logoBoxSize / VIEWPORT;
        logoLeft = centerX - logoBoxSize / 2f;
        logoTop = centerY - logoBoxSize / 2f;

        wPath.reset();
        wPath.moveTo(mapX(30f), mapY(42f));
        wPath.lineTo(mapX(44f), mapY(70f));
        wPath.lineTo(mapX(54f), mapY(52f));
        wPath.lineTo(mapX(64f), mapY(70f));
        wPath.lineTo(mapX(78f), mapY(42f));
        wPaint.setStrokeWidth(9f * coordScale);
        underlinePaint.setStrokeWidth(4f * coordScale);

        glowPaint.setShader(new RadialGradient(
                centerX, centerY, dp(196f),
                new int[]{
                        ColorUtils.setAlphaComponent(accentVivid, lightSurface ? 0x5C : 0x70),
                        ColorUtils.setAlphaComponent(accentVivid, lightSurface ? 0x26 : 0x33),
                        ColorUtils.setAlphaComponent(accentVivid, 0x00),
                },
                new float[]{0f, 0.48f, 1f},
                Shader.TileMode.CLAMP));
    }

    /** 播放启动动画；系统关闭动画时长时 ValueAnimator 会立即结束并直接回调。 */
    public void start(Runnable onFinished) {
        cancel();
        finishCallback = onFinished;
        progress = 0f;
        invalidate();
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(ANIM_MS);
        a.setInterpolator(new LinearInterpolator());
        a.addUpdateListener(animation -> {
            progress = (float) animation.getAnimatedValue();
            invalidate();
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animator != animation) return;
                animator = null;
                progress = 1f;
                invalidate();
                Runnable callback = finishCallback;
                finishCallback = null;
                if (callback != null) callback.run();
            }
        });
        animator = a;
        a.start();
    }

    /** 点击跳过时直接完成动画，不额外停留。 */
    public void skip() {
        ValueAnimator a = animator;
        if (a != null) a.end();
    }

    /** 页面销毁时取消，避免已离屏的 View 继续回调。 */
    public void cancel() {
        ValueAnimator a = animator;
        animator = null;
        finishCallback = null;
        if (a != null) a.cancel();
    }

    /** 同步内置资源等额外等待时显示在副标题下方，并保持呼吸闪烁。 */
    public void setStatusText(String text) {
        statusText = text;
        invalidate();
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private static float smooth(float value) {
        float t = clamp01(value);
        return t * t * (3f - 2f * t);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (centerX <= 0f || centerY <= 0f) return;
        float p = clamp01(progress);

        // 1. 背景：从全屏深蓝逐渐收缩为与图标一致的圆角块，露出当前主题背景。
        canvas.drawColor(colorSurface);
        float tileReveal = smooth((p - 0.02f) / 0.56f);

        float gridAlpha = smooth(p / 0.34f);
        if (gridAlpha > 0f) {
            gridPaint.setAlpha((int) (Color.alpha(gridColor) * gridAlpha));
            float step = dp(44f);
            for (float x = centerX % step; x < getWidth(); x += step) {
                canvas.drawLine(x, 0f, x, getHeight(), gridPaint);
            }
            for (float y = centerY % step; y < getHeight(); y += step) {
                canvas.drawLine(0f, y, getWidth(), y, gridPaint);
            }
        }

        // 2. 主题色光晕与扩散圆环。
        float glowIn = smooth(p / 0.30f);
        float pulse = 0.82f + 0.18f * (float) (0.5 + 0.5 * Math.sin(p * Math.PI * 2.3f));
        if (glowIn > 0f) {
            glowPaint.setAlpha((int) (255f * glowIn * pulse));
            canvas.drawCircle(centerX, centerY, dp(196f), glowPaint);
        }
        float ringsOut = 1f - smooth((p - 0.70f) / 0.18f);
        if (p > 0.02f && ringsOut > 0f) {
            for (int i = 0; i < 2; i++) {
                float phase = (p * 1.35f + i * 0.5f) % 1f;
                float radius = dp(112f) + phase * dp(54f);
                int alpha = (int) (Color.alpha(accentVivid) * ringsOut * (1f - phase) * 0.8f);
                ringPaint.setAlpha(Math.max(0, alpha));
                canvas.drawCircle(centerX, centerY, radius, ringPaint);
            }
        }

        // 3. 图标块：边长取屏幕长边，第 0 帧恰好铺满整屏（与系统启动预览窗一致），随后缩成圆角方块。
        float maxDim = Math.max(getWidth(), getHeight());
        float startTile = maxDim;
        float endTile = logoBoxSize + dp(40f);
        float tileSize = startTile + (endTile - startTile) * tileReveal;
        float half = tileSize / 2f;
        float corner = dp(36f) * tileReveal;
        int tileColor = ColorUtils.blendARGB(colorBrandBg, accentVivid, 0.10f * tileReveal);
        tilePaint.setColor(tileColor);
        canvas.drawRoundRect(centerX - half, centerY - half, centerX + half, centerY + half,
                corner, corner, tilePaint);
        if (tileReveal > 0f) {
            tileStrokePaint.setAlpha((int) (Color.alpha(accentVivid) * tileReveal * 0.55f));
            canvas.drawRoundRect(centerX - half, centerY - half, centerX + half, centerY + half,
                    corner, corner, tileStrokePaint);
        }

        // 4. 白色 W（品牌不变）与主题色下划线、品牌黄色圆点。
        float shrink = smooth(p / 0.50f);
        float startFactor = startLogoBoxSize / Math.max(1f, logoBoxSize);
        float dynamicFactor = 1f + (startFactor - 1f) * (1f - shrink);
        float breath = (float) Math.sin(Math.min(p / 0.58f, 1f) * Math.PI);
        float logoScale = dynamicFactor * (1f + 0.04f * breath * shrink);
        canvas.save();
        canvas.translate(centerX, centerY);
        canvas.scale(logoScale, logoScale);
        canvas.translate(-centerX, -centerY);
        canvas.drawPath(wPath, wPaint);

        // 第 0 帧下划线与黄点已完整存在（与官方启动图标一致），随后下划线由品牌蓝过渡到主题 Accent。
        underlinePaint.setColor(ColorUtils.blendARGB(colorBlue, accentVivid, smooth(p / 0.32f)));
        canvas.drawLine(mapX(32f), mapY(78f), mapX(76f), mapY(78f), underlinePaint);
        float dotGlowIn = smooth(p / 0.30f);
        float dotRadius = 5f * coordScale;
        if (dotGlowIn > 0f) {
            dotGlowPaint.setAlpha((int) (70f * dotGlowIn));
            canvas.drawCircle(mapX(82f), mapY(38f), dotRadius * 2.5f, dotGlowPaint);
        }
        dotPaint.setAlpha(255);
        canvas.drawCircle(mapX(82f), mapY(38f), dotRadius, dotPaint);
        canvas.restore();

        // 5. 字标与副标题：前段用 onSurface，后缀与强调色跟随当前 Accent。
        float wordIn = smooth((p - 0.28f) / 0.30f);
        if (wordIn > 0f) {
            String name = getContext().getString(R.string.app_name);
            int split = name.endsWith(".Py") ? name.length() - 3
                    : name.endsWith("Py") ? name.length() - 2 : name.length();
            if (split <= 0) split = name.length();
            String prefix = name.substring(0, split);
            String suffix = name.substring(split);
            float prefixWidth = wordPaint.measureText(prefix);
            float suffixWidth = suffix.isEmpty() ? 0f : wordPaint.measureText(suffix);
            float startX = centerX - (prefixWidth + suffixWidth) / 2f;
            float baseline = centerY + dp(120f) + (1f - wordIn) * dp(14f);
            int alpha = (int) (255f * wordIn);
            wordPaint.setAlpha(alpha);
            wordAccentPaint.setAlpha(alpha);
            canvas.drawText(prefix, startX, baseline, wordPaint);
            if (!suffix.isEmpty()) {
                canvas.drawText(suffix, startX + prefixWidth, baseline, wordAccentPaint);
            }
        }

        float tagIn = smooth((p - 0.44f) / 0.28f);
        if (tagIn > 0f) {
            String tagline = getContext().getString(R.string.splash_tagline);
            float width = taglinePaint.measureText(tagline);
            float baseline = centerY + dp(148f) + (1f - tagIn) * dp(8f);
            taglinePaint.setAlpha((int) (225f * tagIn));
            canvas.drawText(tagline, centerX - width / 2f, baseline, taglinePaint);
        }

        if (statusText != null && !statusText.isEmpty()) {
            float statusPulse = 0.62f + 0.38f * (float) (0.5 + 0.5
                    * Math.sin(SystemClock.uptimeMillis() / 360.0));
            statusPaint.setAlpha((int) (235f * statusPulse));
            float width = statusPaint.measureText(statusText);
            canvas.drawText(statusText, centerX - width / 2f,
                    centerY + dp(174f), statusPaint);
            postInvalidateOnAnimation();
        }
    }
}
