package com.wumin.core.ai;

import android.view.View;

public class ChatMessage {

    public static final int TYPE_USER = 0;
    public static final int TYPE_AI = 1;
    public static final int TYPE_SYSTEM = 2;
    public static final int TYPE_IMAGE = 3;
    public static final int TYPE_CODE = 4;
    public static final int TYPE_ERROR = 5;

    private final int type;
    private String content;
    private final long timestamp;
    private String extra;
    private String tag;
    private View customView;

    public ChatMessage(int type, String content) {
        this.type = type;
        this.content = content != null ? content : "";
        this.timestamp = System.currentTimeMillis();
        this.extra = null;
    }

    public ChatMessage(int type, String content, String extra) {
        this.type = type;
        this.content = content != null ? content : "";
        this.timestamp = System.currentTimeMillis();
        this.extra = extra;
    }

    public ChatMessage(String role, String content) {
        if ("user".equalsIgnoreCase(role)) {
            this.type = TYPE_USER;
        } else {
            this.type = TYPE_AI;
        }
        this.content = content != null ? content : "";
        this.timestamp = System.currentTimeMillis();
        this.extra = null;
    }

    public int getType() { return type; }
    public String getContent() { return content; }
    public long getTimestamp() { return timestamp; }
    public boolean isUser() { return type == TYPE_USER; }
    public String getExtra() { return extra; }

    public void setContent(String content) { this.content = content; }
    public void setExtra(String extra) { this.extra = extra; }
    public void appendContent(String chunk) { this.content += chunk; }

    public String getTag() { return tag; }
    public void setTag(String tag) { this.tag = tag; }

    public View getCustomView() { return customView; }
    public void setCustomView(View view) { this.customView = view; }
}
