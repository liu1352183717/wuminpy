package com.wumin.floating;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 扇形菜单几何的回归测试：角度、半径、左右镜像。 */
public class SectorMenuGeometryTest {

    private static final float R = 200f;
    private static final float INSET = 30f;
    private static final float DELTA = 0.001f;

    @Test
    public void leftSideFirstItemIsDirectlyBelow() {
        float[] p = SectorMenuGeometry.openOffset(0, 2, true, R, INSET);
        assertEquals(INSET, p[0], DELTA);
        assertEquals(R, p[1], DELTA);
    }

    @Test
    public void leftSideSecondItemIsDirectlyAbove() {
        float[] p = SectorMenuGeometry.openOffset(1, 2, true, R, INSET);
        assertEquals(INSET, p[0], DELTA);
        assertEquals(-R, p[1], DELTA);
    }

    @Test
    public void rightSideIsMirroredHorizontally() {
        float[] left = SectorMenuGeometry.openOffset(0, 2, true, R, INSET);
        float[] right = SectorMenuGeometry.openOffset(0, 2, false, R, INSET);
        assertEquals(left[0], -right[0], DELTA);
        assertEquals(-left[1], right[1], DELTA);
    }

    @Test
    public void radiusScalesOffset() {
        float[] small = SectorMenuGeometry.openOffset(0, 2, true, 100f, INSET);
        float[] big = SectorMenuGeometry.openOffset(0, 2, true, 200f, INSET);
        assertEquals(100f, small[1], DELTA);
        assertEquals(200f, big[1], DELTA);
    }

    @Test
    public void angleStepDependsOnItemCount() {
        assertEquals(180, SectorMenuGeometry.baseAngle(2));
        assertEquals(90, SectorMenuGeometry.baseAngle(3));
        assertEquals(60, SectorMenuGeometry.baseAngle(4));
        // 只有一个图标时不应除零
        assertEquals(0, SectorMenuGeometry.baseAngle(1));
    }

    @Test
    public void closeOffsetForFirstItemMatchesOpenPosition() {
        // 收起时第一个图标回到展开起点，两处坐标应一致
        float[] open = SectorMenuGeometry.openOffset(0, 3, true, R, INSET);
        float[] close = SectorMenuGeometry.closeOffset(0, 3, true, R, INSET);
        assertEquals(open[0], close[0], DELTA);
        assertEquals(open[1], close[1], DELTA);
    }

    @Test
    public void allItemsStayInsideRadiusPlusInset() {
        for (int count = 2; count <= 8; count++) {
            for (int i = 0; i < count; i++) {
                float[] p = SectorMenuGeometry.openOffset(i, count, true, R, INSET);
                double distance = Math.hypot(p[0] - INSET, p[1]);
                assertTrue("第 " + i + " 个图标超出半径", Math.abs(distance - R) < 1f);
            }
        }
    }

    @Test
    public void verticalAnglesClampToAvailableSpace() {
        float[] full = SectorMenuGeometry.verticalAngles(300, 200, 200);
        assertEquals(90f, full[0], DELTA);
        assertEquals(90f, full[1], DELTA);

        float[] half = SectorMenuGeometry.verticalAngles(100, 400, 200);
        assertEquals(30f, half[0], DELTA);
        assertEquals(90f, half[1], DELTA);

        float[] none = SectorMenuGeometry.verticalAngles(-50, Double.NaN, 200);
        assertEquals(0f, none[0], DELTA);
        assertEquals(0f, none[1], DELTA);
    }

    @Test
    public void cappedTopFanStaysBelowBallOnEitherSide() {
        float[] angles = SectorMenuGeometry.verticalAngles(0, R, R);
        assertEquals(0f, angles[0], DELTA);
        assertEquals(90f, angles[1], DELTA);
        for (int i = 0; i < 5; i++) {
            float[] left = SectorMenuGeometry.openOffset(i, 5, true, R, INSET,
                    angles[0], angles[1]);
            float[] right = SectorMenuGeometry.openOffset(i, 5, false, R, INSET,
                    angles[0], angles[1]);
            assertTrue("左侧按钮跑到悬浮球左边: " + left[0], left[0] >= INSET - DELTA);
            assertTrue("右侧按钮跑到悬浮球右边: " + right[0], right[0] <= -INSET + DELTA);
            assertTrue("上方按钮被裁切: " + left[1], left[1] >= -DELTA);
            assertTrue("上方按钮被裁切: " + right[1], right[1] >= -DELTA);
            assertTrue("下方超出扇形半径: " + left[1], left[1] <= R + DELTA);
            assertTrue("下方超出扇形半径: " + right[1], right[1] <= R + DELTA);
        }
        float[] leftBottom = SectorMenuGeometry.openOffset(0, 5, true, R, INSET,
                angles[0], angles[1]);
        float[] leftLast = SectorMenuGeometry.openOffset(4, 5, true, R, INSET,
                angles[0], angles[1]);
        assertEquals(INSET, leftBottom[0], DELTA);
        assertEquals(R, leftBottom[1], DELTA);
        assertEquals(R + INSET, leftLast[0], DELTA);
        assertEquals(0f, leftLast[1], DELTA);
    }

    @Test
    public void closeAndOpenShareLimitedAnglesSoInterruptDoesNotJump() {
        float top = 12f;
        float bottom = 73f;
        for (int i = 0; i < 5; i++) {
            float[] open = SectorMenuGeometry.openOffset(i, 5, true, R, INSET, top, bottom);
            float[] close = SectorMenuGeometry.closeOffset(i, 5, true, R, INSET, top, bottom);
            assertEquals(open[0], close[0], DELTA);
            assertEquals(open[1], close[1], DELTA);
        }
    }

    @Test
    public void arcRadiusGrowsWhenVerticalSpaceShrinksFanAngle() {
        float itemSize = 132f;
        float gap = 11f;
        float full = SectorMenuGeometry.radiusForArc(180f, 5, itemSize, gap);
        float quarter = SectorMenuGeometry.radiusForArc(90f, 5, itemSize, gap);
        float baseRadiusAt275Density = 74f * 2.75f;
        assertTrue("整半圆所需半径应小于固定 74dp 半径", full < baseRadiusAt275Density);
        assertTrue("四分之一圆应扩大半径避免重叠", quarter > baseRadiusAt275Density * 1.7f);
        for (float span : new float[]{90f, 120f, 180f}) {
            float radius = SectorMenuGeometry.radiusForArc(span, 5, itemSize, gap);
            double step = Math.toRadians(span / 4d);
            double chord = 2d * radius * Math.sin(step / 2d);
            assertTrue("相邻按钮中心距不足: span=" + span, chord + DELTA >= itemSize + gap);
        }
    }

    @Test
    public void expandedQuarterFanFitsInside340dpBigWindowAt275Density() {
        float density = 2.75f;
        float itemSize = 48f * density;
        float gap = 4f * density;
        float inset = 6f * density;
        float radius = SectorMenuGeometry.radiusForArc(90f, 5, itemSize, gap);
        float halfBig = 340f * density / 2f;
        assertTrue(radius + inset + itemSize / 2f <= halfBig + 1f);
        assertTrue(radius + itemSize / 2f <= halfBig + 1f);
    }
}
