package com.wumin.wuminpy;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.wumin.wuminpy.databinding.ActivitySponsorBinding;
import com.wumin.wuminpy.util.QqGroup;

import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.method.LinkMovementMethod;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.text.util.Linkify;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

public class SponsorActivity extends com.wumin.core.ui.BaseHostActivity {

    private static final Pattern QQ_PATTERN = Pattern.compile("QQ[：:]\\s*(\\d{5,12})");

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ActivitySponsorBinding binding = ActivitySponsorBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        applyPageChrome();

        ((TextView) findViewById(com.wumin.core.ui.R.id.tv_page_title)).setText("赞助支持");
        ((TextView) findViewById(com.wumin.core.ui.R.id.tv_page_subtitle))
                .setText("感谢支持 WuminPy 的持续开发");
        findViewById(com.wumin.core.ui.R.id.btn_page_back).setOnClickListener(v -> finish());

        binding.ivWechatQr.setOnLongClickListener(v -> {
            saveImageToGallery(R.drawable.sponsor_wechat, "wuminpy_wechat_qr.jpg", "微信赞赏码");
            return true;
        });

        binding.ivAlipayQr.setOnLongClickListener(v -> {
            saveImageToGallery(R.drawable.sponsor_alipay, "wuminpy_alipay_qr.jpg", "支付宝赞赏码");
            return true;
        });

        setupContactLinks(binding.tvContact);
        QqGroup.attachClicks(binding.tvContact, getString(R.string.qq_group_label));
    }

    private void setupContactLinks(TextView textView) {
        textView.setMovementMethod(LinkMovementMethod.getInstance());
        if (!(textView.getText() instanceof Spannable)) {
            textView.setText(new SpannableString(textView.getText()));
        }
        Linkify.addLinks(textView, Linkify.EMAIL_ADDRESSES | Linkify.WEB_URLS);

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
                        Toast.makeText(SponsorActivity.this, "请先安装QQ", Toast.LENGTH_SHORT).show();
                    }
                }
            };
            spannable.setSpan(span, m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private void saveImageToGallery(int drawableId, String fileName, String label) {
        try {
            Bitmap bitmap = BitmapFactory.decodeResource(getResources(), drawableId);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/WuminPy");
                values.put(MediaStore.Images.Media.IS_PENDING, 1);

                Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri != null) {
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        if (out != null) {
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out);
                        }
                    }
                    values.clear();
                    values.put(MediaStore.Images.Media.IS_PENDING, 0);
                    getContentResolver().update(uri, values, null, null);
                }
                Toast.makeText(this, label + " 已保存到相册 → Pictures/WuminPy/" + fileName, Toast.LENGTH_LONG).show();
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "WuminPy");
                if (!dir.exists()) dir.mkdirs();
                File file = new File(dir, fileName);
                try (FileOutputStream out = new FileOutputStream(file)) {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out);
                }
                MediaStore.Images.Media.insertImage(getContentResolver(), file.getAbsolutePath(), fileName, null);
                Toast.makeText(this, label + " 已保存到 " + file.getAbsolutePath(), Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "保存失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
