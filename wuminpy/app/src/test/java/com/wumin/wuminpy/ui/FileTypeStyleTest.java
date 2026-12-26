package com.wumin.wuminpy.ui;

import org.junit.Test;

import com.wumin.wuminpy.R;

import static org.junit.Assert.assertEquals;

/** 文件列表图标：类型色 + 文件短徽标按扩展名映射，同时锁住文案与边界。 */
public class FileTypeStyleTest {

    @Test
    public void directoryUsesLineFolderIconAndFolderColor() {
        FileTypeStyle.Style style = FileTypeStyle.of("auto", true);
        assertEquals(R.drawable.ic_folder_line, style.iconRes);
        assertEquals(R.color.dot_folder, style.colorRes);
        assertEquals("文件夹", style.label);
    }

    @Test
    public void uiScriptIsCodeWithUiLabel() {
        FileTypeStyle.Style style = FileTypeStyle.of("perf_target.ui.py", false);
        assertEquals(R.drawable.ic_file_code, style.iconRes);
        assertEquals(R.color.dot_ui, style.colorRes);
        assertEquals("UI 脚本", style.label);
        assertEquals("UI", style.badge);
    }

    @Test
    public void plainPythonIsCodeIconWithScriptLabel() {
        FileTypeStyle.Style style = FileTypeStyle.of("_sweep.py", false);
        assertEquals(R.drawable.ic_file_code, style.iconRes);
        assertEquals(R.color.dot_code, style.colorRes);
        assertEquals("Python 脚本", style.label);
        assertEquals("PY", style.badge);
    }

    @Test
    public void markdownIsTextIconWithDocDot() {
        FileTypeStyle.Style style = FileTypeStyle.of("README.md", false);
        assertEquals(R.drawable.ic_file_text, style.iconRes);
        assertEquals(R.color.dot_doc, style.colorRes);
        assertEquals("Markdown 文档", style.label);
        assertEquals("MD", style.badge);
    }

    @Test
    public void uppercaseExtensionStillMatchesText() {
        assertEquals(R.drawable.ic_file_text, FileTypeStyle.of("README.MD", false).iconRes);
    }

    @Test
    public void jsonUsesDataDot() {
        FileTypeStyle.Style style = FileTypeStyle.of("adapt_test.json", false);
        assertEquals(R.drawable.ic_file_line, style.iconRes);
        assertEquals(R.color.dot_data, style.colorRes);
        assertEquals("JSON 数据", style.label);
        assertEquals("JSON", style.badge);
    }

    @Test
    public void imageUsesImageDot() {
        FileTypeStyle.Style style = FileTypeStyle.of("cover.jpg", false);
        assertEquals(R.drawable.ic_file_line, style.iconRes);
        assertEquals(R.color.dot_image, style.colorRes);
        assertEquals("图片", style.label);
        assertEquals("IMG", style.badge);
    }

    @Test
    public void apkUsesInstallColorAndBadge() {
        FileTypeStyle.Style style = FileTypeStyle.of("app-debug.apk", false);
        assertEquals(R.color.dot_install, style.colorRes);
        assertEquals("APK", style.badge);
    }

    @Test
    public void unknownExtensionFallsBackToOtherColor() {
        FileTypeStyle.Style style = FileTypeStyle.of("Makefile", false);
        assertEquals(R.drawable.ic_file_line, style.iconRes);
        assertEquals(R.color.dot_other, style.colorRes);
        assertEquals("FILE", style.badge);
    }

    @Test
    public void nullNameFallsBackInsteadOfCrashing() {
        FileTypeStyle.Style style = FileTypeStyle.of(null, false);
        assertEquals(R.drawable.ic_file_line, style.iconRes);
        assertEquals(R.color.dot_other, style.colorRes);
        assertEquals("FILE", style.badge);
        assertEquals("文件", style.label);
    }

    @Test
    public void mediaArchiveAndPdfUseOwnBadges() {
        assertEquals("AUD", FileTypeStyle.of("voice.ogg", false).badge);
        assertEquals(R.color.dot_media, FileTypeStyle.of("voice.ogg", false).colorRes);
        assertEquals("VID", FileTypeStyle.of("demo.mp4", false).badge);
        assertEquals("ZIP", FileTypeStyle.of("bundle.tar.gz", false).badge);
        assertEquals(R.color.dot_archive, FileTypeStyle.of("bundle.zip", false).colorRes);
        assertEquals("PDF", FileTypeStyle.of("manual.pdf", false).badge);
        assertEquals(R.color.dot_pdf, FileTypeStyle.of("manual.pdf", false).colorRes);
    }
}
