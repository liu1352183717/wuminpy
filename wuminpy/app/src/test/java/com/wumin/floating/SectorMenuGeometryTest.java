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
}
