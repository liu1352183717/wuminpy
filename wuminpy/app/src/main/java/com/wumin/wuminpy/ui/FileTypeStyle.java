package com.wumin.wuminpy.ui;

import java.util.Locale;

import com.wumin.wuminpy.R;

/**
 * 文件类型文案、线性图标与类型点颜色：图标本身统一线性、统一跟随主题 accent，
 * 类型靠「形状 + 容器右上角一个小色点」区分，不再给整块底色。
 */
public final class FileTypeStyle {

    public static final class Style {
        public final String label;
        public final int iconRes;
        /** 容器右上角类型点颜色（day/night 各有一份）。 */
        public final int dotColorRes;

        Style(String label, int iconRes, int dotColorRes) {
            this.label = label;
            this.iconRes = iconRes;
            this.dotColorRes = dotColorRes;
        }
    }

    private FileTypeStyle() {
    }

    private static Style plain(String label, int dotColorRes) {
        return new Style(label, R.drawable.ic_file_line, dotColorRes);
    }

    private static Style code(String label) {
        return new Style(label, R.drawable.ic_file_code, R.color.dot_code);
    }

    private static Style text(String label) {
        return new Style(label, R.drawable.ic_file_text, R.color.dot_doc);
    }

    private static Style data(String label) {
        return plain(label, R.color.dot_data);
    }

    private static Style other(String label) {
        return plain(label, R.color.dot_other);
    }

    public static Style of(String name, boolean isDirectory) {
        if (isDirectory) {
            return new Style("文件夹", R.drawable.ic_folder_line, R.color.dot_folder);
        }
        if (name == null) {
            return plain("文件", R.color.dot_other);
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".ui.py")) {
            // UI 脚本用红点，与 Python 脚本（蓝点）区分。
            return new Style("UI 脚本", R.drawable.ic_file_code, R.color.dot_ui);
        }
        if (lower.endsWith(".py")) {
            return code("Python 脚本");
        }
        if (lower.endsWith(".md") || lower.endsWith(".txt") || lower.endsWith(".log")
                || lower.endsWith(".rst")) {
            return text("文档");
        }
        if (lower.endsWith(".java") || lower.endsWith(".kt") || lower.endsWith(".c")
                || lower.endsWith(".cpp") || lower.endsWith(".h") || lower.endsWith(".hpp")
                || lower.endsWith(".js") || lower.endsWith(".ts") || lower.endsWith(".html")
                || lower.endsWith(".css") || lower.endsWith(".sh") || lower.endsWith(".bat")
                || lower.endsWith(".sql") || lower.endsWith(".rs") || lower.endsWith(".go")) {
            return code("代码");
        }
        if (lower.endsWith(".json") || lower.endsWith(".jsonl")) {
            return data("JSON 数据");
        }
        if (lower.endsWith(".csv") || lower.endsWith(".tsv")) {
            return data("表格数据");
        }
        if (lower.endsWith(".xml") || lower.endsWith(".yml") || lower.endsWith(".yaml")
                || lower.endsWith(".ini") || lower.endsWith(".cfg") || lower.endsWith(".toml")
                || lower.endsWith(".properties") || lower.endsWith(".gradle")
                || lower.endsWith(".conf")) {
            return data("配置");
        }
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".webp") || lower.endsWith(".gif") || lower.endsWith(".bmp")
                || lower.endsWith(".svg") || lower.endsWith(".ico")) {
            return plain("图片", R.color.dot_image);
        }
        if (lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".ogg")
                || lower.endsWith(".m4a") || lower.endsWith(".flac") || lower.endsWith(".aac")) {
            return other("音频");
        }
        if (lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".avi")
                || lower.endsWith(".mov") || lower.endsWith(".webm") || lower.endsWith(".3gp")) {
            return other("视频");
        }
        if (lower.endsWith(".zip") || lower.endsWith(".tar") || lower.endsWith(".gz")
                || lower.endsWith(".7z") || lower.endsWith(".rar") || lower.endsWith(".xz")
                || lower.endsWith(".bz2")) {
            return other("压缩包");
        }
        if (lower.endsWith(".apk")) {
            return other("安装包");
        }
        if (lower.endsWith(".pdf")) {
            return other("PDF");
        }
        return other("文件");
    }
}
