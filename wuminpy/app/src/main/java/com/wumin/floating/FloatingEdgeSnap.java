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
        return targetInBounds(centerX, viewWidth, currentY, viewHeight,
                0, 0, screenWidth, screenHeight);
    }

    /**
     * 在安全区内贴边：left/right/top/bottom 是系统栏与刘海扣除后的可用边界。
     * 竖直位置夹在 [top, bottom - viewHeight]，水平靠左或右边缘停靠。
     */
    public static int[] targetInBounds(int centerX, int viewWidth,
                                       int currentY, int viewHeight,
                                       int left, int top, int right, int bottom) {
        return targetWithTuck(centerX, viewWidth, currentY, viewHeight,
                left, top, right, bottom, 0);
    }

    /**
     * 与 {@link #targetInBounds} 相同，但靠边后再向屏幕外侧嵌入 tuckPx：
     * 左停靠 x = left - tuck，右停靠 x = right - viewWidth + tuck。
     * 嵌入量限制在球宽的 1/3 内，保证可见部分仍可点按。
     */
    public static int[] targetWithTuck(int centerX, int viewWidth,
                                       int currentY, int viewHeight,
                                       int left, int top, int right, int bottom,
                                       int tuckPx) {
        int midpoint = (left + right) / 2;
        boolean leftSide = centerX < midpoint;
        int tuck = Math.max(0, Math.min(tuckPx, Math.max(0, viewWidth / 3)));
        int x = leftSide
                ? left - tuck
                : Math.max(left, right - viewWidth) + tuck;
        int minY = top;
        int maxY = Math.max(minY, bottom - viewHeight);
        int y = Math.max(minY, Math.min(currentY, maxY));
        return new int[]{x, y, leftSide ? SIDE_LEFT : SIDE_RIGHT};
    }
}
