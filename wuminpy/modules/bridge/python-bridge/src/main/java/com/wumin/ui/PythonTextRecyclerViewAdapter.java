package com.wumin.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

public class PythonTextRecyclerViewAdapter
        extends RecyclerView.Adapter<PythonTextRecyclerViewAdapter.Holder> {

    private final List<String> titles = new ArrayList<>();
    private final List<String> subtitles = new ArrayList<>();

    public void setItems(List<String> newTitles, List<String> newSubtitles) {
        titles.clear();
        subtitles.clear();
        if (newTitles != null) {
            titles.addAll(newTitles);
        }
        if (newSubtitles != null) {
            subtitles.addAll(newSubtitles);
        }
        notifyDataSetChanged();
    }

    @Override
    public int getItemCount() {
        return titles.size();
    }

    @Override
    public int getItemViewType(int position) {
        return 0;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        Context context = parent.getContext();
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(context, 16);
        card.setPadding(padding, dp(context, 14), padding, dp(context, 14));

        GradientDrawable background = new GradientDrawable();
        background.setColor(themeColor(context, "colorSurface", Color.WHITE));
        background.setCornerRadius(dp(context, 12));
        background.setStroke(dp(context, 1), themeColor(context, "colorOutline", 0x16000000));
        card.setBackground(background);
        card.setElevation(dp(context, 1));

        TextView title = new TextView(context);
        title.setTextColor(themeColor(context, "colorOnSurfaceVariant", 0xFF17324D));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        card.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        TextView subtitle = new TextView(context);
        subtitle.setTextColor(themeColor(context, "colorOnSurfaceVariant", 0xFF607181));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        subtitle.setPadding(0, dp(context, 4), 0, 0);
        card.addView(subtitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        params.setMargins(dp(context, 12), dp(context, 5), dp(context, 12), dp(context, 5));
        card.setLayoutParams(params);
        return new Holder(card, title, subtitle);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        holder.title.setText(titles.get(position));
        String subtitle = position < subtitles.size() ? subtitles.get(position) : null;
        if (subtitle == null || subtitle.isEmpty()) {
            holder.subtitle.setVisibility(View.GONE);
        } else {
            holder.subtitle.setVisibility(View.VISIBLE);
            holder.subtitle.setText(subtitle);
        }
    }

    /** 主题属性优先，解析失败才用调用方给的字面量兜底。 */
    private static int themeColor(Context context, String attr, int fallback) {
        if (context == null) return fallback;
        android.util.TypedValue tv = new android.util.TypedValue();
        int resId = context.getResources().getIdentifier(attr, "attr", context.getPackageName());
        if (resId == 0 || !context.getTheme().resolveAttribute(resId, tv, true)) return fallback;
        if (tv.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT
                && tv.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) {
            return tv.data;
        }
        try {
            return androidx.core.content.ContextCompat.getColor(context, tv.resourceId);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView subtitle;

        Holder(LinearLayout itemView, TextView title, TextView subtitle) {
            super(itemView);
            this.title = title;
            this.subtitle = subtitle;
        }
    }
}
