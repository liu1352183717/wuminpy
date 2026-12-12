package com.wumin.ai;

import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Foldable tool execution panel for AI chat.
 * Features: JSON syntax highlighting, copy buttons, smooth expand animation,
 * color-coded left accent strip, execution duration display.
 */
public class ToolCallView extends LinearLayout {

    private final TextView tvIcon, tvName, tvStatus, tvDuration, tvExpandIcon;
    private final View toolColorStrip;
    private final LinearLayout detailPanel;
    private final LinearLayout paramsSection, resultSection;
    private final TextView tvParams, tvResult;
    private final TextView btnCopyParams, btnCopyResult;
    private final TextView btnCopyHeader;
    private final Context themedContext;
    private boolean expanded = false;
    private String mParamsText = "";
    private String mResultText = "";

    public ToolCallView(Context context) {
        super(context);
        themedContext = createMaterialContext(context);
        LayoutInflater.from(themedContext).inflate(R.layout.ai_item_tool_call, this, true);

        tvIcon = findViewById(R.id.tool_icon);
        tvName = findViewById(R.id.tool_name);
        tvStatus = findViewById(R.id.tool_status);
        tvDuration = findViewById(R.id.tool_duration);
        tvExpandIcon = findViewById(R.id.tool_expand_icon);
        toolColorStrip = findViewById(R.id.tool_color_strip);
        btnCopyHeader = findViewById(R.id.tool_copy_btn);
        detailPanel = findViewById(R.id.tool_detail);
        paramsSection = findViewById(R.id.tool_params_section);
        resultSection = findViewById(R.id.tool_result_section);
        tvParams = findViewById(R.id.tool_params);
        tvResult = findViewById(R.id.tool_result);
        btnCopyParams = findViewById(R.id.tool_params_copy);
        btnCopyResult = findViewById(R.id.tool_result_copy);

        View header = findViewById(R.id.tool_header);
        header.setOnClickListener(v -> toggleExpand());

        // Copy button click listeners
        btnCopyParams.setOnClickListener(v -> copyToClipboard(mParamsText, "参数"));
        btnCopyResult.setOnClickListener(v -> copyToClipboard(mResultText, "结果"));
        btnCopyHeader.setOnClickListener(v -> {
            String headerText = "工具: " + tvName.getText() + "\n" +
                    (mParamsText.isEmpty() ? "" : "参数:\n" + mParamsText + "\n") +
                    (mResultText.isEmpty() ? "" : "结果:\n" + mResultText);
            copyToClipboard(headerText, "工具详情");
        });
    }

    public void setTool(String name, String icon) {
        tvIcon.setText(icon);
        tvName.setText(name);
        // Color the accent strip based on tool type
        toolColorStrip.setBackgroundColor(getToolColor(name));
    }

    /** Returns the current status text, or null if not yet set. */
    public String getCurrentStatus() {
        if (tvStatus.getVisibility() == VISIBLE) {
            CharSequence cs = tvStatus.getText();
            return cs != null ? cs.toString() : null;
        }
        return null;
    }

    public void setStatus(String status) {
        tvStatus.setVisibility(VISIBLE);
        tvStatus.setText(status);

        if (status.contains("完成") || status.contains("成功")) {
            tvStatus.setTextColor(themeColor("colorTertiary", 0xFF2E7D32));
            tvExpandIcon.setText("▼");
        } else if (status.contains("失败") || status.contains("错误")) {
            tvStatus.setTextColor(themeColor("colorError", 0xFFC62828));
            tvExpandIcon.setText("▼");
        } else {
            tvStatus.setTextColor(themeColor("colorOnSurfaceVariant", 0xFF7B8FA8));
        }
    }

    public void setDuration(String duration) {
        if (duration != null && !duration.isEmpty()) {
            tvDuration.setVisibility(VISIBLE);
            tvDuration.setText("⏱ " + duration);
        }
    }

