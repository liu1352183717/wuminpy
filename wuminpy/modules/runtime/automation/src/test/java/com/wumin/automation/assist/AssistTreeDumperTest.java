package com.wumin.automation.assist;

import android.text.InputType;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Assist 树密码字段识别：默认脱敏只针对密码变体，普通文本/数字/邮箱不能误伤。 */
public class AssistTreeDumperTest {

    @Test
    public void passwordVariantsAreMarkedSensitive() {
        assertTrue(AssistTreeDumper.isPassword(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD));
        assertTrue(AssistTreeDumper.isPassword(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD));
        assertTrue(AssistTreeDumper.isPassword(
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD));
    }

    @Test
    public void ordinaryInputsAreNotRedacted() {
        assertFalse(AssistTreeDumper.isPassword(0));
        assertFalse(AssistTreeDumper.isPassword(InputType.TYPE_CLASS_TEXT));
        assertFalse(AssistTreeDumper.isPassword(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS));
        assertFalse(AssistTreeDumper.isPassword(InputType.TYPE_CLASS_NUMBER));
        assertFalse(AssistTreeDumper.isPassword(InputType.TYPE_CLASS_PHONE));
    }
}
