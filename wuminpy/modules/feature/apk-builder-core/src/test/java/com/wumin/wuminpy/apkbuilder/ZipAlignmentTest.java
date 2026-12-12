package com.wumin.wuminpy.apkbuilder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** APK 条目对齐规则的回归测试。 */
public class ZipAlignmentTest {

    @Test
    public void soAndDexUsePageAlignment() {
        assertEquals(4096, ZipAlignment.alignmentFor("lib/arm64-v8a/libwuminpy.so"));
        assertEquals(4096, ZipAlignment.alignmentFor("classes.dex"));
        assertEquals(4096, ZipAlignment.alignmentFor("classes12.dex"));
    }

    @Test
    public void resourcesArscUsesFourBytes() {
        assertEquals(4, ZipAlignment.alignmentFor("resources.arsc"));
    }

    @Test
    public void otherEntriesAreNotAligned() {
        assertEquals(0, ZipAlignment.alignmentFor("res/layout/main.xml"));
        assertEquals(0, ZipAlignment.alignmentFor("assets/script/main.py"));
        assertEquals(0, ZipAlignment.alignmentFor(null));
    }

    @Test
    public void alreadyAlignedNeedsNoPadding() {
        assertEquals(0, ZipAlignment.paddingFor(4096, 4096));
        assertEquals(0, ZipAlignment.paddingFor(8192, 4096));
        assertEquals(0, ZipAlignment.paddingFor(40, 4));
    }

    @Test
    public void paddingFillsToNextBoundary() {
        assertEquals(4095, ZipAlignment.paddingFor(4097, 4096));
        assertEquals(6, ZipAlignment.paddingFor(2, 4)); // 余 2 字节，补 2 不足 extra 头，实际补 6
    }

    @Test
    public void tinyPaddingBumpsByWholeAlignment() {
        // 余 3 字节时补 1 不够 extra 头（最小 4 字节），要多加一个周期
        assertEquals(4099, ZipAlignment.paddingFor(4093, 4096));
    }

    @Test
    public void extraFieldIsAtLeastFourBytesAndSelfDescribing() {
        byte[] four = ZipAlignment.extraField(2);
        assertEquals(4, four.length);
        assertEquals(0, four[0]);
        assertEquals(0, four[1]);
        assertEquals(0, four[2]);
        assertEquals(0, four[3]);

        byte[] eight = ZipAlignment.extraField(8);
        assertEquals(8, eight.length);
        assertEquals(4, eight[2]);
        assertEquals(0, eight[3]);
    }

    @Test
    public void extraFieldSizeKeepsDataAligned() {
        for (int pos = 0; pos < 20000; pos += 137) {
            for (String name : new String[]{"resources.arsc", "a.so", "classes.dex"}) {
                int alignment = ZipAlignment.alignmentFor(name);
                int padding = ZipAlignment.paddingFor(pos, alignment);
                int used = padding == 0 ? 0 : ZipAlignment.extraField(padding).length;
                assertEquals("pos=" + pos + " name=" + name, 0, (pos + used) % alignment);
            }
        }
    }
}
