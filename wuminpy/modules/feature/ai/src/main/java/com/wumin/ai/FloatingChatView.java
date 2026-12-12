package com.wumin.ai;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;

/**
 * AI 悬浮窗根视图 — 支持展开/最小化气泡两种模式
 * <p>
 * 展开模式: 显示完整聊天界面 (float_big_view_)，可拖动标题栏、缩放右下角。
 * 气泡模式: 显示圆形气泡 (float_bubble)，可拖动，带 AI 状态指示灯。
 * 点击气泡 → 展开回大窗；点击最小化按钮 → 缩成气泡。
 */
public class FloatingChatView extends FrameLayout {

    private WindowManager windowManager;
    private WindowManager.LayoutParams layoutParams;
    private int touchSlop;

    // 两种视图
    private View bubbleView;       // 最小化气泡
    private View expandedView;     // 展开后的大窗口
    private ChatContentView chatContentView;

    // 气泡状态指示
    private View bubbleStatusDot;

    // 当前模式
    private boolean isMinimized = false;

    private OnModeChangeListener modeChangeListener;
    private OnExpandListener expandListener;

    public interface OnModeChangeListener {
        void onMinimize();
        void onClose();
    }

    /** 气泡被点击时回调，让 Service 切换到展开状态 */
    public interface OnExpandListener {
        void onExpandRequested();
    }

    public FloatingChatView(Context context) {
        super(context);
        init(context);
    }

    public FloatingChatView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        windowManager = (WindowManager) context.getApplicationContext()
                .getSystemService(Context.WINDOW_SERVICE);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        Context themedContext = com.wumin.core.ui.ThemedContext.wrap(context.getApplicationContext());

        // ── 加载气泡视图 ──────────────────────────────────
        bubbleView = LayoutInflater.from(themedContext)
                .inflate(R.layout.ai_float_bubble, this, false);
        bubbleView.setVisibility(GONE);
        bubbleView.setOnTouchListener(new BubbleTouchListener());
        addView(bubbleView);

        bubbleStatusDot = bubbleView.findViewById(R.id.bubble_status_dot);

        // ── 加载展开大窗 ──────────────────────────────────
        expandedView = LayoutInflater.from(themedContext)
                .inflate(R.layout.float_big_view_, this, false);
        addView(expandedView);

        // 标题栏拖动
        View titleBar = expandedView.findViewById(R.id.title_bar);
        if (titleBar != null) titleBar.setOnTouchListener(new TitleBarDragListener());

        // 按钮绑定
        ImageView btnMinimize = expandedView.findViewById(R.id.btn_minimize);
        ImageView btnClose = expandedView.findViewById(R.id.btn_close);
        ImageView btnStop = expandedView.findViewById(R.id.btn_stop);
        ImageView btnHistory = expandedView.findViewById(R.id.btn_history);
        ImageView btnMemory = expandedView.findViewById(R.id.btn_memory);
        ImageView btnNewChat = expandedView.findViewById(R.id.btn_new_chat);

        if (btnHistory != null) {
            btnHistory.setOnClickListener(v -> {
                if (chatContentView != null) chatContentView.showHistoryDialog();
            });
        }
        if (btnMemory != null) {
            btnMemory.setOnClickListener(v -> {
                if (chatContentView != null) chatContentView.showMemoryManager();
            });
        }
        if (btnNewChat != null) {
            btnNewChat.setOnClickListener(v -> {
                if (chatContentView != null) chatContentView.startNewChat();
            });
        }
        if (btnMinimize != null) {
            btnMinimize.setOnClickListener(v -> minimize());
        }
        if (btnStop != null) {
            btnStop.setOnClickListener(v -> {
                if (chatContentView != null) {
                    chatContentView.stopCurrentResponse();
                }
            });
            btnStop.setOnLongClickListener(v -> {
                if (chatContentView != null) {
                    chatContentView.stopAIAgent();
                    chatContentView.addMessage(
                            new com.wumin.core.ai.ChatMessage(
                                    com.wumin.core.ai.ChatMessage.TYPE_SYSTEM,
                                    "已强制停止 AI Agent"));
                }
                return true;
            });
        }

        if (btnClose != null) {
            btnClose.setOnClickListener(v -> {
                if (chatContentView != null) chatContentView.stopAIAgent();
                if (modeChangeListener != null) modeChangeListener.onClose();
            });
        }

