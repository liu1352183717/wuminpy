package com.wumin.floating;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.lifecycle.LifecycleService;

import com.wumin.ai.AIFloatingService;
import com.wumin.automation.AutoRuntime;
import com.wumin.core.AppConfig;
import com.wumin.core.ui.ThemedContext;
import com.wumin.logger.AppLog;
import com.wumin.wuminpy.MainActivity;
import com.wumin.wuminpy.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 主界面的悬浮球：小窗贴边停靠，点击展开五入口扇形菜单。
 *
 * <p>窗口尺寸、菜单半径、圆角相关坐标全部使用 dp 换算；拖动按帧合并
 * WindowManager 更新，扇形展开/收起共用单个 ValueAnimator，并在触摸、
 * 旋转、关闭服务时统一取消。悬浮球会记住贴边侧与纵向比例。</p>
 */
public class FloatingWindowService extends LifecycleService {
    private static final String TAG = "FloatingWindowService";

    // ==================== 尺寸与动画（dp / ms） ====================
    private static final int BALL_SIZE_DP = 48;
    private static final int MENU_ITEM_SIZE_DP = 48;
    private static final int MENU_RADIUS_DP = 74;
    private static final int MENU_INSET_DP = 6;
    private static final int MENU_ITEM_GAP_DP = 4;
    private static final int BIG_WIDTH_DP = 340;
    private static final int BIG_HEIGHT_DP = 340;
    // 贴边静止时轻微嵌入；不可过深，否则 MIUI 左右边缘返回手势会抢走从球心发起的拖动。
    private static final int EDGE_TUCK_DP = 2;
    private static final int SNAP_BOUNCE_DP = 7;
    private static final float SNAP_HIT_PHASE = 0.70f;
    private static final long MENU_ANIM_MS = 220L;
    private static final long SNAP_MIN_MS = 200L;
    private static final long SNAP_MAX_MS = 320L;
    private static final float SNAP_SPEED_DP_PER_SECOND = 1400f;
    private static final float DEFAULT_Y_FRACTION = 1f / 3f;

    private static final String PREFS_NAME = "floating_window_state";
    private static final String KEY_SIDE = "side";
    private static final String KEY_Y_FRACTION = "y_fraction";

    // ==================== 屏幕与尺寸 ====================
    private int screenWidth;
    private int screenHeight;
    // MIUI/部分系统给 overlay 的 LayoutParams 坐标额外叠加状态栏/挖孔偏移，挂载后用实际屏幕位置校准。
    private int windowOffsetX;
    private int windowOffsetY;
    private int safeLeft;
    private int safeTop;
    private int safeRight;
    private int safeBottom;
    private int smallSize;
    private int menuItemSize;
    private int menuRadius;
    private int menuInset;
    private int menuItemGap;
    private int edgeTuck;
    private int bigWidth;
    private int bigHeight;
    private int touchSlop;

    // ==================== 视图与窗口 ====================
    private Context themedContext;
    private FloatingHudPalette hud;
    private WindowManager windowManager;
    private View floatViewSmall;
    private FrameLayout floatViewBig;
    private final List<AppCompatImageView> menuItems = new ArrayList<>();
    private AppCompatImageView ballHome;
    private AppCompatImageView floatMore;
    private WindowManager.LayoutParams smallParams;
    private WindowManager.LayoutParams bigParams;
    private FloatingToolbox toolbox;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SharedPreferences.OnSharedPreferenceChangeListener themeListener;

    private boolean isSmallShowing;
    // addView 成功后立即置位，不等待下一帧 isAttachedToWindow；避免同帧 hide/show 重复挂载或漏移除。
    private boolean smallAdded;
    private boolean bigAdded;
    private boolean floatingRequested;
    private FloatPos position = FloatPos.LEFT;
    private int appliedOrientation = Configuration.ORIENTATION_UNDEFINED;
    private int pendingOrientation = Configuration.ORIENTATION_UNDEFINED;

    // ==================== 动画状态 ====================
    private ValueAnimator snapAnimator;
    private ValueAnimator menuAnimator;
    private float menuProgress;
    private boolean menuClosing;
    private Runnable pendingMenuAction;
    private float[] menuTargetX = new float[0];
    private float[] menuTargetY = new float[0];
    private float menuTopAngle = 90f;
    private float menuBottomAngle = 90f;
    private boolean dragFramePosted;
    private int dragOriginX;
    private int dragOriginY;
    private int windowSyncGeneration;

    private final Runnable dragFrameRunnable = () -> {
        dragFramePosted = false;
        if (floatViewSmall != null && floatViewSmall.isAttachedToWindow()
                && isSmallShowing && windowManager != null) {
            windowManager.updateViewLayout(floatViewSmall, smallParams);
        }
    };

    private final Runnable reconfigureRunnable = this::reconfigureAfterConfigurationChange;

    private final MsgBinder binder = new MsgBinder();

