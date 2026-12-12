package com.wumin.ai;

import android.content.Context;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;
import com.wumin.core.ai.ChatMessage;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class ChatAdapter extends RecyclerView.Adapter<ChatAdapter.ChatViewHolder> {

    private static final int TYPE_CUSTOM_VIEW = 100;
    private final List<ChatMessage> messages;
    private static final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", Locale.CHINA);
    private static final SimpleDateFormat fullTimeFormat = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);

    public ChatAdapter(List<ChatMessage> messages) {
        this.messages = messages;
    }

    @Override
    public int getItemViewType(int position) {
        int type = messages.get(position).getType();
        if (type == ChatMessage.TYPE_SYSTEM && messages.get(position).getCustomView() != null) {
            return TYPE_CUSTOM_VIEW;
        }
        return type;
    }

    @NonNull
    @Override
    public ChatViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());

        if (viewType == ChatMessage.TYPE_USER) {
            return new ChatViewHolder(inflater.inflate(R.layout.ai_item_chat_user, parent, false),
                    true, false, false);
        } else if (viewType == ChatMessage.TYPE_SYSTEM) {
            return new ChatViewHolder(inflater.inflate(R.layout.ai_item_chat_system, parent, false),
                    false, true, false);
        } else if (viewType == TYPE_CUSTOM_VIEW) {
            return new ChatViewHolder(inflater.inflate(R.layout.ai_item_chat_custom, parent, false),
                    false, false, true);
        } else {
            return new ChatViewHolder(inflater.inflate(R.layout.ai_item_chat_ai, parent, false),
                    false, false, false);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull ChatViewHolder holder, int position) {
        ChatMessage msg = messages.get(position);
        if (msg.getCustomView() != null) {
            holder.bindCustomView(msg.getCustomView());
        } else {
            holder.bind(msg);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull ChatViewHolder holder, int position, @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && payloads.contains("content")) {
            holder.updateContent(messages.get(position).getContent());
            return;
        }
        super.onBindViewHolder(holder, position, payloads);
    }

    @Override
    public int getItemCount() {
        return messages.size();
    }

    static class ChatViewHolder extends RecyclerView.ViewHolder {
        private final MaterialCardView cardView;
        private final TextView tvContent;
        private final TextView tvTime;
        private final View avatarGroup;
        private final ViewGroup customContainer;
        private final boolean isUser, isSystem, isSystemWithCustomView;

        public ChatViewHolder(@NonNull View itemView, boolean isUser, boolean isSystem,
                              boolean isSystemWithCustomView) {
            super(itemView);
            this.isUser = isUser;
            this.isSystem = isSystem;
            this.isSystemWithCustomView = isSystemWithCustomView;
            cardView = itemView.findViewById(R.id.card_message);
            tvContent = itemView.findViewById(R.id.tv_message_content);
            tvTime = itemView.findViewById(R.id.tv_message_time);
            customContainer = itemView.findViewById(R.id.custom_container);

            // Try to find avatar group (only in AI layout)
            View avatar = itemView.findViewById(com.wumin.ai.R.id.avatar_group);
            avatarGroup = avatar;

            if (tvContent != null) {
                tvContent.setTextIsSelectable(false);
                tvContent.setFocusable(false);
            }

            if (cardView != null) {
                cardView.setOnLongClickListener(v -> {
                    showCopyDialog(v.getContext(), tvContent != null ?
                            tvContent.getText().toString() : "");
                    return true;
                });
            }
        }

        private void showCopyDialog(Context context, String text) {
            Context dialogContext = context;
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                android.hardware.display.DisplayManager dm =
                        (android.hardware.display.DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
                if (dm != null) {
                    android.view.Display display = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
                    if (display != null) {
                        dialogContext = context.createDisplayContext(display).createWindowContext(
                                android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
                    }
                }
            }

            Context viewContext = com.wumin.core.ui.ThemedContext.wrap(
                    context.getApplicationContext());

            android.widget.EditText editText = new android.widget.EditText(viewContext);
            editText.setText(text);
            editText.setTextIsSelectable(true);
            editText.setKeyListener(null);
            editText.setBackgroundResource(android.R.color.transparent);
            editText.setTextColor(resolveThemeColor(context, "colorOnSurface", 0xFF333333));
            editText.setTextSize(14f);
            editText.setPadding(40, 40, 40, 40);

            android.widget.ScrollView scrollView = new android.widget.ScrollView(viewContext);
            scrollView.addView(editText);

            android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(dialogContext)
                    .setTitle("📝 阅读与复制")
                    .setView(scrollView)
                    .setPositiveButton("一键复制全文", (d, w) -> {
                        Context appCtx = com.wumin.core.AppContext.get();
                        if (appCtx == null) appCtx = context.getApplicationContext();
                        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                appCtx.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("AI Message", text));
                        }
                    })
                    .setNegativeButton("关闭", null)
                    .create();

            if (dialog.getWindow() != null) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    dialog.getWindow().setType(android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                } else {
                    dialog.getWindow().setType(android.view.WindowManager.LayoutParams.TYPE_SYSTEM_ALERT);
                }
            }
            dialog.show();
        }

        public void bind(ChatMessage message) {
            if (tvContent != null) {
                tvContent.setText(message.getContent());
            }

            if (isSystem) {
                // System message: light gray, small, centered (layout handles it)
                if (tvContent != null) {
                    tvContent.setTextColor(resolveThemeColor(tvContent.getContext(), "colorOnSurfaceVariant", 0xFF8B9CB5));
                    tvContent.setTextSize(11f);
                }
            } else if (isSystemWithCustomView) {
                // System message in AI layout (for tool panels): hide avatar, transparent card
                if (avatarGroup != null) avatarGroup.setVisibility(View.GONE);
                if (tvTime != null) tvTime.setText("");
                if (cardView != null) {
                    cardView.setCardBackgroundColor(0x00000000);
                    cardView.setCardElevation(0);
                }
            } else {
                // Normal AI or User message: let XML handle colors, just set time
                if (tvTime != null) {
                    tvTime.setText(timeFormat.format(new Date(message.getTimestamp())));
                }
            }
        }

        public void updateContent(String newContent) {
            if (tvContent != null) tvContent.setText(newContent);
        }

        private int resolveThemeColor(Context context, String attrName, int fallback) {
            int attr = context.getResources().getIdentifier(attrName, "attr", context.getPackageName());
            if (attr == 0) return fallback;
            TypedValue value = new TypedValue();
            return context.getTheme().resolveAttribute(attr, value, true) ? value.data : fallback;
        }

        /** Bind a custom view (e.g., ToolCallView) instead of plain text. */
        public void bindCustomView(View customView) {
            if (avatarGroup != null) avatarGroup.setVisibility(View.GONE);
            ViewGroup container = customContainer != null ? customContainer : cardView;
            if (container != null) {
                container.removeAllViews();
                if (customView.getParent() instanceof ViewGroup) {
                    ((ViewGroup) customView.getParent()).removeView(customView);
                }
                container.addView(customView);
            }
            if (cardView != null) {
                cardView.setCardBackgroundColor(0x00000000);
                cardView.setCardElevation(0);
            }
            if (tvTime != null) tvTime.setText("");
        }
    }
}
