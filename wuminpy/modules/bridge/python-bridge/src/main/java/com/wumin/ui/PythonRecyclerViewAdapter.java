package com.wumin.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

public class PythonRecyclerViewAdapter
        extends RecyclerView.Adapter<PythonRecyclerViewAdapter.Holder> {

    private final PythonRecyclerViewBridge bridge;
    private int itemCount;

    public PythonRecyclerViewAdapter(PythonRecyclerViewBridge bridge) {
        this.bridge = bridge;
        setHasStableIds(false);
    }

    public void setItemCount(int itemCount) {
        this.itemCount = Math.max(itemCount, 0);
        notifyDataSetChanged();
    }

    public void notifyItemsInserted(int start, int count) {
        itemCount += Math.max(count, 0);
        if (count > 0) {
            notifyItemRangeInserted(start, count);
        }
    }

    public void notifyItemsRemoved(int start, int count) {
        int safeCount = Math.min(Math.max(count, 0), itemCount - start);
        if (safeCount <= 0) {
            return;
        }
        itemCount -= safeCount;
        notifyItemRangeRemoved(start, safeCount);
    }

    @Override
    public int getItemCount() {
        return itemCount;
    }

    @Override
    public int getItemViewType(int position) {
        return 0;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        Context context = parent.getContext();
        FrameLayout container = new FrameLayout(context);
        container.setLayoutParams(new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        return new Holder(container);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        View next = bridge.bindItemView(holder.content, position);
        if (next != holder.content) {
            holder.container.removeAllViews();
            if (next != null) {
                holder.container.addView(next);
            }
            holder.content = next;
        }
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        // 不要复用 Holder 对象：复用会把仍挂着的 itemView 交回 RecyclerView，
        // 触发 "ViewHolder views must not be attached when created"。
        holder.container.removeAllViews();
        holder.content = null;
    }

    static class Holder extends RecyclerView.ViewHolder {
        final FrameLayout container;
        View content;

        Holder(FrameLayout container) {
            super(container);
            this.container = container;
        }
    }
}
