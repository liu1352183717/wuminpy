package com.wumin.wuminpy.ui;

import java.util.List;

import com.google.android.material.card.MaterialCardView;
import com.wumin.core.effect.EffectRegistry;
import com.wumin.core.effect.EffectSpec;
import com.wumin.wuminpy.R;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 「界面效果」三张卡片。效果列表来自 {@link EffectRegistry#all()}，和旧侧边栏一样
 * 由注册表驱动：以后新增效果只要进注册表，这里自动多一张卡片。
 */
public class EffectOptionAdapter extends RecyclerView.Adapter<EffectOptionAdapter.Holder> {

    public interface OnPick {
        void onPick(int slot);
    }

    private final List<EffectSpec> effects = EffectRegistry.all();
    private final OnPick onPick;

    public EffectOptionAdapter(OnPick onPick) {
        this.onPick = onPick;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_effect_option, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        EffectSpec spec = effects.get(position);
        Context ctx = holder.itemView.getContext();
        holder.label.setText(spec.label);
        holder.preview.setEffectId(spec.id);

        int primary = themeColor(ctx, androidx.appcompat.R.attr.colorPrimary);
        int outlineVariant = themeColor(ctx,
                com.google.android.material.R.attr.colorOutlineVariant);
        int onSurfaceVariant = themeColor(ctx,
                com.google.android.material.R.attr.colorOnSurfaceVariant);
        boolean isSelected = position == EffectRegistry.currentIndex();
        float density = ctx.getResources().getDisplayMetrics().density;

        holder.card.setStrokeColor(isSelected ? primary : outlineVariant);
        holder.card.setStrokeWidth(Math.max(1, Math.round((isSelected ? 2f : 1f) * density)));
        if (isSelected) {
            holder.label.setTextColor(primary);
            holder.label.setTypeface(Typeface.DEFAULT_BOLD);
        } else {
            holder.label.setTextColor(onSurfaceVariant);
            holder.label.setTypeface(Typeface.DEFAULT);
        }
        holder.itemView.setSelected(isSelected);
        holder.itemView.setOnClickListener(v -> onPick.onPick(position));
    }

    private static int themeColor(Context ctx, int attr) {
        TypedValue tv = new TypedValue();
        if (ctx.getTheme().resolveAttribute(attr, tv, true)) {
            return tv.resourceId != 0 ? ContextCompat.getColor(ctx, tv.resourceId) : tv.data;
        }
        return 0;
    }

    @Override
    public int getItemCount() {
        return effects.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final MaterialCardView card;
        final EffectPreviewView preview;
        final TextView label;

        Holder(@NonNull View itemView) {
            super(itemView);
            card = itemView.findViewById(R.id.effect_card);
            preview = itemView.findViewById(R.id.effect_preview);
            label = itemView.findViewById(R.id.effect_label);
        }
    }
}