    public void setParams(String jsonParams) {
        if (jsonParams != null && !jsonParams.isEmpty() && !"{}".equals(jsonParams) && !"[]".equals(jsonParams)) {
            mParamsText = jsonParams;
            String formatted = formatJson(jsonParams);
            tvParams.setText(getSyntaxHighlightedJson(formatted));
            paramsSection.setVisibility(VISIBLE);
            btnCopyParams.setVisibility(VISIBLE);
            btnCopyHeader.setVisibility(VISIBLE);
        }
    }

    public void setResult(String result) {
        if (result != null && !result.isEmpty()) {
            mResultText = result;
            String display = result.length() > 2000 ? result.substring(0, 2000) + "\n... (已截断)" : result;
            tvResult.setText(display);
            resultSection.setVisibility(VISIBLE);
            btnCopyResult.setVisibility(VISIBLE);
            btnCopyHeader.setVisibility(VISIBLE);
        }
    }


    private void toggleExpand() {
        expanded = !expanded;

        // Smooth expand/collapse animation
        if (expanded) {
            detailPanel.setVisibility(VISIBLE);
            tvExpandIcon.setText("▲");
            tvExpandIcon.setTextColor(themeColor("colorPrimary", 0xFF4A90D9));
        } else {
            tvExpandIcon.setText("▼");
            tvExpandIcon.setTextColor(themeColor("colorOnSurfaceVariant", 0xFFA0B0C0));
            // Animate height to 0, then set GONE
            animateCollapse(detailPanel);
        }
    }

