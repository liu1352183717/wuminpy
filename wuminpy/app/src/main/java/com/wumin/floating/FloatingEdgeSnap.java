package com.wumin.floating;

/**
 * 悬浮球贴边回弹的目标位置计算。
 *
 * 原来写在 FloatingWindowService.animateToEdge 里，是纯数学，
 * 抽出来可以脱离 Android 验证，也避免"靠左还是靠右"的边界写错。
 */
public final class FloatingEdgeSnap {

    public static final int SIDE_LEFT = 0;
    public static final int SIDE_RIGHT = 1;

    /** 结果数组：{x, y, side}。 */
    public static int[] target(int centerX, int viewWidth, int screenWidth,
                               int currentY, int viewHeight, int screenHeight) {
        boolean left = centerX < screenWidth / 2;
        int x = left ? 0 : screenWidth - viewWidth;
        int y = Math.max(0, Math.min(currentY, screenHeight - viewHeight));
        return new int[]{x, y, left ? SIDE_LEFT : SIDE_RIGHT};
    }
}
