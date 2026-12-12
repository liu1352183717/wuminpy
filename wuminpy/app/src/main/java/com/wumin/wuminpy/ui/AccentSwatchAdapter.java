package com.wumin.wuminpy.ui;

import java.util.List;

import com.wumin.core.ui.accent.AccentPreset;
import com.wumin.wuminpy.R;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

/** 每档一条：圆形预览 + 名称 + 勾选。选中行粉色高亮。 */
public class AccentSwatchAdapter extends RecyclerView.Adapter<AccentSwatchAdapter.Holder> {

    public interface OnPick {
        void onPick(@NonNull AccentPreset preset);
    }

    private final List<AccentPreset> presets;
    private final AccentPreset selected;
    private final OnPick onPick;

    public AccentSwatchAdapter(List<AccentPreset> presets, AccentPreset selected, OnPick onPick) {
        this.presets = presets;
        this.selected = selected;
        this.onPick = onPick;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_accent_swatch, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        AccentPreset preset = presets.get(position);
        Context ctx = holder.itemView.getContext();
        holder.label.setText(ctx.getString(preset.labelRes()));

        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(ContextCompat.getColor(ctx, preset.previewColorRes()));
        holder.swatch.setBackground(dot);

        boolean isSelected = preset == selected;
        holder.check.setVisibility(isSelected ? View.VISIBLE : View.GONE);

        GradientDrawable rowBg = new GradientDrawable();
        rowBg.setCornerRadius(12 * ctx.getResources().getDisplayMetrics().density);
        if (isSelected) {
            // 主色取主题属性，取不到就退回该档自己的预览色——不再写死任何色值。
            int primary = resolveColor(ctx, androidx.appcompat.R.attr.colorPrimary,
                    ContextCompat.getColor(ctx, preset.previewColorRes()));
            // 选中行底色：主色压到 20% 不透明度，避免再引入一笔半透明色值。
            rowBg.setColor(ColorUtils.setAlphaComponent(primary, 51));
            holder.label.setTextColor(primary);
            holder.label.setTypeface(Typeface.DEFAULT_BOLD);
        } else {
            rowBg.setColor(Color.TRANSPARENT);
            int onSurface = resolveColor(ctx,
                    com.google.android.material.R.attr.colorOnSurface, Color.TRANSPARENT);
            if (onSurface != Color.TRANSPARENT) {
                holder.label.setTextColor(onSurface);
            }
            holder.label.setTypeface(Typeface.DEFAULT);
        }
        holder.itemView.setBackground(rowBg);

        holder.itemView.setOnClickListener(v -> onPick.onPick(preset));
    }

    private static int resolveColor(Context ctx, int attr, int fallback) {
        TypedValue tv = new TypedValue();
        if (ctx.getTheme().resolveAttribute(attr, tv, true)) {
            return tv.resourceId != 0 ? ContextCompat.getColor(ctx, tv.resourceId) : tv.data;
        }
        return fallback;
    }

    @Override
    public int getItemCount() {
        return presets.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final View swatch;
        final TextView label;
        final TextView check;

        Holder(@NonNull View itemView) {
            super(itemView);
            swatch = itemView.findViewById(R.id.swatch);
            label = itemView.findViewById(R.id.label);
            check = itemView.findViewById(R.id.check);
        }
    }
}