        // 聊天内容
        FrameLayout chatContainer = expandedView.findViewById(R.id.chat_container);
        if (chatContainer != null) {
            chatContentView = new ChatContentView(context);
            chatContentView.setFloatingParent(this);
            chatContainer.addView(chatContentView);

            chatContentView.post(() -> {
                View resizeHandle = chatContentView.findViewById(R.id.resize_handle);
                if (resizeHandle != null) {
                    resizeHandle.setOnTouchListener(new ResizeListener());
                }
            });
        }
    }

    // ====================== 公开 API ======================

    public void setLayoutParams(WindowManager.LayoutParams params) {
        this.layoutParams = params;
    }

    public void setOnModeChangeListener(OnModeChangeListener listener) {
        this.modeChangeListener = listener;
    }

    public void setOnExpandListener(OnExpandListener listener) {
        this.expandListener = listener;
    }

    /** 是否处于最小化（气泡）状态 */
    public boolean isMinimized() {
        return isMinimized;
    }

    /**
     * 更新气泡状态指示灯颜色
     *
     * @param status "idle" | "thinking" | "executing" | "error"
     */
    public void updateBubbleStatus(String status) {
        if (bubbleStatusDot == null) return;

        int drawableRes;
        switch (status != null ? status : "idle") {
            case "thinking":
                drawableRes = R.drawable.ai_bg_status_dot_thinking;
                break;
            case "executing":
                drawableRes = R.drawable.ai_bg_status_dot_executing;
                break;
            case "error":
                drawableRes = R.drawable.ai_bg_status_dot_error;
                break;
            default:
                drawableRes = R.drawable.ai_bg_status_dot_idle;
                break;
        }
        bubbleStatusDot.setBackgroundResource(drawableRes);
    }

    /** 获取聊天内容视图（用于状态同步） */
    public ChatContentView getChatContentView() {
        return chatContentView;
    }

    // ====================== 焦点管理 ======================

    public void setWindowFocusable(boolean focusable) {
        if (layoutParams == null || windowManager == null) return;
        if (isMinimized) return; // 气泡模式始终不抢焦点

        if (focusable) {
            layoutParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        } else {
            layoutParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        }
        windowManager.updateViewLayout(this, layoutParams);
    }

    @Override
    public boolean dispatchKeyEventPreIme(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                && event.getAction() == KeyEvent.ACTION_DOWN) {
            if (!isMinimized && chatContentView != null) {
                chatContentView.clearInputFocus();
            }
            return true;
        }
        return super.dispatchKeyEventPreIme(event);
    }

    // ====================== 最小化 / 展开 ======================

    /** 缩成气泡 */
    @SuppressLint("WrongConstant")
    public void minimize() {
        if (isMinimized) return;

        // 先清理输入焦点
        if (chatContentView != null) {
            chatContentView.clearInputFocus();
        }

        isMinimized = true;
        expandedView.setVisibility(GONE);
        bubbleView.setVisibility(VISIBLE);

        // 保存展开时的位置和尺寸
        if (layoutParams != null) {
            layoutParams.width = WindowManager.LayoutParams.WRAP_CONTENT;
            layoutParams.height = WindowManager.LayoutParams.WRAP_CONTENT;
            layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
            windowManager.updateViewLayout(this, layoutParams);
        }

        if (modeChangeListener != null) modeChangeListener.onMinimize();

        // 气泡入场动画
        AlphaAnimation fadeIn = new AlphaAnimation(0f, 1f);
        fadeIn.setDuration(200);
        bubbleView.startAnimation(fadeIn);
    }

    /** 从气泡展开回大窗 */
    @SuppressLint("WrongConstant")
    public void expand() {
        if (!isMinimized) return;

        isMinimized = false;
        bubbleView.setVisibility(GONE);
        expandedView.setVisibility(VISIBLE);

        if (layoutParams != null) {
            int screenW = getResources().getDisplayMetrics().widthPixels;
            int screenH = getResources().getDisplayMetrics().heightPixels;
            layoutParams.width = (int) (screenW * 0.75);
            layoutParams.height = (int) (screenH * 0.45);
            layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            windowManager.updateViewLayout(this, layoutParams);
        }
    }

    // ====================== 销毁 ======================

    public void destroy() {
        if (chatContentView != null) {
            chatContentView.onDestroy();
        }
    }

    // ====================== 气泡触摸（拖动 + 点击展开）======================
    private class BubbleTouchListener implements OnTouchListener {
        private float downRawX, downRawY;
        private int startX, startY;
        private boolean isClick = true;
        private boolean hasMoved = false;

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    startX = layoutParams.x;
                    startY = layoutParams.y;
                    isClick = true;
                    hasMoved = false;
                    return true;

                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - downRawX;
                    float dy = event.getRawY() - downRawY;

                    if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) {
                        isClick = false;
                        hasMoved = true;
                    }

                    if (!isClick) {
                        layoutParams.x = (int) (startX + dx);
                        layoutParams.y = (int) (startY + dy);
                        windowManager.updateViewLayout(FloatingChatView.this, layoutParams);
                    }
                    return true;

                case MotionEvent.ACTION_UP:
                    if (isClick && !hasMoved) {
                        // 点击气泡 → 展开
                        if (expandListener != null) {
                            expandListener.onExpandRequested();
                        } else {
                            expand();
                        }
                    }
                    return true;
            }
            return false;
        }
    }

    // ====================== 大窗标题栏拖动 ======================
    private class TitleBarDragListener implements OnTouchListener {
        private float startRawX, startRawY;
        private int startX, startY;

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startRawX = event.getRawX();
                    startRawY = event.getRawY();
                    startX = layoutParams.x;
                    startY = layoutParams.y;
                    return true;

                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - startRawX;
                    float dy = event.getRawY() - startRawY;
                    layoutParams.x = (int) (startX + dx);
                    layoutParams.y = (int) (startY + dy);
                    windowManager.updateViewLayout(FloatingChatView.this, layoutParams);
                    return true;
            }
            return false;
        }
    }

    // ====================== 右下角缩放 ======================
    private class ResizeListener implements OnTouchListener {
        private float startRawX, startRawY;
        private int startWidth, startHeight;
        private boolean resizing;

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startRawX = event.getRawX();
                    startRawY = event.getRawY();
                    startWidth = layoutParams.width;
                    startHeight = layoutParams.height;
                    resizing = true;
                    v.setPressed(true);
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    return true;

                case MotionEvent.ACTION_MOVE:
                    if (!resizing) return true;
                    int dx = (int) (event.getRawX() - startRawX);
                    int dy = (int) (event.getRawY() - startRawY);
                    layoutParams.width = Math.max(300, startWidth + dx);
                    layoutParams.height = Math.max(400, startHeight + dy);
                    windowManager.updateViewLayout(FloatingChatView.this, layoutParams);
                    return true;

                case MotionEvent.ACTION_UP:
                    resizing = false;
                    v.setPressed(false);
                    v.performClick();
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                    return true;

                case MotionEvent.ACTION_CANCEL:
                    resizing = false;
                    v.setPressed(false);
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                    return true;
            }
            return false;
        }
    }
}
