package com.wumin.floating;

/**
 * 悬浮球扇形菜单的位置计算。
 *
 * 原来分散在 FloatingWindowService 的 showSectorMenu / closeSectorMenu 里，
 * 是纯数学，抽出来便于单测，也避免两处角度写反。
 */
public final class SectorMenuGeometry {

    /** 扇形展开时图标相对悬浮球的位移（x, y）。 */
    public static float[] openOffset(int index, int count, boolean left, float radius, float inset) {
        int angle = left ? baseAngle(count) * index + 270 : baseAngle(count) * index - 270;
        return toPoint(angle, left, radius, inset);
    }

    /** 收起时图标要移动到的位置（与展开对称）。 */
    public static float[] closeOffset(int index, int count, boolean left, float radius, float inset) {
        int angle = left ? baseAngle(count) * index - 90 : baseAngle(count) * index + 90;
        return toPoint(angle, left, radius, inset);
    }

    /** 相邻两个图标之间的角度差。 */
    static int baseAngle(int count) {
        return count <= 1 ? 0 : 180 / (count - 1);
    }

    private static float[] toPoint(int angle, boolean left, float radius, float inset) {
        double rad = Math.toRadians(angle);
        float[] point = new float[2];
        point[0] = (float) (Math.cos(rad) * radius) + (left ? inset : -inset);
        point[1] = (float) (-Math.sin(rad) * radius);
        return point;
    }
}
