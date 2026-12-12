package com.wumin.wuminpy.ui;

import java.util.Arrays;
import java.util.List;

import com.wumin.core.ui.accent.BgPreset;
import com.wumin.wuminpy.R;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

/** 背景预设列表：色块 + 名称 + 选中勾。 */
public class BgSwatchAdapter extends RecyclerView.Adapter<BgSwatchAdapter.Holder> {

    private final List<BgPreset> items = Arrays.asList(BgPreset.values());
    private final BgPreset current;
    private final OnPick onPick;

    public BgSwatchAdapter(@NonNull BgPreset current, OnPick onPick) {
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
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(ContextCompat.getColor(ctx, preset.previewColorRes()));
        holder.swatch.setBackground(dot);
        holder.check.setVisibility(preset == current ? View.VISIBLE : View.INVISIBLE);
        holder.itemView.setOnClickListener(v -> onPick.onPick(preset));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final View swatch;
        final TextView label;
        final View check;

        Holder(@NonNull View itemView) {
            super(itemView);
            swatch = itemView.findViewById(R.id.swatch);
            label = itemView.findViewById(R.id.label);
            check = itemView.findViewById(R.id.check);
        }
    }

    /** 选择回调。 */
    public interface OnPick {
        void onPick(@NonNull BgPreset preset);
    }
}
