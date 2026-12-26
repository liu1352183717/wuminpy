package com.wumin.wuminpy.ui;

import java.util.Locale;

import com.wumin.wuminpy.R;

/**
 * 文件类型文案、图标、类型色与短徽标。
 *
 * <p>文件夹/项目目录显示彩色线性图标；文件在同一个圆角类型底上显示短徽标
 * （PY / UI / JSON / IMG / ZIP / APK / PDF 等），并用同一类型色绘制填充、描边和徽标。
 * 这样不靠右上角的小圆点也能一眼区分文件与文件夹、Python 与 UI 脚本等不同类型。</p>
 */
public final class FileTypeStyle {

    public static final class Style {
        public final String label;
        public final int iconRes;
        /** 类型色（day/night 各一份）；用于文件行图标/徽标与其容器。 */
        public final int colorRes;
        /** 文件徽标文本（最多 4 个大写字母/符号）；文件夹不使用。 */
        public final String badge;

        Style(String label, int iconRes, int colorRes, String badge) {
            this.label = label;
            this.iconRes = iconRes;
            this.colorRes = colorRes;
            this.badge = badge;
        }
    }

    private FileTypeStyle() {
    }

    private static Style folder(String label, int colorRes) {
        return new Style(label, R.drawable.ic_folder_line, colorRes, "DIR");
    }

    private static Style file(String label, int colorRes, String badge) {
        return new Style(label, R.drawable.ic_file_line, colorRes, badge);
    }

    private static Style code(String label, String badge) {
        return new Style(label, R.drawable.ic_file_code, R.color.dot_code, badge);
    }

    private static String extBadge(String lower) {
        int dot = lower.lastIndexOf('.');
        if (dot < 0 || dot == lower.length() - 1) {
            return "FILE";
        }
        String ext = lower.substring(dot + 1).toUpperCase(Locale.ROOT);
        return ext.length() > 4 ? ext.substring(0, 4) : ext;
    }

    public static Style of(String name, boolean isDirectory) {
        if (isDirectory) {
            return folder("文件夹", R.color.dot_folder);
        }
        if (name == null) {
            return file("文件", R.color.dot_other, "FILE");
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".ui.py")) {
            return new Style("UI 脚本", R.drawable.ic_file_code, R.color.dot_ui, "UI");
        }
        if (lower.endsWith(".py")) {
            return code("Python 脚本", "PY");
        }
        if (lower.endsWith(".md")) {
            return new Style("Markdown 文档", R.drawable.ic_file_text, R.color.dot_doc, "MD");
        }
        if (lower.endsWith(".txt") || lower.endsWith(".log") || lower.endsWith(".rst")) {
            return new Style("文档", R.drawable.ic_file_text, R.color.dot_doc, extBadge(lower));
        }
        if (lower.endsWith(".java") || lower.endsWith(".kt") || lower.endsWith(".c")
                || lower.endsWith(".cpp") || lower.endsWith(".h") || lower.endsWith(".hpp")
                || lower.endsWith(".js") || lower.endsWith(".ts") || lower.endsWith(".html")
                || lower.endsWith(".css") || lower.endsWith(".sh") || lower.endsWith(".bat")
                || lower.endsWith(".sql") || lower.endsWith(".rs") || lower.endsWith(".go")) {
            String badge = extBadge(lower);
            if (lower.endsWith(".html")) badge = "HTML";
            else if (lower.endsWith(".java")) badge = "JAVA";
            return code("代码", badge);
        }
        if (lower.endsWith(".json") || lower.endsWith(".jsonl")) {
            return file("JSON 数据", R.color.dot_data, "JSON");
        }
        if (lower.endsWith(".csv") || lower.endsWith(".tsv")) {
            return file("表格数据", R.color.dot_data, "CSV");
        }
        if (lower.endsWith(".xml") || lower.endsWith(".yml") || lower.endsWith(".yaml")
                || lower.endsWith(".ini") || lower.endsWith(".cfg") || lower.endsWith(".toml")
                || lower.endsWith(".properties") || lower.endsWith(".gradle")
                || lower.endsWith(".conf")) {
            String badge = extBadge(lower);
            if (lower.endsWith(".properties") || lower.endsWith(".gradle")) badge = "CFG";
            else if (lower.endsWith(".yaml")) badge = "YML";
            return file("配置", R.color.dot_data, badge);
        }
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".webp") || lower.endsWith(".gif") || lower.endsWith(".bmp")
                || lower.endsWith(".svg") || lower.endsWith(".ico")) {
            return file("图片", R.color.dot_image, "IMG");
        }
        if (lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".ogg")
                || lower.endsWith(".m4a") || lower.endsWith(".flac") || lower.endsWith(".aac")) {
            return file("音频", R.color.dot_media, "AUD");
        }
        if (lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".avi")
                || lower.endsWith(".mov") || lower.endsWith(".webm") || lower.endsWith(".3gp")) {
            return file("视频", R.color.dot_media, "VID");
        }
        if (lower.endsWith(".zip") || lower.endsWith(".tar") || lower.endsWith(".gz")
                || lower.endsWith(".7z") || lower.endsWith(".rar") || lower.endsWith(".xz")
                || lower.endsWith(".bz2")) {
            return file("压缩包", R.color.dot_archive, "ZIP");
        }
        if (lower.endsWith(".apk")) {
            return file("安装包", R.color.dot_install, "APK");
        }
        if (lower.endsWith(".pdf")) {
            return file("PDF", R.color.dot_pdf, "PDF");
        }
        return file("文件", R.color.dot_other, extBadge(lower));
    }
}
