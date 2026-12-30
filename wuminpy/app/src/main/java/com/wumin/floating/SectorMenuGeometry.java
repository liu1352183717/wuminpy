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
        return openOffset(index, count, left, radius, inset, 90f, 90f);
    }

    /**
     * 受限上下空间时的扇形展开位移。上下角度为 0..90，分别表示相对整圆
     * 向上/向下可用比例；空间足够时等价于旧版整半圆布局。
     */
    public static float[] openOffset(int index, int count, boolean left,
                                     float radius, float inset,
                                     float topAngle, float bottomAngle) {
        float top = clampAngle(topAngle);
        float bottom = clampAngle(bottomAngle);
        float angle;
        if (count <= 1) {
            // 单个图标朝向屏幕内部中线，避免落在悬浮球正上方/正下方。
            angle = left ? 0f : 180f;
        } else {
            float start = left ? -bottom : 180f - top;
            float end = left ? top : 180f + bottom;
            angle = start + (end - start) * index / (count - 1f);
        }
        return toPoint(angle, left, radius, inset);
    }

    /** 收起时图标要移动到的位置（与展开对称）。 */
    public static float[] closeOffset(int index, int count, boolean left, float radius, float inset) {
        return openOffset(index, count, left, radius, inset, 90f, 90f);
    }

    /** 收起目标与当前展开角度一致，保证中断后反向动画不跳位。 */
    public static float[] closeOffset(int index, int count, boolean left,
                                      float radius, float inset,
                                      float topAngle, float bottomAngle) {
        return openOffset(index, count, left, radius, inset, topAngle, bottomAngle);
    }

    /**
     * 根据悬浮球到安全区上下边缘的可用距离（已扣除按钮半高），
     * 计算 0..90 的上下扇形极限角度。距离足够时返回 90/90。
     */
    public static float[] verticalAngles(double topAvailable, double bottomAvailable, double radius) {
        if (!(radius > 0)) return new float[]{90f, 90f};
        float top = (float) Math.toDegrees(Math.asin(clampRatio(topAvailable / radius)));
        float bottom = (float) Math.toDegrees(Math.asin(clampRatio(bottomAvailable / radius)));
        return new float[]{top, bottom};
    }

    /**
     * 在给定张角内等距放置 count 个直径 itemSize 的按钮且至少留出 gap 时，
     * 弧线所需的最小半径。空间受限导致张角变小时，半径会自动增大以保持间距。
     */
    public static float radiusForArc(float angleSpanDegrees, int count,
                                     float itemSize, float gap) {
        if (count <= 1 || !(itemSize > 0f)) return 0f;
        float span = Math.max(0f, Math.min(180f, angleSpanDegrees));
        if (span <= 0f) return Float.POSITIVE_INFINITY;
        double stepRad = Math.toRadians(span / (count - 1f));
        double sinHalfStep = Math.sin(stepRad / 2d);
        if (!(sinHalfStep > 0d)) return Float.POSITIVE_INFINITY;
        return (float) ((itemSize + Math.max(0f, gap)) / (2d * sinHalfStep));
    }

    private static float clampAngle(float angle) {
        if (Float.isNaN(angle)) return 0f;
        return Math.max(0f, Math.min(90f, angle));
    }

    private static double clampRatio(double ratio) {
        if (Double.isNaN(ratio)) return 0d;
        return Math.max(0d, Math.min(1d, ratio));
    }

    /** 相邻两个图标之间的角度差。 */
    static int baseAngle(int count) {
        return count <= 1 ? 0 : 180 / (count - 1);
    }

    private static float[] toPoint(float angle, boolean left, float radius, float inset) {
        double rad = Math.toRadians(angle);
        float[] point = new float[2];
        point[0] = (float) (Math.cos(rad) * radius) + (left ? inset : -inset);
        point[1] = (float) (-Math.sin(rad) * radius);
        return point;
    }
}
