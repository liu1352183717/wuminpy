package com.wumin.wuminpy.util;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.text.Spannable;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.net.Uri;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 打开 Wumin.Py 用户群（QQ 群 674341803）。
 *
 * <p>优先用 QQ 的 group card scheme——它只依赖群号，永久有效；分享链接里的
 * authKey 有时效，只作为浏览器兜底。
 */
public final class QqGroup {

    /** QQ 群号（与分享链接里的 groupCode 一致）。 */
    public static final String GROUP_UIN = "674341803";

    /** 群分享链接（authKey 会过期，仅作兜底）。 */
    private static final String SHARE_URL =
            "https://qun.qq.com/universal-share/share?ac=1"
                    + "&authKey=i5n1p%2FlZk37ZdGkawBbMrrs62gJKt%2FbHNeoGnwczLdc%2BVE%2BHDYBERyFfW%2Beq0g09"
                    + "&busi_data=eyJncm91cENvZGUiOiI2NzQzNDE4MDMiLCJ0b2tlbiI6Im90R0plVHQwS3RoNW01N0M3UmxKdkEzaUh2QzRyYVp1ZU1ZRXNFR2MrYTlqTUx2UFpOUi8wYmlpbEZmQkZVaE8iLCJ1aW4iOiIxMzUyMTgzNzE3In0%3D"
                    + "&svctype=4&tempid=h5_group_info";

    private QqGroup() {
    }

    /** 依次尝试 QQ 群卡片、分享链接、浏览器，全部失败才提示安装 QQ。 */
    public static void open(Context context) {
        Context app = context.getApplicationContext();
        String[] candidates = {
                "mqqapi://card/show_pslcard?src_type=internal&version=1&uin=" + GROUP_UIN
                        + "&card_type=group",
                SHARE_URL,
        };
        for (String raw : candidates) {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(raw));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                app.startActivity(intent);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // 换下一种方式
            }
        }
        Toast.makeText(app, "未找到 QQ，请先安装 QQ 后重试", Toast.LENGTH_SHORT).show();
    }

    /**
     * 把 TextView 里出现的 {@code label} 变成可点区域，点开 QQ 群。
     *
     * <p>调用前该 TextView 必须是 Spannable（{@code setText(CharSequence)} 即可），
     * 且已设置 {@code LinkMovementMethod}。
     */
    public static void attachClicks(final TextView view, String label) {
        CharSequence text = view.getText();
        if (!(text instanceof Spannable) || label.isEmpty()) {
            return;
        }
        Spannable spannable = (Spannable) text;
        int from = 0;
        while (true) {
            int start = spannable.toString().indexOf(label, from);
            if (start < 0) {
                return;
            }
            final Context context = view.getContext();
            spannable.setSpan(new ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    open(context);
                }
            }, start, start + label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            from = start + label.length();
        }
    }
}
