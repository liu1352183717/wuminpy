package com.wumin.wuminpy.apkbuilder;

/**
 * APK 条目对齐规则。
 *
 * Android 要求 {@code .so} 与 {@code .dex} 按页对齐（4K，部分设备/商店要求 16K），
 * {@code resources.arsc} 按 4 字节对齐。这里把"要不要对齐、补多少、extra 字段怎么填"
 * 从 TemplateInflater 里抽出来，便于单元测试。
 */
public final class ZipAlignment {

    /** 页大小：.so / .dex 的对齐粒度。 */
    public static final int PAGE_SIZE = 4096;
    /** resources.arsc 的对齐粒度。 */
    public static final int ARSC_ALIGNMENT = 4;

    private ZipAlignment() {
    }

    /** 该条目需要按多少字节对齐；0 表示不需要。 */
    public static int alignmentFor(String entryName) {
        if (entryName == null) return 0;
        if ("resources.arsc".equals(entryName)) return ARSC_ALIGNMENT;
        if (entryName.endsWith(".so") || entryName.endsWith(".dex")) return PAGE_SIZE;
        return 0;
    }

    /**
     * 为让数据区按 alignment 对齐，本地头里的 extra 字段需要占多少字节。
     *
     * @param dataPosition 不加 extra 时数据区的绝对偏移
     * @return 需要补的字节数；0 表示已对齐。ZIP extra 字段最短 4 字节，
     * 因此算出的余量不足 4 时再加一个对齐周期。
     */
    public static int paddingFor(long dataPosition, int alignment) {
        if (alignment <= 0) return 0;
        int misalign = (int) (dataPosition % alignment);
        if (misalign == 0) return 0;
        int padding = alignment - misalign;
        if (padding < 4) padding += alignment;
        return padding;
    }

    /** 生成一个合法的 ZIP extra 字段（Header ID 0x0000 + 长度 + 填充）。 */
    public static byte[] extraField(int padding) {
        int len = Math.max(padding, 4);
        byte[] extra = new byte[len];
        extra[0] = 0;
        extra[1] = 0;
        int dataLen = len - 4;
        extra[2] = (byte) (dataLen & 0xFF);
        extra[3] = (byte) ((dataLen >> 8) & 0xFF);
        return extra;
    }
}
