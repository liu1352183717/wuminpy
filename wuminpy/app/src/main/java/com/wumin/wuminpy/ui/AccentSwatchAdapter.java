package com.wumin.wuminpy.ui;

import java.util.List;

import com.wumin.core.ui.accent.AccentPreset;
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

/** 「配色」卡的圆形主色色块：五列网格；选中时主色外环 + 主色加粗名称。 */
public class AccentSwatchAdapter extends RecyclerView.Adapter<AccentSwatchAdapter.Holder> {

    public interface OnPick {
        void onPick(@NonNull AccentPreset preset);
    }

    private final List<AccentPreset> presets;
    private final AccentPreset selected;
    private final Context paletteContext;
    private final OnPick onPick;

    /**
     * @param paletteContext 已按「正在编辑日间还是夜间」配好深浅的资源上下文，
     *                       用来取该档真正的预览色（日间列表在夜间模式下也显示日间色）。
     */
    public AccentSwatchAdapter(Context paletteContext, List<AccentPreset> presets,
                               AccentPreset selected, OnPick onPick) {
        this.paletteContext = paletteContext;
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

        int swatchColor = ContextCompat.getColor(paletteContext, preset.previewColorRes());
        int primary = themeColor(ctx, androidx.appcompat.R.attr.colorPrimary, swatchColor);
        int onSurfaceVariant = themeColor(ctx,
                com.google.android.material.R.attr.colorOnSurfaceVariant, swatchColor);
        boolean isSelected = preset == selected;
        float density = ctx.getResources().getDisplayMetrics().density;

        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(swatchColor);
        holder.swatch.setBackground(dot);

        if (isSelected) {
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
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
        return presets.size();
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
}
