package com.wumin.floating;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.PointF;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import com.wumin.logger.AppLog;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.graphics.drawable.GradientDrawable;
import android.app.Dialog;
import android.util.TypedValue;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.lifecycle.LifecycleService;

import androidx.appcompat.widget.AppCompatImageView;

import com.wumin.ai.AIFloatingService;
import com.wumin.automation.AutoRuntime;
import com.wumin.wuminpy.MainActivity;
import com.wumin.wuminpy.R;

import java.util.ArrayList;
import java.util.List;

public class FloatingWindowService extends LifecycleService {
    private static final String TAG = "FloatingWindowService";

    // ==================== 常量定义 ====================
    /**
     * 小悬浮窗尺寸（px）
     */
    private static final int SMALL_SIZE = 120;
    /**
     * 大悬浮窗宽度（px）
     */
    private static final int BIG_WIDTH = 600;          // 300+300
    /**
     * 大悬浮窗高度（px）
     */
    private static final int BIG_HEIGHT = 520;         // 400+100+25
    /**
     * 扇形半径（px）
     */
    private static final int RADIUS = 200;
    /**
     * 小窗展开为大窗时的水平偏移量（px）
     */
    private static final int EXPAND_OFFSET_X = 240;
    /**
     * 小窗展开为大窗时的垂直偏移量（px）
     */
    private static final int EXPAND_OFFSET_Y = 200;
    /**
     * 动画时长（ms）
     */
    private static final int ANIM_DURATION = 350;
    /**
     * 移动判定阈值（px）
     */
    private static final int MOVE_THRESHOLD = 3;
    /**
     * 点击判定阈值（px）
     */
    private static final int CLICK_THRESHOLD = 10;

    // ==================== 成员变量 ====================
    private int screenWidth;
    private int screenHeight;

    private View floatViewSmall;
    private View floatViewBig;
    private List<AppCompatImageView> menuItems = new ArrayList<>();
    private AppCompatImageView floatMore;

    private WindowManager windowManager;
    private WindowManager.LayoutParams smallParams;      // 小窗布局参数
    private WindowManager.LayoutParams bigParams;        // 大窗布局参数
    private FloatingToolbox toolbox;

    /**
     * 当前显示的窗口类型：true=小窗，false=大窗
     */
    private boolean isSmallShowing = true;
    /**
     * 当前贴边位置
     */
    private FloatPos position = FloatPos.LEFT;

    // Binder 用于外部控制
    private final MsgBinder binder = new MsgBinder();

    // ==================== 生命周期 ====================
    @Override
    public void onCreate() {
        super.onCreate();
        AppLog.d(TAG, "onCreate");

        // 初始化视图
        initViews();

        // 获取窗口管理器
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

        // 获取屏幕尺寸
        updateScreenSize();

        // 初始化布局参数（小窗）
        smallParams = createLayoutParams(SMALL_SIZE, SMALL_SIZE);
        smallParams.x = 0;
        smallParams.y = screenHeight / 3;
    }

    private void initViews() {
        floatViewSmall = View.inflate(this, R.layout.float_small_view, null);
        floatViewSmall.setOnTouchListener(new FloatingOnTouchListener());

        // 【核心修改 1】：用一个自定义的 FrameLayout 包裹大悬浮窗，用于拦截返回键！
        floatViewBig = new FrameLayout(this) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                // 如果按下了返回键，并且是抬起动作
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    floatMore.setClickable(false);
                    closeSectorMenu(); // 执行收起菜单的动画
                    return true; // 消费掉这个按键，不再传给底层的 App
                }
                return super.dispatchKeyEvent(event);
            }
        };
        // 将原有的布局 inflate 到这个 FrameLayout 中
        View.inflate(this, R.layout.float_big_view, (ViewGroup) floatViewBig);

