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
}
