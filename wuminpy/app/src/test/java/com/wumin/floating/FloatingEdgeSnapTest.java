package com.wumin.floating;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 贴边回弹定位的回归测试。 */
public class FloatingEdgeSnapTest {

    private static final int W = 120;      // 悬浮球宽度
    private static final int H = 120;
    private static final int SCREEN_W = 1080;
    private static final int SCREEN_H = 2400;

    @Test
    public void leftHalfSnapsToLeftEdge() {
        int[] r = FloatingEdgeSnap.target(300, W, SCREEN_W, 500, H, SCREEN_H);
        assertEquals(0, r[0]);
        assertEquals(500, r[1]);
        assertEquals(FloatingEdgeSnap.SIDE_LEFT, r[2]);
    }

    @Test
    public void rightHalfSnapsToRightEdge() {
        int[] r = FloatingEdgeSnap.target(800, W, SCREEN_W, 500, H, SCREEN_H);
        assertEquals(SCREEN_W - W, r[0]);
        assertEquals(FloatingEdgeSnap.SIDE_RIGHT, r[2]);
    }

    @Test
    public void middlePositionGoesRight() {
        // 恰好在一半时按旧逻辑归右
        int[] r = FloatingEdgeSnap.target(SCREEN_W / 2, W, SCREEN_W, 500, H, SCREEN_H);
        assertEquals(FloatingEdgeSnap.SIDE_RIGHT, r[2]);
    }

    @Test
    public void topAndBottomAreClamped() {
        int[] top = FloatingEdgeSnap.target(100, W, SCREEN_W, -80, H, SCREEN_H);
        assertEquals(0, top[1]);

        int[] bottom = FloatingEdgeSnap.target(100, W, SCREEN_W, SCREEN_H + 50, H, SCREEN_H);
        assertEquals(SCREEN_H - H, bottom[1]);
    }

    @Test
    public void safeInsetsKeepBallBetweenSystemBars() {
        int width = 143;
        int height = 143;
        int safeLeft = 24;
        int safeTop = 80;
        int safeRight = 1060;
        int safeBottom = 2200;
        int[] left = FloatingEdgeSnap.targetInBounds(500, width, 300, height,
                safeLeft, safeTop, safeRight, safeBottom);
        assertEquals(safeLeft, left[0]);
        assertEquals(300, left[1]);
        assertEquals(FloatingEdgeSnap.SIDE_LEFT, left[2]);

        int[] bottomRight = FloatingEdgeSnap.targetInBounds(800, width,
                safeBottom + 120, height, safeLeft, safeTop, safeRight, safeBottom);
        assertEquals(safeRight - width, bottomRight[0]);
        assertEquals(safeBottom - height, bottomRight[1]);
        assertEquals(FloatingEdgeSnap.SIDE_RIGHT, bottomRight[2]);
    }

    @Test
    public void tuckedSnapEmbedsBallPartiallyBeyondSideEdges() {
        int tuck = 24;
        int[] left = FloatingEdgeSnap.targetWithTuck(300, W, 500, H,
                0, 80, SCREEN_W, SCREEN_H - 120, tuck);
        assertEquals("左侧嵌入后窗口左缘应超出屏幕", -tuck, left[0]);
        assertEquals(500, left[1]);
        assertEquals(FloatingEdgeSnap.SIDE_LEFT, left[2]);

        int[] right = FloatingEdgeSnap.targetWithTuck(800, W, 500, H,
                0, 80, SCREEN_W, SCREEN_H - 120, tuck);
        assertEquals("右侧嵌入后窗口右缘应超出屏幕", SCREEN_W - W + tuck, right[0]);
        assertEquals(FloatingEdgeSnap.SIDE_RIGHT, right[2]);
        assertEquals("嵌入不应改变纵向安全区夹紧", 500, right[1]);
    }

    @Test
    public void tuckIsClampedToNonNegativeAndAtMostOneThirdOfBall() {
        int[] negative = FloatingEdgeSnap.targetWithTuck(100, W, 500, H,
                0, 0, SCREEN_W, SCREEN_H, -30);
        assertEquals(0, negative[0]);

        int[] huge = FloatingEdgeSnap.targetWithTuck(100, W, 500, H,
                0, 0, SCREEN_W, SCREEN_H, 90);
        assertEquals(-W / 3, huge[0]);
    }
}