//        floatViewBig = View.inflate(this, R.layout.float_big_view, null);
        floatMore = floatViewBig.findViewById(R.id.float_more);
        menuItems.add(floatViewBig.findViewById(R.id.float_iv1));
        menuItems.add(floatViewBig.findViewById(R.id.float_iv2));
        menuItems.add(floatViewBig.findViewById(R.id.float_iv3));
        menuItems.add(floatViewBig.findViewById(R.id.float_iv4));
        menuItems.add(floatViewBig.findViewById(R.id.float_iv5));

        floatMore.setOnClickListener(v -> {
            floatMore.setClickable(false);
            closeSectorMenu();
        });

        menuItems.get(1).setOnClickListener(v -> {
            // 启动 AI 服务
            AIFloatingService.start(FloatingWindowService.this);

            // 彻底隐藏当前的主悬浮窗（连小圆点也不显示）
//            hideFloatingWindow();
            closeSectorMenu();
        });

        menuItems.get(2).setOnClickListener(v -> {
            closeSectorMenu();
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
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
            }, ANIM_DURATION + 50);
        });

        // ── 按钮 2：弹出终端 ──
        menuItems.get(3).setOnClickListener(v -> {
            closeSectorMenu();
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                startActivity(new Intent(FloatingWindowService.this, com.wumin.merminal.TerminalActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }, 200);
        });

        // ── 按钮 3：弹出运行脚本目录列表 ──
        menuItems.get(4).setOnClickListener(v -> {
            closeSectorMenu();
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                startActivity(new Intent(FloatingWindowService.this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("open_tab", "script"));
            }, 200);
        });

        // ── 按钮 4：工具箱弹窗 ──
        menuItems.get(0).setOnClickListener(v -> {
            closeSectorMenu();
            new Handler(Looper.getMainLooper()).postDelayed(() -> showToolboxDialog(), ANIM_DURATION + 50);
        });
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

    private void updateScreenSize() {
        DisplayMetrics dm = new DisplayMetrics();
        windowManager.getDefaultDisplay().getRealMetrics(dm);
        screenWidth = dm.widthPixels;
        screenHeight = dm.heightPixels;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        AppLog.d(TAG, "onStartCommand");
//        showFloatingWindow();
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
        updateScreenSize();
        // 如果小窗正在显示，校正其位置（防止移出屏幕）
        if (isSmallShowing && floatViewSmall != null && floatViewSmall.isAttachedToWindow()) {
            adjustPositionAfterRotation(floatViewSmall, smallParams);
        } else if (!isSmallShowing && floatViewBig != null && floatViewBig.isAttachedToWindow()) {
            // 大窗也可校正位置（如果需要）
            // 此处暂不处理，因为大窗一般不会拖动
        }
    }

    private void adjustPositionAfterRotation(View view, WindowManager.LayoutParams params) {
        int maxX = screenWidth - view.getWidth();
        int maxY = screenHeight - view.getHeight();
        params.x = Math.max(0, Math.min(params.x, maxX));
        params.y = Math.max(0, Math.min(params.y, maxY));
        windowManager.updateViewLayout(view, params);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        closeWindow();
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
            new Handler(Looper.getMainLooper()).post(action);
        }
    }

    // ==================== 显示/隐藏窗口 ====================
    public void showFloatingWindow() {
        if (!Settings.canDrawOverlays(this)) {
            showToastSafe("请先开启悬浮窗权限", android.widget.Toast.LENGTH_LONG);
            return;
        }

        // 关闭当前所有窗口，避免重复
        closeWindow();

        if (floatViewSmall != null && !floatViewSmall.isAttachedToWindow()) {
            smallParams.width = SMALL_SIZE;
            smallParams.height = SMALL_SIZE;
            // 可以恢复上次位置，这里简单使用默认位置
            smallParams.x = 0;
            smallParams.y = screenHeight / 3;
            windowManager.addView(floatViewSmall, smallParams);
            isSmallShowing = true;
        }
    }

    public void hideFloatingWindow() {
        closeWindow();
    }

    public void closeWindow() {
        try {
            dismissToolboxDialog();
            if (floatViewSmall != null && floatViewSmall.isAttachedToWindow()) {
                windowManager.removeView(floatViewSmall);
            }
            if (floatViewBig != null && floatViewBig.isAttachedToWindow()) {
                windowManager.removeView(floatViewBig);
            }
            position = FloatPos.LEFT;
        } catch (Exception e) {
            AppLog.e(TAG, "remove view failed", e);
        }
    }

    // ==================== 工具箱弹窗 ====================
    private void showToolboxDialog() {
        if (toolbox != null && toolbox.isShowing()) return;
        toolbox = new FloatingToolbox(this, new FloatingToolbox.Host() {
            @Override
            public String foregroundPackage() {
                return getForegroundPackage();
            }

            @Override
            public String currentActivityInfo() {
                return getCurrentActivityInfo();
            }

            @Override
            public void onAction(int index, String currentPkg) {
                handleToolboxAction(index, currentPkg);
            }
        });
        toolbox.show();
    }

    private void dismissToolboxDialog() {
        if (toolbox != null) toolbox.dismiss();
    }

    private int dp(int dps) {
        return (int) (dps * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void handleToolboxAction(int which, String currentPkg) {
        switch (which) {
            case 0:
                openAccessibilitySettings();
                break;
            case 1:
                copyToClipboard(currentPkg);
                showToastSafe("包名已复制: " + currentPkg, android.widget.Toast.LENGTH_SHORT);
                break;
            case 2:
                copyToClipboard(currentPkg);
                showToastSafe("已复制", android.widget.Toast.LENGTH_SHORT);
                break;
            case 3:
                openMainActivity();
                break;
            case 4:
                hideFloatingWindow();
                break;
        }
    }


    private String getForegroundPackage() {
        return AutoRuntime.getForegroundPackage();
    }

    private String getCurrentActivityInfo() {
        try {
            java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(
                            Runtime.getRuntime().exec("dumpsys activity activities").getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains("mResumedActivity") || line.contains("mFocusedActivity")) {
                    reader.close();
                    // 提取包名/Activity
                    int start = line.indexOf("com.");
                    if (start >= 0) {
                        int end = line.indexOf(' ', start);
                        if (end < 0) end = line.length();
                        return line.substring(start, end);
                    }
                    return line.trim();
                }
            }
            reader.close();
        } catch (Exception e) {
            AppLog.e(TAG, "获取当前活动失败", e);
        }
        return "(无法获取)";
    }

    private void openAccessibilitySettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            showToastSafe("无法打开无障碍设置", android.widget.Toast.LENGTH_SHORT);
        }
    }

    private void openMainActivity() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        startActivity(intent);
    }

    private void copyToClipboard(String text) {
        if (text == null || text.isEmpty()) return;
        // 必须用 ApplicationContext，系统剪贴板内部弹 Toast 需要正确 context
        android.content.ClipboardManager clipboard =
                (android.content.ClipboardManager) getApplicationContext().getSystemService(CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("pkg", text));
        }
    }

    // ==================== 扇形菜单动画 ====================
    private void showSectorMenu() {
        int count = menuItems.size();
        for (int i = 0; i < count; i++) {
            float[] offset = SectorMenuGeometry.openOffset(i, count,
                    position == FloatPos.LEFT, RADIUS, 30);
            PointF point = new PointF(offset[0], offset[1]);

            AppCompatImageView item = menuItems.get(i);
            item.setTranslationX(0);
            item.setTranslationY(0);

            ObjectAnimator animX = ObjectAnimator.ofFloat(item, "translationX", point.x);
            ObjectAnimator animY = ObjectAnimator.ofFloat(item, "translationY", point.y);
            AnimatorSet set = new AnimatorSet();
            set.setDuration(ANIM_DURATION).playTogether(animX, animY);
            int finalI = i;
            set.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (finalI == 0) floatMore.setClickable(true);
                }
            });
            set.start();
        }

        ObjectAnimator.ofFloat(floatMore, "alpha", 1f, 0.6f).setDuration(ANIM_DURATION).start();
        ObjectAnimator.ofFloat(floatMore, "rotationY", 0f, 360f).setDuration(ANIM_DURATION).start();
    }

    private void closeSectorMenu() {
        int count = menuItems.size();
        for (int i = 0; i < count; i++) {
            float[] offset = SectorMenuGeometry.closeOffset(i, count,
                    position == FloatPos.LEFT, RADIUS, 30);
            PointF point = new PointF(offset[0], offset[1]);

            AppCompatImageView item = menuItems.get(i);
            ObjectAnimator animX = ObjectAnimator.ofFloat(item, "translationX", point.x, 0);
            ObjectAnimator animY = ObjectAnimator.ofFloat(item, "translationY", point.y, 0);
            AnimatorSet set = new AnimatorSet();
            set.setDuration(ANIM_DURATION).playTogether(animX, animY);
            int finalI = i;
            set.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (finalI == 0) {
                        // 切换回小悬浮窗
                        smallParams.width = SMALL_SIZE;
                        smallParams.height = SMALL_SIZE;
                        smallParams.x = bigParams.x + EXPAND_OFFSET_X;
                        smallParams.y = bigParams.y + EXPAND_OFFSET_Y;
                        if (floatViewSmall != null && !floatViewSmall.isAttachedToWindow()) {
                            windowManager.addView(floatViewSmall, smallParams);
                        }
                        windowManager.removeView(floatViewBig);
                        floatMore.setClickable(true);
                        isSmallShowing = true;
                    }
                }
            });
            set.start();
        }
    }

    // ==================== 小窗触摸监听（含贴边回弹） ====================
    private class FloatingOnTouchListener implements View.OnTouchListener {
        private float downX, downY;
        private float lastX, lastY;
        private boolean isDragging;

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    downX = event.getRawX();
                    downY = event.getRawY();
                    lastX = downX;
                    lastY = downY;
                    isDragging = false;
                    return true;

                case MotionEvent.ACTION_MOVE:
                    float rawX = event.getRawX();
                    float rawY = event.getRawY();
                    float dx = rawX - lastX;
                    float dy = rawY - lastY;

                    if (!isDragging && (Math.abs(dx) > MOVE_THRESHOLD || Math.abs(dy) > MOVE_THRESHOLD)) {
                        isDragging = true;
                    }

                    if (isDragging) {
                        // 更新小窗位置
                        smallParams.x += (int) dx;
                        smallParams.y += (int) dy;
                        // 允许拖出屏幕一部分，但限制不能完全移出（防止无法拖回）
                        smallParams.x = Math.max(-v.getWidth() / 2, Math.min(smallParams.x, screenWidth - v.getWidth() / 2));
                        smallParams.y = Math.max(0, Math.min(smallParams.y, screenHeight - v.getHeight()));
                        windowManager.updateViewLayout(v, smallParams);
                    }

                    lastX = rawX;
                    lastY = rawY;
                    break;

                case MotionEvent.ACTION_UP:
                    float upX = event.getRawX();
                    float upY = event.getRawY();
                    float totalDx = upX - downX;
                    float totalDy = upY - downY;

                    if (!isDragging && Math.abs(totalDx) < CLICK_THRESHOLD && Math.abs(totalDy) < CLICK_THRESHOLD) {
                        // 点击事件：展开大悬浮窗
                        floatMore.setClickable(false);
                        // 保存当前小窗位置，用于计算大窗位置
                        int bigX = smallParams.x - EXPAND_OFFSET_X;
                        int bigY = smallParams.y - EXPAND_OFFSET_Y;
                        // 边界限制
//                        bigX = Math.max(0, Math.min(bigX, screenWidth - BIG_WIDTH));
//                        bigY = Math.max(0, Math.min(bigY, screenHeight - BIG_HEIGHT));

                        // 设置大窗布局参数
//                        bigParams = createLayoutParams(BIG_WIDTH, BIG_HEIGHT);
//                        bigParams.x = bigX;
//                        bigParams.y = bigY;
//
//                        windowManager.addView(floatViewBig, bigParams);
//                        showSectorMenu();

                        // 设置大窗布局参数
                        bigParams = createLayoutParams(BIG_WIDTH, BIG_HEIGHT);
                        bigParams.x = bigX;
                        bigParams.y = bigY;

                        // 【核心修改 2】：删掉 FLAG_NOT_FOCUSABLE！
                        // 换成 FLAG_NOT_TOUCH_MODAL (允许接收按键，同时允许点击悬浮窗外部)
                        bigParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;

                        windowManager.addView(floatViewBig, bigParams);

                        // 👇👇👇 加上这两行代码，强制大窗抢夺按键焦点 👇👇👇
                        floatViewBig.setFocusableInTouchMode(true);
                        floatViewBig.requestFocus();

                        showSectorMenu();

                        windowManager.removeView(floatViewSmall);
                        isSmallShowing = false;
                    } else {
                        // 拖动结束：执行贴边回弹动画
                        animateToEdge(v);
                    }
                    isDragging = false;
                    break;
            }
            return true;
        }

        /**
         * 执行贴边回弹动画
         */
        private void animateToEdge(View v) {
            int centerX = smallParams.x + v.getWidth() / 2;
            int[] snap = FloatingEdgeSnap.target(centerX, v.getWidth(), screenWidth,
                    smallParams.y, v.getHeight(), screenHeight);
            int targetX = snap[0];
            int targetY = snap[1];
            position = snap[2] == FloatingEdgeSnap.SIDE_LEFT ? FloatPos.LEFT : FloatPos.RIGHT;

            // 计算动画时长（基于距离，最长ANIM_DURATION）
            int deltaX = targetX - smallParams.x;
            int deltaY = targetY - smallParams.y;
            long duration = (long) (Math.hypot(deltaX, deltaY) / 1000 * ANIM_DURATION);
            duration = Math.min(duration, ANIM_DURATION);

            // 创建属性动画
            ObjectAnimator animX = ObjectAnimator.ofInt(FloatingWindowService.this, "smallWindowX", smallParams.x, targetX);
            ObjectAnimator animY = ObjectAnimator.ofInt(FloatingWindowService.this, "smallWindowY", smallParams.y, targetY);
            AnimatorSet set = new AnimatorSet();
            set.setDuration(duration);
            set.setInterpolator(new OvershootInterpolator(1.2f)); // 弹性系数
            set.playTogether(animX, animY);
            set.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    // 确保最终位置正确
                    smallParams.x = targetX;
                    smallParams.y = targetY;
                    windowManager.updateViewLayout(v, smallParams);
                }
            });
            set.start();
        }
    }

    // ==================== 属性动画 Setter（供 ObjectAnimator 调用） ====================
    public void setSmallWindowX(int x) {
        smallParams.x = x;
        if (floatViewSmall != null && floatViewSmall.isAttachedToWindow()) {
            windowManager.updateViewLayout(floatViewSmall, smallParams);
        }
    }

    public void setSmallWindowY(int y) {
        smallParams.y = y;
        if (floatViewSmall != null && floatViewSmall.isAttachedToWindow()) {
            windowManager.updateViewLayout(floatViewSmall, smallParams);
        }
    }

    /**
     * Android 14+ 悬浮窗不支持 Toast，静默忽略
     */
    private void showToastSafe(String msg, int duration) {
        android.util.Log.i("FloatingWindow", msg);
    }

    // ==================== 内部枚举 ====================
    private enum FloatPos {
        LEFT, RIGHT
    }
}
