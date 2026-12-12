package com.wumin.wuminpy.ui;

import org.junit.Test;

import com.wumin.wuminpy.R;

import static org.junit.Assert.assertEquals;

/** 文件列表图标：形状 + 右上角类型点按扩展名映射，同时锁住文案与边界。 */
public class FileTypeStyleTest {

    @Test
    public void directoryUsesLineFolderIconAndFolderDot() {
        FileTypeStyle.Style style = FileTypeStyle.of("auto", true);
        assertEquals(R.drawable.ic_folder_line, style.iconRes);
        assertEquals(R.color.dot_folder, style.dotColorRes);
        assertEquals("文件夹", style.label);
    }

    @Test
    public void uiScriptIsCodeWithUiLabel() {
        FileTypeStyle.Style style = FileTypeStyle.of("perf_target.ui.py", false);
        assertEquals(R.drawable.ic_file_code, style.iconRes);
        assertEquals(R.color.dot_ui, style.dotColorRes);
        assertEquals("UI 脚本", style.label);
    }

    @Test
    public void plainPythonIsCodeIconWithScriptLabel() {
        FileTypeStyle.Style style = FileTypeStyle.of("_sweep.py", false);
        assertEquals(R.drawable.ic_file_code, style.iconRes);
        assertEquals(R.color.dot_code, style.dotColorRes);
        assertEquals("Python 脚本", style.label);
    }

    @Test
    public void markdownIsTextIconWithDocDot() {
        FileTypeStyle.Style style = FileTypeStyle.of("README.md", false);
        assertEquals(R.drawable.ic_file_text, style.iconRes);
        assertEquals(R.color.dot_doc, style.dotColorRes);
        assertEquals("文档", style.label);
    }

    @Test
    public void uppercaseExtensionStillMatchesText() {
        assertEquals(R.drawable.ic_file_text, FileTypeStyle.of("README.MD", false).iconRes);
    }

    @Test
    public void jsonUsesDataDot() {
        FileTypeStyle.Style style = FileTypeStyle.of("adapt_test.json", false);
        assertEquals(R.drawable.ic_file_line, style.iconRes);
        assertEquals(R.color.dot_data, style.dotColorRes);
        assertEquals("JSON 数据", style.label);
    }

    @Test
    public void imageUsesImageDot() {
        FileTypeStyle.Style style = FileTypeStyle.of("cover.jpg", false);
        assertEquals(R.drawable.ic_file_line, style.iconRes);
        assertEquals(R.color.dot_image, style.dotColorRes);
        assertEquals("图片", style.label);
    }

    @Test
    public void apkUsesOtherDot() {
        assertEquals(R.color.dot_other, FileTypeStyle.of("app-debug.apk", false).dotColorRes);
    }

    @Test
    public void unknownExtensionFallsBackToOtherDot() {
        FileTypeStyle.Style style = FileTypeStyle.of("Makefile", false);
        assertEquals(R.drawable.ic_file_line, style.iconRes);
        assertEquals(R.color.dot_other, style.dotColorRes);
    }

    @Test
    public void nullNameFallsBackInsteadOfCrashing() {
        FileTypeStyle.Style style = FileTypeStyle.of(null, false);
        assertEquals(R.drawable.ic_file_line, style.iconRes);
        assertEquals(R.color.dot_other, style.dotColorRes);
        assertEquals("文件", style.label);
    }
}
