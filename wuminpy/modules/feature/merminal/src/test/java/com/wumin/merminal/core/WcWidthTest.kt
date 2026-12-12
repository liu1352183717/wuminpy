package com.wumin.merminal.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 字符显示宽度计算。
 *
 * 终端里「一个字符占几列」全靠它：算错会导致中文错位、emoji 撕裂、
 * 光标对不齐。三类结果都要覆盖：
 *   0 = 零宽（组合字符、控制字符、零宽空格）
 *   1 = 普通（拉丁字母、ASCII 标点）
 *   2 = 宽字符（CJK、全角、多数 emoji）
 *
 * 全部是纯函数，不依 Android 运行时。
 */
class WcWidthTest {

    // ---------- 普通宽度 = 1 ----------

    @Test
    fun asciiLettersAreOneColumn() {
        assertEquals(1, WcWidth.width('a'.code))
        assertEquals(1, WcWidth.width('Z'.code))
    }

    @Test
    fun asciiPunctuationIsOneColumn() {
        assertEquals(1, WcWidth.width(' '.code))
        assertEquals(1, WcWidth.width('~'.code))
        assertEquals(1, WcWidth.width('@'.code))
    }

    // ---------- 宽字符 = 2 ----------

    @Test
    fun cjkIsTwoColumns() {
        assertEquals(2, WcWidth.width('中'.code))
        assertEquals(2, WcWidth.width('日'.code))
        assertEquals(2, WcWidth.width('한'.code))
    }

    @Test
    fun fullWidthFormsAreTwoColumns() {
        // 全角字母（U+FF21 = Ａ）
        assertEquals(2, WcWidth.width(0xFF21))
        // 全角逗号
        assertEquals(2, WcWidth.width(0xFF0C))
    }

    @Test
    fun emojiIsTwoColumns() {
        // 😀 U+1F600
        assertEquals(2, WcWidth.width(0x1F600))
    }

    // ---------- 零宽 = 0 ----------

    @Test
    fun nulAndControlCharsAreZero() {
        assertEquals(0, WcWidth.width(0))
        assertEquals(0, WcWidth.width(0x1B))   // ESC
        assertEquals(0, WcWidth.width(0x7F))   // DEL
        assertEquals(0, WcWidth.width(0x07))   // BEL
    }

    @Test
    fun combiningMarksAreZero() {
        // U+0300 组合用抑音符：叠在前一个字符上，不占列
        assertEquals(0, WcWidth.width(0x0300))
        assertEquals(0, WcWidth.width(0x036F))
    }

    @Test
    fun zeroWidthSpacesAreZero() {
        assertEquals(0, WcWidth.width(0x200B))  // zero width space
        assertEquals(0, WcWidth.width(0x200D))  // zero width joiner
    }

    // ---------- 代理对（emoji 走 CharArray 版本）----------

    @Test
    fun surrogatePairEmojiUsesTwoColumns() {
        // 😀 = U+1F600，Java 里是两个 char
        val chars = String(Character.toChars(0x1F600)).toCharArray()
        assertEquals(2, chars.size)
        assertEquals(2, WcWidth.width(chars, 0))
    }

    @Test
    fun surrogatePairCjkExtensionUsesTwoColumns() {
        // U+20000 中日韩扩展 B 区，同样是代理对
        val chars = String(Character.toChars(0x20000)).toCharArray()
        assertEquals(2, WcWidth.width(chars, 0))
    }

    @Test
    fun asciiViaCharArrayMatchesCodePointVersion() {
        val chars = "x".toCharArray()
        assertEquals(1, WcWidth.width(chars, 0))
    }
}