    // ==================== 生命周期 ====================
    @Override
    public void onCreate() {
        super.onCreate();
        AppLog.d(TAG, "onCreate");
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        themedContext = ThemedContext.wrap(this);
        hud = FloatingHudPalette.from(themedContext);
        themeListener = (prefs, key) -> runOnUiThread(this::refreshHudTheme);
        getSharedPreferences("wuminpy_settings", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(themeListener);
        getSharedPreferences("accent_presets", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(themeListener);
        touchSlop = ViewConfiguration.get(themedContext).getScaledTouchSlop();
        updateWindowMetrics();
        computeSizes();
        appliedOrientation = getResources().getConfiguration().orientation;
        initViews();

        smallParams = createLayoutParams(smallSize, smallSize);
        bigParams = createLayoutParams(bigWidth, bigHeight);
        resetMenuViews();
        restoreSavedPosition();
    }

    private void computeSizes() {
        smallSize = dp(BALL_SIZE_DP);
        menuItemSize = dp(MENU_ITEM_SIZE_DP);
        menuRadius = dp(MENU_RADIUS_DP);
        menuInset = dp(MENU_INSET_DP);
        menuItemGap = dp(MENU_ITEM_GAP_DP);
        edgeTuck = dp(EDGE_TUCK_DP);
        bigWidth = dp(BIG_WIDTH_DP);
        bigHeight = dp(BIG_HEIGHT_DP);
    }

    /** 使用系统栏/刘海安全区；API 30+ 读取 WindowMetrics，旧系统用资源尺寸兜底。 */
    private void updateWindowMetrics() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowMetrics metrics = windowManager.getCurrentWindowMetrics();
            Rect bounds = metrics.getBounds();
            screenWidth = bounds.width();
            screenHeight = bounds.height();
            Insets bars = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            safeLeft = bars.left;
            safeTop = bars.top;
            safeRight = bars.right;
            safeBottom = bars.bottom;
        } else {
            DisplayMetrics dm = new DisplayMetrics();
            windowManager.getDefaultDisplay().getRealMetrics(dm);
            screenWidth = dm.widthPixels;
            screenHeight = dm.heightPixels;
            // API 26-29 先按状态栏兜底；导航栏是否可见在窗口挂载后读取真实 WindowInsets。
            safeLeft = 0;
            safeTop = systemDimension("status_bar_height");
            safeRight = 0;
            safeBottom = 0;
        }
    }