    private void animateCollapse(final View view) {
        final int initialHeight = view.getMeasuredHeight();
        if (initialHeight <= 0) {
            view.setVisibility(GONE);
            return;
        }

        ValueAnimator animator = ValueAnimator.ofInt(initialHeight, 0);
        animator.setDuration(200);
        animator.addUpdateListener(animation -> {
            int value = (Integer) animation.getAnimatedValue();
            view.getLayoutParams().height = value;
            view.requestLayout();
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                view.setVisibility(GONE);
                view.getLayoutParams().height = LinearLayout.LayoutParams.WRAP_CONTENT;
            }
        });
        animator.start();
    }

    private String formatJson(String json) {
        try {
            if (json.trim().startsWith("{")) {
                org.json.JSONObject obj = new org.json.JSONObject(json);
                return obj.toString(2);
            } else if (json.trim().startsWith("[")) {
                org.json.JSONArray arr = new org.json.JSONArray(json);
                return arr.toString(2);
            }
            return json;
        } catch (Exception e) {
            return json;
        }
    }

    /** Syntax-highlight JSON using colored spans. */
    private SpannableString getSyntaxHighlightedJson(String text) {
        SpannableString spannable = new SpannableString(text);

        // Simple JSON syntax highlighting
        int len = text.length();
        boolean inString = false;
        int stringStart = -1;
        int keyStart = -1;
        boolean inKey = false;

        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);

            if (c == '"' && (i == 0 || text.charAt(i - 1) != '\\')) {
                if (!inString) {
                    inString = true;
                    stringStart = i;
                } else {
                    // String ended - determine if it's a key or value
                    String content = text.substring(stringStart + 1, i);
                    boolean isKey = false;
                    // Look ahead for ':'
                    for (int j = i + 1; j < len; j++) {
                        char after = text.charAt(j);
                        if (after == ':') { isKey = true; break; }
                        if (after != ' ' && after != '\n' && after != '\t') break;
                    }
                    if (isKey) {
                        spannable.setSpan(new ForegroundColorSpan(0xFF89B4FA),
                                stringStart, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        spannable.setSpan(new StyleSpan(Typeface.BOLD),
                                stringStart, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    } else {
                        spannable.setSpan(new ForegroundColorSpan(0xFFA6E3A1),
                                stringStart, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                    inString = false;
                }
            } else if (!inString) {
                // Numbers - yellow
                if ((c >= '0' && c <= '9') || c == '-' || c == '.') {
                    int numStart = i;
                    while (i < len && ((text.charAt(i) >= '0' && text.charAt(i) <= '9') ||
                            text.charAt(i) == '.' || text.charAt(i) == 'e' || text.charAt(i) == 'E' ||
                            text.charAt(i) == '-' || text.charAt(i) == '+')) {
                        i++;
                    }
                    spannable.setSpan(new ForegroundColorSpan(0xFFF9E2AF),
                            numStart, i, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i--;
                }
                // Booleans and null
                else if (c == 't' || c == 'f' || c == 'n') {
                    String sub = len - i >= 4 ? text.substring(i, Math.min(i + 5, len)) : "";
                    if (sub.startsWith("true") || sub.startsWith("false") ||
                            sub.startsWith("null")) {
                        int end = i + (sub.startsWith("true") ? 4 : sub.startsWith("false") ? 5 : 4);
                        spannable.setSpan(new ForegroundColorSpan(0xFFCBA6F7),
                                i, Math.min(end, len), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        i = Math.min(end, len) - 1;
                    }
                }
            }
        }

        // Gray for braces, brackets, colons, commas
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c == '{' || c == '}' || c == '[' || c == ']' || c == ':' || c == ',') {
                if (!isInString(text, i)) {
                    spannable.setSpan(new ForegroundColorSpan(0xFF6C7086),
                            i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }

        return spannable;
    }

    private boolean isInString(String text, int pos) {
        boolean inStr = false;
        for (int i = 0; i < pos; i++) {
            if (text.charAt(i) == '"' && (i == 0 || text.charAt(i - 1) != '\\')) {
                inStr = !inStr;
            }
        }
        return inStr;
    }

    private void copyToClipboard(String text, String label) {
        Context ctx = getContext();
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("tool_" + label, text));
            Toast.makeText(ctx.getApplicationContext(),
                    "已复制" + label, Toast.LENGTH_SHORT).show();
        }
    }

    /** Map tool name to accent color. */
    private int getToolColor(String name) {
        if (name == null) return 0xFF4A90D9;
        if (name.startsWith("git")) return 0xFFE65100;
        if (name.startsWith("shell") || name.startsWith("exec")) return 0xFF6A1B9A;
        if (name.contains("file") || name.contains("edit") || name.contains("write")) return 0xFF2E7D32;
        if (name.contains("search") || name.contains("grep") || name.contains("find")) return 0xFF1565C0;
        if (name.contains("script") || name.contains("run")) return 0xFFC62828;
        if (name.contains("web")) return 0xFF00838F;
        if (name.contains("python") || name.contains("eval")) return 0xFFF9A825;
        return 0xFF4A90D9;
    }

    private int themeColor(String attrName, int fallback) {
        int attr = getResources().getIdentifier(attrName, "attr", getContext().getPackageName());
        if (attr == 0) return fallback;
        TypedValue value = new TypedValue();
        return themedContext.getTheme().resolveAttribute(attr, value, true) ? value.data : fallback;
    }

    private Context createMaterialContext(Context context) {
        return com.wumin.core.ui.ThemedContext.wrap(context);
    }

    /** Get the appropriate emoji icon for a tool name. */
    public static String iconFor(String name) {
        if (name == null) return "🔧";
        if (name.startsWith("git")) return "📦";
        if (name.contains("file") || name.contains("edit") || name.contains("write")) return "📝";
        if (name.contains("search") || name.contains("grep") || name.contains("find")) return "🔍";
        if (name.startsWith("shell") || name.startsWith("exec") || name.contains("command")) return "⚡";
        if (name.contains("script") || name.contains("run")) return "🚀";
        if (name.contains("log")) return "📋";
        if (name.contains("eval") || name.contains("python")) return "🐍";
        if (name.contains("screenshot") || name.contains("screen")) return "📲";
        if (name.contains("click") || name.contains("swipe")) return "👆";
        if (name.contains("web")) return "🌐";
        if (name.contains("create")) return "📫";
        return "🔧";
    }
}
