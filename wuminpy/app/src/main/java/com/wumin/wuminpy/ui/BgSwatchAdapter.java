package com.wumin.wuminpy.ui;

import java.util.Arrays;
import java.util.List;

import com.wumin.core.ui.accent.BgPreset;
import com.wumin.wuminpy.R;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

/** 「背景」色块：圆角方形预览 + 选中主色外环；和主色圆点共用同一套五列网格。 */
public class BgSwatchAdapter extends RecyclerView.Adapter<BgSwatchAdapter.Holder> {

    private final List<BgPreset> items = Arrays.asList(BgPreset.values());
    private final BgPreset current;
    private final Context paletteContext;
    private final OnPick onPick;

    public BgSwatchAdapter(Context paletteContext, @NonNull BgPreset current, OnPick onPick) {
        this.paletteContext = paletteContext;
        this.current = current;
        this.onPick = onPick;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_accent_swatch, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        BgPreset preset = items.get(position);
        Context ctx = holder.itemView.getContext();
        holder.label.setText(ctx.getString(preset.labelRes()));

        int swatchColor = ContextCompat.getColor(paletteContext, preset.previewColorRes());
        int primary = themeColor(ctx, androidx.appcompat.R.attr.colorPrimary, swatchColor);
        int outlineVariant = themeColor(ctx,
                com.google.android.material.R.attr.colorOutlineVariant, swatchColor);
        int onSurfaceVariant = themeColor(ctx,
                com.google.android.material.R.attr.colorOnSurfaceVariant, swatchColor);
        boolean isSelected = preset == current;
        float density = ctx.getResources().getDisplayMetrics().density;

        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.RECTANGLE);
        dot.setCornerRadius(11f * density);
        dot.setColor(swatchColor);
        dot.setStroke(Math.max(1, Math.round(1f * density)), outlineVariant);
        holder.swatch.setBackground(dot);

        if (isSelected) {
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.RECTANGLE);
            ring.setCornerRadius(16f * density);
            ring.setColor(Color.TRANSPARENT);
            ring.setStroke(Math.max(1, Math.round(2f * density)), primary);
            holder.ring.setBackground(ring);
            holder.ring.setVisibility(View.VISIBLE);
            holder.label.setTextColor(primary);
            holder.label.setTypeface(Typeface.DEFAULT_BOLD);
        } else {
            holder.ring.setVisibility(View.INVISIBLE);
            holder.label.setTextColor(onSurfaceVariant);
            holder.label.setTypeface(Typeface.DEFAULT);
        }
        holder.itemView.setSelected(isSelected);
        holder.itemView.setOnClickListener(v -> onPick.onPick(preset));
    }

    private static int themeColor(Context ctx, int attr, int fallback) {
        TypedValue tv = new TypedValue();
        if (ctx.getTheme().resolveAttribute(attr, tv, true)) {
            return tv.resourceId != 0 ? ContextCompat.getColor(ctx, tv.resourceId) : tv.data;
        }
        return fallback;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final View ring;
        final View swatch;
        final TextView label;

        Holder(@NonNull View itemView) {
            super(itemView);
            ring = itemView.findViewById(R.id.swatch_ring);
            swatch = itemView.findViewById(R.id.swatch);
            label = itemView.findViewById(R.id.label);
        }
    }

    /** 选择回调。 */
    public interface OnPick {
        void onPick(@NonNull BgPreset preset);
    }
}