    /** API 26-29：按窗口实际系统栏 inset 修正安全边距，避免手势导航隐藏导航条时仍白留边。 */
    @SuppressWarnings("deprecation")
    private void refreshLegacySystemInsets(View view) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || view == null) return;
        WindowInsets insets = view.getRootWindowInsets();
        if (insets == null) return;
        int statusBar = systemDimension("status_bar_height");
        int left = insets.getSystemWindowInsetLeft();
        int top = Math.max(statusBar, insets.getSystemWindowInsetTop());
        int right = insets.getSystemWindowInsetRight();
        int bottom = insets.getSystemWindowInsetBottom();
        if (left != safeLeft || top != safeTop || right != safeRight || bottom != safeBottom) {
            safeLeft = left;
            safeTop = top;
            safeRight = right;
            safeBottom = bottom;
        }
    }

    private int systemDimension(String name) {
        int resId = getResources().getIdentifier(name, "dimen", "android");
        if (resId <= 0) {
            if ("status_bar_height".equals(name)) return dp(24);
            return 0;
        }
        return getResources().getDimensionPixelSize(resId);
    }

    private void initViews() {
        LayoutInflater inflater = LayoutInflater.from(themedContext);
        floatViewSmall = inflater.inflate(R.layout.float_small_view, null);
        floatViewSmall.setContentDescription("打开 WuminPy 悬浮菜单");
        floatViewSmall.setOnTouchListener(new FloatingOnTouchListener());
        ballHome = floatViewSmall.findViewById(R.id.float_home);
        updateGestureExclusion();

        // 大窗只承载扇形菜单：透明区域点击收起，返回键收起且不传给下方应用。
        floatViewBig = new FrameLayout(themedContext) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                        && event.getAction() == KeyEvent.ACTION_UP) {
                    closeSectorMenu(null);
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }

            @Override
            public boolean dispatchTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                    closeSectorMenu(null);
                    return true;
                }
                return super.dispatchTouchEvent(event);
            }

            @Override
            public boolean onTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    closeSectorMenu(null);
                }
                return true;
            }
        };
        floatViewBig.setClipChildren(false);
        floatViewBig.setClipToPadding(false);
        inflater.inflate(R.layout.float_big_view, floatViewBig, true);

        floatMore = floatViewBig.findViewById(R.id.float_more);
        menuItems.add(floatViewBig.findViewById(R.id.float_iv1));
        menuItems.add(floatViewBig.findViewById(R.id.float_iv2));
        menuItems.add(floatViewBig.findViewById(R.id.float_iv3));
        menuItems.add(floatViewBig.findViewById(R.id.float_iv4));
        menuItems.add(floatViewBig.findViewById(R.id.float_iv5));
        applyHudStyling();

        floatMore.setOnClickListener(v -> closeSectorMenu(null));
        menuItems.get(0).setOnClickListener(v ->
                closeSectorMenu(this::showToolboxDialog));
        menuItems.get(1).setOnClickListener(v ->
                closeSectorMenu(this::launchAiAssistant));
        menuItems.get(2).setOnClickListener(v ->
                closeSectorMenu(this::launchNodeInspector));
        menuItems.get(3).setOnClickListener(v ->
                closeSectorMenu(this::launchTerminal));
        menuItems.get(4).setOnClickListener(v ->
                closeSectorMenu(this::launchMainScripts));
    }

    /** 重新按当前 Accent/日夜间换肤；悬浮球、菜单内盘、描边和图标全部取主题派生色。 */
    private void refreshHudTheme() {
        themedContext = ThemedContext.wrap(this);
        hud = FloatingHudPalette.from(themedContext);
        applyHudStyling();
    }

    private void applyHudStyling() {
        if (hud == null || themedContext == null) return;
        if (ballHome != null) {
            ballHome.setColorFilter(hud.iconAccent, PorterDuff.Mode.SRC_IN);
            ballHome.setBackground(hud.circleDrawable(
                    themedContext, hud.accent, 24f, 2f, 1.25f, true));
        }
        if (floatMore != null) {
            floatMore.setColorFilter(hud.iconAccent, PorterDuff.Mode.SRC_IN);
            floatMore.setBackground(hud.circleDrawable(
                    themedContext, hud.accent, 24f, 2f, 1.25f, true));
        }
        // 菜单矢量原本引用 ?attr 颜色，按当前主题加载后染成主题主色的类似霓虹色。
        int[] icons = {
                R.drawable.ic_settings,
                R.drawable.ic_ai_assistant,
                R.drawable.ic_accessibilit_node,
                R.drawable.ic_terminal_bar,
                R.drawable.ic_bullet,
        };
        for (int i = 0; i < menuItems.size(); i++) {
            AppCompatImageView item = menuItems.get(i);
            item.setColorFilter(hud.actionAccents[i], PorterDuff.Mode.SRC_IN);
            item.setBackground(hud.circleDrawable(
                    themedContext, hud.actionRings[i], 28f, 2f, 1.5f, false));
            try {
                Drawable icon = AppCompatResources.getDrawable(themedContext, icons[i]);
                if (icon != null) {
                    Drawable wrapped = DrawableCompat.wrap(icon.mutate());
                    DrawableCompat.setTint(wrapped, hud.actionAccents[i]);
                    item.setImageDrawable(wrapped);
                }
            } catch (Exception e) {
                AppLog.w(TAG, "load menu icon failed: " + e.getMessage());
            }
        }
    }

    /** API 29+ 让贴着边缘的小球触摸不被系统返回手势抢走，保证从嵌入位置也能拖拽。 */
    private void updateGestureExclusion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || floatViewSmall == null) return;
        int width = floatViewSmall.getWidth() > 0 ? floatViewSmall.getWidth() : smallSize;
        int height = floatViewSmall.getHeight() > 0 ? floatViewSmall.getHeight() : smallSize;
        floatViewSmall.setSystemGestureExclusionRects(
                Collections.singletonList(new Rect(0, 0, width, height)));
    }

    private WindowManager.LayoutParams createLayoutParams(int width, int height) {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams();
        params.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        params.format = PixelFormat.RGBA_8888;
        params.gravity = Gravity.START | Gravity.TOP;
        params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        params.width = width;
        params.height = height;
        return params;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        AppLog.d(TAG, "onStartCommand");
        return super.onStartCommand(intent, flags, startId);
    }

    @Override
    public IBinder onBind(@NonNull Intent intent) {
        super.onBind(intent);
        return binder;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (windowManager == null) return;
        pendingOrientation = newConfig.orientation;
        // 部分系统在旋转动画/Activity 重建期间会暂时移除 overlay，等配置稳定后统一收回并按新边界恢复。
        mainHandler.removeCallbacks(reconfigureRunnable);
        mainHandler.postDelayed(reconfigureRunnable, 80L);
    }

    private void reconfigureAfterConfigurationChange() {
        if (windowManager == null) return;
        int oldWidth = screenWidth;
        int oldHeight = screenHeight;
        int oldSmall = smallSize;
        int oldBigWidth = bigWidth;
        int oldBigHeight = bigHeight;
        updateWindowMetrics();
        computeSizes();
        refreshHudTheme();
        boolean attached = smallAdded || bigAdded;
        boolean layoutChanged = oldWidth != screenWidth || oldHeight != screenHeight
                || oldSmall != smallSize || oldBigWidth != bigWidth || oldBigHeight != bigHeight
                || pendingOrientation != appliedOrientation;
        if (!layoutChanged && attached) return;
        boolean wasVisible = floatingRequested || isSmallShowing || attached;
        if (wasVisible && smallAdded && !bigAdded) {
            // 小球仍挂载时只更新布局参数。先 remove 再立刻 add 同一个 View 可能被尚未结束的旧遍历反移除。
            if (cancelSnapAnimation()) {
                settleSnapPosition();
            }
            stopDragFrame();
            restoreSavedPosition();
            windowManager.updateViewLayout(floatViewSmall, smallParams);
            isSmallShowing = true;
            floatingRequested = true;
            syncWindowOffsetAndPosition();
        } else {
            // 菜单打开或窗口被系统暂时摘除：收起为小球，再按新方向的安全区重新挂载。
            closeWindow();
            if (wasVisible) {
                floatingRequested = true;
                showSmallAtRestoredPosition();
            }
        }
        appliedOrientation = pendingOrientation;
    }

    private int effectiveLeft() {
        return Math.max(safeLeft, windowOffsetX);
    }

    private int effectiveTop() {
        return Math.max(safeTop, windowOffsetY);
    }

    private int effectiveRightBound() {
        return screenWidth - safeRight;
    }

    private int effectiveBottomBound() {
        return screenHeight - safeBottom;
    }

    /** 读取系统实际落点，随后按真实偏移换算 params 并重新夹紧。 */
    private void syncWindowOffsetAndPosition() {
        final View view = floatViewSmall;
        if (view == null) return;
        final int generation = ++windowSyncGeneration;
        final int requestedX = smallParams.x;
        final int requestedY = smallParams.y;
        final ViewTreeObserver.OnGlobalLayoutListener[] listener =
                new ViewTreeObserver.OnGlobalLayoutListener[1];
        final Runnable fallback = () -> {
            if (listener[0] != null) {
                ViewTreeObserver observer = view.getViewTreeObserver();
                if (observer.isAlive()) observer.removeOnGlobalLayoutListener(listener[0]);
                listener[0] = null;
            }
            calibrateWindowOffset(generation, requestedX, requestedY);
        };
        listener[0] = () -> {
            ViewTreeObserver observer = view.getViewTreeObserver();
            if (observer.isAlive()) observer.removeOnGlobalLayoutListener(listener[0]);
            listener[0] = null;
            view.removeCallbacks(fallback);
            if (generation != windowSyncGeneration) return;
            calibrateWindowOffset(generation, requestedX, requestedY);
        };
        view.getViewTreeObserver().addOnGlobalLayoutListener(listener[0]);
        view.postDelayed(fallback, 64L);
    }

    /** 等下一次布局真正提交新窗口帧后再由实际屏幕坐标求系统附加偏移，避免读到旧帧。 */
    private void calibrateWindowOffset(int generation, int requestedX, int requestedY) {
        if (generation != windowSyncGeneration) return;
        if (floatViewSmall == null || !floatViewSmall.isAttachedToWindow()
                || windowManager == null) {
            return;
        }
        int[] location = new int[2];
        floatViewSmall.getLocationOnScreen(location);
        windowOffsetX = location[0] - requestedX;
        windowOffsetY = location[1] - requestedY;
        refreshLegacySystemInsets(floatViewSmall);
        updateGestureExclusion();
        // 校准期间若已被用户拖动到新位置，只更新偏移，不覆盖拖动结果。
        if (smallParams.x != requestedX || smallParams.y != requestedY) return;
        restoreSavedPosition();
        windowManager.updateViewLayout(floatViewSmall, smallParams);
    }

    @Override
    public void onDestroy() {
        if (themeListener != null) {
            getSharedPreferences("wuminpy_settings", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(themeListener);
            getSharedPreferences("accent_presets", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(themeListener);
            themeListener = null;
        }
        if (mainHandler != null) {
            mainHandler.removeCallbacksAndMessages(null);
        }
        floatingRequested = false;
        closeWindow();
        super.onDestroy();
    }

    // ==================== 外部控制接口 ====================
    public class MsgBinder extends Binder {
        public FloatingWindowService getService() {
            return FloatingWindowService.this;
        }

        public void showFloatingWindow() {
            runOnUiThread(FloatingWindowService.this::showFloatingWindow);
        }

        public void hideFloatingWindow() {
            runOnUiThread(FloatingWindowService.this::hideFloatingWindow);
        }
    }

    private void runOnUiThread(Runnable action) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
        } else {
            mainHandler.post(action);
        }
    }

    // ==================== 显示/隐藏与位置恢复 ====================
    public void showFloatingWindow() {
        if (!Settings.canDrawOverlays(this)) {
            showToastSafe("请先开启 WuminPy 的悬浮窗权限", Toast.LENGTH_LONG);
            return;
        }
        if (floatViewSmall == null || smallAdded || bigAdded) {
            return;
        }
        refreshHudTheme();
        smallParams.width = smallSize;
        smallParams.height = smallSize;
        restoreSavedPosition();
        floatingRequested = true;
        try {
            windowManager.addView(floatViewSmall, smallParams);
            smallAdded = true;
            isSmallShowing = true;
            syncWindowOffsetAndPosition();
        } catch (RuntimeException e) {
            isSmallShowing = false;
            floatingRequested = false;
            AppLog.e(TAG, "add floating ball failed", e);
            showToastSafe("无法显示悬浮球，请检查悬浮窗权限", Toast.LENGTH_LONG);
        }
    }

    private void showSmallAtRestoredPosition() {
        if (!Settings.canDrawOverlays(this)) return;
        smallParams.width = smallSize;
        smallParams.height = smallSize;
        restoreSavedPosition();
        try {
            if (!smallAdded) {
                windowManager.addView(floatViewSmall, smallParams);
                smallAdded = true;
            }
            isSmallShowing = true;
            floatingRequested = true;
            syncWindowOffsetAndPosition();
        } catch (RuntimeException e) {
            isSmallShowing = false;
            floatingRequested = false;
            AppLog.e(TAG, "restore floating ball failed", e);
        }
    }

    public void hideFloatingWindow() {
        floatingRequested = false;
        closeWindow();
    }

    public void closeWindow() {
        if (cancelSnapAnimation()) {
            settleSnapPosition();
        }
        windowSyncGeneration++;
        cancelMenuAnimation();
        stopDragFrame();
        dismissToolboxDialog();
        pendingMenuAction = null;
        menuClosing = false;
        safeRemoveView(floatViewBig);
        safeRemoveView(floatViewSmall);
        resetMenuViews();
        isSmallShowing = false;
    }

    private void safeRemoveView(View view) {
        if (view == null || windowManager == null) return;
        boolean tracked = view == floatViewSmall ? smallAdded
                : view == floatViewBig ? bigAdded : view.isAttachedToWindow();
        if (!tracked) return;
        // removeView 异步销毁窗口；先隐藏，避免同一帧重置菜单项时闪出残影。
        if (view == floatViewBig) {
            view.setVisibility(View.INVISIBLE);
        }
        try {
            windowManager.removeView(view);
        } catch (RuntimeException e) {
            AppLog.e(TAG, "remove floating view failed", e);
        } finally {
            if (view == floatViewSmall) {
                smallAdded = false;
            } else if (view == floatViewBig) {
                bigAdded = false;
            }
        }
    }

    private void restoreSavedPosition() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String side = prefs.getString(KEY_SIDE, "LEFT");
        position = "RIGHT".equals(side) ? FloatPos.RIGHT : FloatPos.LEFT;
        float fraction = prefs.getFloat(KEY_Y_FRACTION, DEFAULT_Y_FRACTION);
        if (!(fraction >= 0f && fraction <= 1f)) fraction = DEFAULT_Y_FRACTION;

        int minX = effectiveLeft();
        int maxX = Math.max(minX, effectiveRightBound() - smallSize);
        int minY = effectiveTop();
        int maxY = Math.max(minY, effectiveBottomBound() - smallSize);
        smallParams.width = smallSize;
        smallParams.height = smallSize;
        int actualX = position == FloatPos.LEFT ? minX - edgeTuck : maxX + edgeTuck;
        int actualY = minY + Math.round(fraction * (maxY - minY));
        smallParams.x = actualX - windowOffsetX;
        smallParams.y = actualY - windowOffsetY;
    }

    private void persistPosition() {
        int actualY = smallParams.y + windowOffsetY;
        int minY = effectiveTop();
        int maxY = Math.max(minY, effectiveBottomBound() - smallSize);
        float fraction = maxY > minY
                ? (actualY - minY) / (float) (maxY - minY)
                : 0f;
        fraction = Math.max(0f, Math.min(1f, fraction));
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString(KEY_SIDE, position == FloatPos.RIGHT ? "RIGHT" : "LEFT")
                .putFloat(KEY_Y_FRACTION, fraction)
                .apply();
    }

    // ==================== 工具箱弹窗与动作 ====================
    private void showToolboxDialog() {
        if (toolbox != null && toolbox.isShowing()) return;
        try {
            refreshHudTheme();
            FloatingToolbox dialog = new FloatingToolbox(themedContext, new FloatingToolbox.Host() {
                @Override
                public String foregroundPackage() {
                    return getForegroundPackage();
                }

                @Override
                public boolean accessibilityConnected() {
                    return AutoRuntime.isServiceConnected();
                }

                @Override
                public void onAction(int index, String currentPkg) {
                    handleToolboxAction(index, currentPkg);
                }
            });
            dialog.show();
            toolbox = dialog;
        } catch (RuntimeException e) {
            toolbox = null;
            AppLog.e(TAG, "show toolbox failed", e);
            showToastSafe("无法打开工具箱", Toast.LENGTH_SHORT);
        }
    }

    private void dismissToolboxDialog() {
        if (toolbox != null) {
            try {
                toolbox.dismiss();
            } catch (RuntimeException e) {
                AppLog.w(TAG, "dismiss toolbox failed: " + e.getMessage());
            }
            toolbox = null;
        }
    }

    private int dp(int dps) {
        return (int) (dps * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void handleToolboxAction(int which, String currentPkg) {
        switch (which) {
            case FloatingToolbox.ACTION_ACCESSIBILITY:
                openAccessibilitySettings();
                break;
            case FloatingToolbox.ACTION_COPY_PACKAGE:
                if (copyToClipboard(currentPkg)) {
                    showToastSafe("已复制前台包名：" + currentPkg, Toast.LENGTH_SHORT);
                } else {
                    showToastSafe("暂未获取到前台包名", Toast.LENGTH_SHORT);
                }
                break;
            case FloatingToolbox.ACTION_OPEN_MAIN:
                openMainActivity();
                break;
            case FloatingToolbox.ACTION_EXIT:
                // 与抽屉开关持久状态保持一致，避免 Activity 重建或冷启动后悬浮球又出现。
                AppConfig.INSTANCE.setFlotEnabled(false);
                hideFloatingWindow();
                break;
            default:
                break;
        }
    }

    private String getForegroundPackage() {
        String pkg = AutoRuntime.getForegroundPackage();
        return pkg == null ? "" : pkg.trim();
    }

    private void openAccessibilitySettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (RuntimeException e) {
            showToastSafe("无法打开无障碍设置", Toast.LENGTH_SHORT);
        }
    }

    private void openMainActivity() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        startActivity(intent);
    }

    private boolean copyToClipboard(String text) {
        if (text == null || text.isEmpty()) return false;
        ClipboardManager clipboard = (ClipboardManager) getApplicationContext()
                .getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) return false;
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("pkg", text));
            return true;
        } catch (RuntimeException e) {
            AppLog.e(TAG, "copy package failed", e);
            return false;
        }
    }

    // ==================== 扇形菜单：单动画、统一取消 ====================
    private void openSectorMenu() {
        if (floatViewSmall == null || !smallAdded
                || floatViewBig == null || bigAdded) {
            return;
        }
        if (cancelSnapAnimation()) {
            settleSnapPosition();
        }
        stopDragFrame();
        refreshHudTheme();
        prepareMenuTargets();
        resetMenuViews();
        for (AppCompatImageView item : menuItems) {
            item.setAlpha(0f);
            item.setEnabled(false);
            item.setClickable(false);
        }
        floatMore.setClickable(false);

        bigParams = createLayoutParams(bigWidth, bigHeight);
        bigParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        bigParams.x = smallParams.x - (bigWidth - smallSize) / 2;
        bigParams.y = smallParams.y - (bigHeight - smallSize) / 2;

        try {
            floatViewBig.setVisibility(View.VISIBLE);
            windowManager.addView(floatViewBig, bigParams);
            bigAdded = true;
        } catch (RuntimeException e) {
            AppLog.e(TAG, "add sector menu failed", e);
            showToastSafe("无法展开悬浮菜单", Toast.LENGTH_SHORT);
            return;
        }
        floatViewBig.setFocusableInTouchMode(true);
        floatViewBig.requestFocus();
        menuClosing = false;
        pendingMenuAction = null;
        animateMenu(true);
    }

    private void prepareMenuTargets() {
        int centerX = smallParams.x + windowOffsetX + smallSize / 2;
        int centerY = smallParams.y + windowOffsetY + smallSize / 2;
        float topAvailable = centerY - effectiveTop() - menuItemSize / 2f;
        float bottomAvailable = effectiveBottomBound() - centerY - menuItemSize / 2f;
        int count = menuItems.size();
        float radius = menuRadius;
        float maxMenuRadius = Math.min(bigWidth, bigHeight) / 2f
                - menuInset - menuItemSize / 2f;
        float[] limits = SectorMenuGeometry.verticalAngles(
                topAvailable, bottomAvailable, radius);
        // 贴顶/贴底时可用张角会缩小；保持至少 4dp 间距需要把弧线半径适度放大。
        for (int pass = 0; pass < 3; pass++) {
            float required = SectorMenuGeometry.radiusForArc(
                    limits[0] + limits[1], count, menuItemSize, menuItemGap);
            if (Float.isFinite(required)) {
                radius = Math.max(menuRadius, Math.min(required, maxMenuRadius));
            }
            limits = SectorMenuGeometry.verticalAngles(topAvailable, bottomAvailable, radius);
        }
        menuTopAngle = limits[0];
        menuBottomAngle = limits[1];

        menuTargetX = new float[count];
        menuTargetY = new float[count];
        for (int i = 0; i < count; i++) {
            float[] offset = SectorMenuGeometry.openOffset(i, count,
                    position == FloatPos.LEFT, radius, menuInset,
                    menuTopAngle, menuBottomAngle);
            menuTargetX[i] = offset[0];
            menuTargetY[i] = offset[1];
        }
    }

    /**
     * 收起菜单并在收起动画完成后执行 action（可为 null）。
     * 触摸、返回键、动作条目都走这里，不再使用裸 postDelayed。
     */
    private void closeSectorMenu(Runnable action) {
        if (floatViewBig == null || !bigAdded || menuClosing) return;
        menuClosing = true;
        pendingMenuAction = action;
        for (AppCompatImageView item : menuItems) {
            item.setEnabled(false);
            item.setClickable(false);
        }
        animateMenu(false);
    }

    private void animateMenu(boolean open) {
        cancelMenuAnimation();
        float target = open ? 1f : 0f;
        if (Math.abs(menuProgress - target) < 0.001f) {
            menuProgress = target;
            applyMenuProgress(target);
            finishMenuAnimation(open);
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(menuProgress, target);
        long duration = Math.max(1L, Math.round(MENU_ANIM_MS * Math.abs(target - menuProgress)));
        animator.setDuration(duration);
        animator.setInterpolator(new DecelerateInterpolator(1.8f));
        animator.addUpdateListener(animation -> {
            menuProgress = (float) animation.getAnimatedValue();
            applyMenuProgress(menuProgress);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (menuAnimator != animation) return;
                menuAnimator = null;
                menuProgress = target;
                applyMenuProgress(target);
                finishMenuAnimation(open);
            }
        });
        menuAnimator = animator;
        animator.start();
    }

    private void finishMenuAnimation(boolean open) {
        if (open) {
            for (AppCompatImageView item : menuItems) {
                item.setEnabled(true);
                item.setClickable(true);
            }
            return;
        }
        safeRemoveView(floatViewBig);
        resetMenuViews();
        menuClosing = false;
        Runnable action = pendingMenuAction;
        pendingMenuAction = null;
        if (!smallAdded) {
            try {
                windowManager.addView(floatViewSmall, smallParams);
                smallAdded = true;
                isSmallShowing = true;
            } catch (RuntimeException e) {
                isSmallShowing = false;
                AppLog.e(TAG, "restore ball after menu failed", e);
            }
        } else {
            isSmallShowing = true;
        }
        if (action != null) {
            action.run();
        }
    }

    private void applyMenuProgress(float value) {
        float progress = Math.max(0f, Math.min(1f, value));
        for (int i = 0; i < menuItems.size(); i++) {
            AppCompatImageView item = menuItems.get(i);
            float targetX = i < menuTargetX.length ? menuTargetX[i] : 0f;
            float targetY = i < menuTargetY.length ? menuTargetY[i] : 0f;
            item.setTranslationX(targetX * progress);
            item.setTranslationY(targetY * progress);
            item.setAlpha(progress);
        }
    }

    private void resetMenuViews() {
        menuProgress = 0f;
        for (AppCompatImageView item : menuItems) {
            item.setTranslationX(0f);
            item.setTranslationY(0f);
            // 空闲时保持透明：大窗异步移除期间只保留同位置的中心球，不再闪出其他入口。
            item.setAlpha(0f);
            item.setEnabled(true);
            item.setClickable(true);
        }
    }

    private void cancelMenuAnimation() {
        ValueAnimator animator = menuAnimator;
        menuAnimator = null;
        if (animator != null) animator.cancel();
    }

    private void launchAiAssistant() {
        try {
            AIFloatingService.start(this);
        } catch (RuntimeException e) {
            AppLog.e(TAG, "start AI floating service failed", e);
            showToastSafe("无法打开 AI 助手", Toast.LENGTH_SHORT);
        }
    }

    private void launchNodeInspector() {
        boolean requested = AutoRuntime.startInspector(isInspecting -> {
            if (!isInspecting) {
                AppLog.w(TAG, "Inspector failed to start. Accessibility service may be disconnected.");
                showToastSafe("请先开启无障碍服务", Toast.LENGTH_LONG);
            } else {
                AppLog.i(TAG, "Inspector started");
            }
        });
        if (!requested) {
            AppLog.w(TAG, "Inspector component is unavailable or failed to invoke");
            showToastSafe("节点绘制组件不可用", Toast.LENGTH_SHORT);
        }
    }

    private void launchTerminal() {
        startActivity(new Intent(this, com.wumin.merminal.TerminalActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void launchMainScripts() {
        startActivity(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("open_tab", "script"));
    }

    // ==================== 小窗触摸：标准 slop、按帧更新、单动画贴边 ====================
    private class FloatingOnTouchListener implements View.OnTouchListener {
        private int activePointerId = MotionEvent.INVALID_POINTER_ID;
        private float downRawX;
        private float downRawY;
        private boolean dragging;
        private boolean tracking;

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (cancelSnapAnimation()) {
                        settleSnapPosition();
                        if (v.isAttachedToWindow() && windowManager != null) {
                            windowManager.updateViewLayout(v, smallParams);
                        }
                    }
                    stopDragFrame();
                    activePointerId = event.getPointerId(0);
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    dragOriginX = smallParams.x;
                    dragOriginY = smallParams.y;
                    dragging = false;
                    tracking = true;
                    return true;

                case MotionEvent.ACTION_MOVE: {
                    if (!tracking) return true;
                    int pointerIndex = event.findPointerIndex(activePointerId);
                    if (pointerIndex < 0) return true;
                    float dx = event.getRawX() - downRawX;
                    float dy = event.getRawY() - downRawY;
                    if (!dragging && Math.hypot(dx, dy) > touchSlop) {
                        dragging = true;
                    }
                    if (dragging) {
                        applyDragTarget(v, Math.round(dx), Math.round(dy));
                        scheduleDragFrame(v);
                    }
                    return true;
                }

                case MotionEvent.ACTION_POINTER_UP: {
                    int upPointerId = event.getPointerId(event.getActionIndex());
                    if (tracking && upPointerId == activePointerId) {
                        stopDragFrame();
                        boolean wasDragging = dragging;
                        tracking = false;
                        dragging = false;
                        activePointerId = MotionEvent.INVALID_POINTER_ID;
                        if (wasDragging && v.isAttachedToWindow()) {
                            animateToEdge(v);
                        }
                    }
                    return true;
                }

                case MotionEvent.ACTION_UP: {
                    if (!tracking) return true;
                    boolean wasDragging = dragging;
                    tracking = false;
                    dragging = false;
                    activePointerId = MotionEvent.INVALID_POINTER_ID;
                    if (wasDragging) {
                        applyDragTarget(v, Math.round(event.getRawX() - downRawX),
                                Math.round(event.getRawY() - downRawY));
                        stopDragFrame();
                        if (v.isAttachedToWindow()) {
                            windowManager.updateViewLayout(v, smallParams);
                            animateToEdge(v);
                        }
                    } else {
                        openSectorMenu();
                    }
                    return true;
                }

                case MotionEvent.ACTION_CANCEL: {
                    boolean wasTracking = tracking;
                    boolean wasDragging = dragging;
                    tracking = false;
                    dragging = false;
                    activePointerId = MotionEvent.INVALID_POINTER_ID;
                    stopDragFrame();
                    if (wasTracking && wasDragging && v.isAttachedToWindow()) {
                        animateToEdge(v);
                    }
                    return true;
                }

                default:
                    return true;
            }
        }
    }

    private void applyDragTarget(View view, int totalDx, int totalDy) {
        // dragOrigin 保存的是 params 坐标，偏移对起点和终点相同，因此可直接在 params 空间夹紧。
        int minX = effectiveLeft() - windowOffsetX;
        int maxX = effectiveRightBound() - view.getWidth() - windowOffsetX;
        int minY = effectiveTop() - windowOffsetY;
        int maxY = Math.max(minY, effectiveBottomBound() - view.getHeight() - windowOffsetY);
        int targetX = Math.max(minX, Math.min(dragOriginX + totalDx, maxX));
        int targetY = Math.max(minY, Math.min(dragOriginY + totalDy, maxY));
        if (targetX != smallParams.x || targetY != smallParams.y) {
            smallParams.x = targetX;
            smallParams.y = targetY;
        }
    }

    private void scheduleDragFrame(View view) {
        if (dragFramePosted) {
            return;
        }
        dragFramePosted = true;
        view.postOnAnimation(dragFrameRunnable);
    }

    private void stopDragFrame() {
        if (floatViewSmall != null) {
            floatViewSmall.removeCallbacks(dragFrameRunnable);
        }
        dragFramePosted = false;
    }

    private void animateToEdge(View view) {
        cancelSnapAnimation();
        int centerX = smallParams.x + windowOffsetX + view.getWidth() / 2;
        int actualY = smallParams.y + windowOffsetY;
        int[] snap = FloatingEdgeSnap.targetWithTuck(centerX, view.getWidth(),
                actualY, view.getHeight(),
                effectiveLeft(), effectiveTop(), effectiveRightBound(), effectiveBottomBound(),
                edgeTuck);
        int targetX = snap[0] - windowOffsetX;
        int targetY = snap[1] - windowOffsetY;
        position = snap[2] == FloatingEdgeSnap.SIDE_LEFT ? FloatPos.LEFT : FloatPos.RIGHT;
        int startX = smallParams.x;
        int startY = smallParams.y;
        if (startX == targetX && startY == targetY) {
            smallParams.x = targetX;
            smallParams.y = targetY;
            persistPosition();
            return;
        }

        int distance = (int) Math.hypot(targetX - startX, targetY - startY);
        long duration = Math.max(SNAP_MIN_MS, Math.min(SNAP_MAX_MS,
                Math.round(distance * 1000f / Math.max(1f, dp((int) SNAP_SPEED_DP_PER_SECOND)))));
        final int bounceDirection = bounceDirection(startX, targetX);
        final int bouncePx = dp(SNAP_BOUNCE_DP);
        final DecelerateInterpolator snapEase = new DecelerateInterpolator(2f);
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(duration);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(animation -> {
            float t = (float) animation.getAnimatedValue();
            float hit = t <= SNAP_HIT_PHASE ? snapEase.getInterpolation(t / SNAP_HIT_PHASE) : 1f;
            float bounce = 0f;
            if (t > SNAP_HIT_PHASE) {
                // 先用 70% 时长滑到停靠点，再向外嵌入一点并衰减回弹，最后精确落在嵌入位。
                float u = (t - SNAP_HIT_PHASE) / (1f - SNAP_HIT_PHASE);
                bounce = bounceDirection * bouncePx
                        * (float) (Math.sin(2 * Math.PI * u) * (1f - u));
            }
            smallParams.x = Math.round(startX + (targetX - startX) * hit + bounce);
            smallParams.y = Math.round(startY + (targetY - startY) * hit);
            if (view.isAttachedToWindow() && windowManager != null) {
                windowManager.updateViewLayout(view, smallParams);
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (snapAnimator != animation) return;
                snapAnimator = null;
                smallParams.x = targetX;
                smallParams.y = targetY;
                if (view.isAttachedToWindow() && windowManager != null) {
                    windowManager.updateViewLayout(view, smallParams);
                }
                persistPosition();
            }
        });
        snapAnimator = animator;
        animator.start();
    }

    private boolean cancelSnapAnimation() {
        ValueAnimator animator = snapAnimator;
        snapAnimator = null;
        if (animator != null) {
            animator.cancel();
            return true;
        }
        return false;
    }

    private int bounceDirection(int startX, int targetX) {
        int dir = Integer.signum(targetX - startX);
        if (dir != 0) return dir;
        return position == FloatPos.LEFT ? -1 : 1;
    }

    /** 贴边动画中断时立即落到已决定的停靠边并保存，避免小球停在屏幕中间。 */
    private void settleSnapPosition() {
        if (floatViewSmall == null) return;
        int centerX = smallParams.x + windowOffsetX + smallSize / 2;
        int actualY = smallParams.y + windowOffsetY;
        int[] snap = FloatingEdgeSnap.targetWithTuck(centerX, smallSize,
                actualY, smallSize,
                effectiveLeft(), effectiveTop(), effectiveRightBound(), effectiveBottomBound(),
                edgeTuck);
        position = snap[2] == FloatingEdgeSnap.SIDE_LEFT ? FloatPos.LEFT : FloatPos.RIGHT;
        smallParams.x = snap[0] - windowOffsetX;
        smallParams.y = snap[1] - windowOffsetY;
        persistPosition();
    }

    /** Toast 在部分新系统后台可能被限制，失败只记录日志，不影响悬浮窗本身。 */
    private void showToastSafe(String msg, int duration) {
        AppLog.i(TAG, msg);
        try {
            Toast.makeText(getApplicationContext(), msg, duration).show();
        } catch (RuntimeException e) {
            AppLog.w(TAG, "toast unavailable: " + msg);
        }
    }

    // ==================== 内部枚举 ====================
    private enum FloatPos {
        LEFT, RIGHT
    }
}
