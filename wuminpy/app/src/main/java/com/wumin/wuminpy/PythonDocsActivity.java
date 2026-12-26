package com.wumin.wuminpy;

import com.wumin.wuminpy.databinding.ActivityPythonDocsBinding;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.view.Window;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.TextView;

public class PythonDocsActivity extends com.wumin.core.ui.BaseHostActivity {

    private static final String DOC_URL = "file:///android_asset/docs/python_docs.html";

    private ActivityPythonDocsBinding binding;
    private WebView webView;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (getSupportActionBar() != null) {
            getSupportActionBar().hide();
        }
        binding = ActivityPythonDocsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        applyPageChrome();

        ((TextView) findViewById(com.wumin.core.ui.R.id.tv_page_title)).setText("Python 文档");
        ((TextView) findViewById(com.wumin.core.ui.R.id.tv_page_subtitle))
                .setText("Python 语言与标准库参考");
        findViewById(com.wumin.core.ui.R.id.btn_page_back).setOnClickListener(v -> finish());

        webView = binding.webView;
        webView.setWebViewClient(new WebViewClient());

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(false);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);

        webView.loadUrl(DOC_URL);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        binding = null;
        super.onDestroy();
    }
}
