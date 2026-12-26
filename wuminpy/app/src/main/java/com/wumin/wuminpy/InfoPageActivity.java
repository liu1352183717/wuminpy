package com.wumin.wuminpy;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.wumin.wuminpy.databinding.ActivityInfoPageBinding;
import com.wumin.wuminpy.util.QqGroup;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.method.LinkMovementMethod;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.text.util.Linkify;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

public class InfoPageActivity extends com.wumin.core.ui.BaseHostActivity {

    public static final String EXTRA_TITLE = "extra_title";
    public static final String EXTRA_CONTENT = "extra_content";

    private static final Pattern QQ_PATTERN = Pattern.compile("QQ[：:]\\s*(\\d{5,12})");

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ActivityInfoPageBinding binding = ActivityInfoPageBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        applyPageChrome();

        String title = getIntent().getStringExtra(EXTRA_TITLE);
        String content = getIntent().getStringExtra(EXTRA_CONTENT);

        ((TextView) findViewById(com.wumin.core.ui.R.id.tv_page_title))
                .setText(title != null ? title : "");
        ((TextView) findViewById(com.wumin.core.ui.R.id.tv_page_subtitle))
                .setText("信息与说明");
        findViewById(com.wumin.core.ui.R.id.btn_page_back).setOnClickListener(v -> finish());

        binding.tvContent.setMovementMethod(LinkMovementMethod.getInstance());
        // 纯 String 不是 Spannable，后面挂 ClickableSpan 会 ClassCastException
        binding.tvContent.setText(new SpannableString(content != null ? content : ""));
        Linkify.addLinks(binding.tvContent, Linkify.WEB_URLS | Linkify.EMAIL_ADDRESSES);
        applyQqLinks(binding.tvContent);
        QqGroup.attachClicks(binding.tvContent, getString(R.string.qq_group_label));
    }

    private void applyQqLinks(TextView textView) {
        Spannable spannable = (Spannable) textView.getText();
        Matcher m = QQ_PATTERN.matcher(spannable);
        while (m.find()) {
            String qq = m.group(1);
            ClickableSpan span = new ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    try {
                        Intent intent = new Intent(Intent.ACTION_VIEW,
                                Uri.parse("mqqapi://card/show_pslcard?src_type=internal&version=1&uin=" + qq));
                        startActivity(intent);
                    } catch (Exception e) {
                        Toast.makeText(InfoPageActivity.this, "请先安装QQ", Toast.LENGTH_SHORT).show();
                    }
                }
            };
            spannable.setSpan(span, m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
