package com.wumin.merminal.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/**
 * 按键 → 终端字节序列的映射。
 *
 * 这是终端能用的前提：方向键/功能键发错序列，vim 里就动不了；
 * 字母键发错会打不出字；Ctrl 组合发错会触发误操作。
 *
 * 常量来自 android.view.KeyEvent，都是编译期 static final int，
 * 在 JVM 单元测试里可直接用（只有方法调用才是 stub）。
 */
public class KeyHandlerTest {

    private static final String ESC = "\033";

    /** 无修饰、非应用光标模式、非应用小键盘（默认场景）。 */
    private static String plain(int keyCode) {
        return KeyHandler.getCode(keyCode, 0, false, false);
    }

    // ---------- 方向键：两种光标模式 ----------

    @Test
    public void arrowKeysNormalMode() {
        assertEquals(ESC + "[A", plain(android.view.KeyEvent.KEYCODE_DPAD_UP));
        assertEquals(ESC + "[B", plain(android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        assertEquals(ESC + "[C", plain(android.view.KeyEvent.KEYCODE_DPAD_RIGHT));
        assertEquals(ESC + "[D", plain(android.view.KeyEvent.KEYCODE_DPAD_LEFT));
    }

    @Test
    public void arrowKeysApplicationCursorMode() {
        // 应用光标模式（vim/less 会切换）用 SS3 序列而非 CSI
        String up = KeyHandler.getCode(android.view.KeyEvent.KEYCODE_DPAD_UP, 0, true, false);
        assertEquals(ESC + "OA", up);
        String left = KeyHandler.getCode(android.view.KeyEvent.KEYCODE_DPAD_LEFT, 0, true, false);
        assertEquals(ESC + "OD", left);
    }

    // ---------- 功能键 ----------

    @Test
    public void functionKeys() {
        assertEquals(ESC + "OP", plain(android.view.KeyEvent.KEYCODE_F1));
        assertEquals(ESC + "OQ", plain(android.view.KeyEvent.KEYCODE_F2));
        assertEquals(ESC + "OR", plain(android.view.KeyEvent.KEYCODE_F3));
        assertEquals(ESC + "OS", plain(android.view.KeyEvent.KEYCODE_F4));
    }

    @Test
    public void pagingKeys() {
        assertEquals(ESC + "[5~", plain(android.view.KeyEvent.KEYCODE_PAGE_UP));
        assertEquals(ESC + "[6~", plain(android.view.KeyEvent.KEYCODE_PAGE_DOWN));
    }

    // ---------- 回车 / 中键 ----------

    @Test
    public void enterSendsCarriageReturn() {
        assertEquals("\r", plain(android.view.KeyEvent.KEYCODE_ENTER));
    }

    @Test
    public void altEnterPrefixesEscape() {
        String r = KeyHandler.getCode(android.view.KeyEvent.KEYCODE_ENTER, KeyHandler.KEYMOD_ALT, false, false);
        assertEquals(ESC + "\r", r);
    }

    @Test
    public void dpadCenterSendsCarriageReturn() {
        assertEquals("\r", plain(android.view.KeyEvent.KEYCODE_DPAD_CENTER));
    }

    // ---------- Tab / 退格 ----------

    @Test
    public void tabAndShiftTab() {
        assertEquals("\t", plain(android.view.KeyEvent.KEYCODE_TAB));
        String backTab = KeyHandler.getCode(android.view.KeyEvent.KEYCODE_TAB, KeyHandler.KEYMOD_SHIFT, false, false);
        assertEquals(ESC + "[Z", backTab);
    }

    @Test
    public void deleteSendsDelOrBackspace() {
        assertEquals("\u007F", plain(android.view.KeyEvent.KEYCODE_DEL));
        String ctrlDel = KeyHandler.getCode(android.view.KeyEvent.KEYCODE_DEL, KeyHandler.KEYMOD_CTRL, false, false);
        assertEquals("\u0008", ctrlDel);
    }

    // ---------- 关键语义：返回 null = 交给普通输入处理 ----------

    @Test
    public void letterKeysDeferToNormalInput() {
        // 返回 null 表示不上报转义序列，交给输入法/组合字符那条路径。
        // 若这里改成返回字符，会破坏输入法与死键组合。
        assertNull(plain(android.view.KeyEvent.KEYCODE_A));
        assertNull(plain(android.view.KeyEvent.KEYCODE_Z));
        assertNull(plain(android.view.KeyEvent.KEYCODE_1));
    }

    @Test
    public void spaceDefersUnlessCtrlHeld() {
        assertNull("普通空格交给输入处理", plain(android.view.KeyEvent.KEYCODE_SPACE));
        String ctrlSpace = KeyHandler.getCode(android.view.KeyEvent.KEYCODE_SPACE, KeyHandler.KEYMOD_CTRL, false, false);
        assertEquals("\0", ctrlSpace);
    }

    // ---------- 小键盘：应用模式切换 ----------

    @Test
    public void numpadDigitsSwitchWithKeypadMode() {
        assertEquals("5", plain(android.view.KeyEvent.KEYCODE_NUMPAD_5));
        String app = KeyHandler.getCode(android.view.KeyEvent.KEYCODE_NUMPAD_5, 0, false, true);
        assertEquals(ESC + "Ou", app);
    }
}
