package com.wumin.ui;

import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import android.view.Display;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.lang.ref.WeakReference;

public class PythonRecyclerViewAdapter
        extends RecyclerView.Adapter<PythonRecyclerViewAdapter.Holder> {

    private final PythonRecyclerViewBridge bridge;
    private int itemCount;
    private int nextHolderId;
    private boolean retainInputs;
    private WeakReference<EditText> lastEditor = new WeakReference<>(null);
    private WeakReference<View> fallbackFocus = new WeakReference<>(null);
    private long focusVersion;

    public PythonRecyclerViewAdapter(PythonRecyclerViewBridge bridge) {
        this.bridge = bridge;
        setHasStableIds(false);
    }

    private int initialBatch;
    private boolean autoBatch;
    private float rowCostMs = -1f;
    private int bindSamples;
    private int pendingTotal;
    private RecyclerView list;
    private final Runnable grow = this::growViewport;
    private final View.OnLayoutChangeListener afterLayout = (v, l, t, r, b, ol, ot, or, ob) -> {
        v.removeCallbacks(grow);
        v.postOnAnimation(grow);
    };

    /** Configure the list in one bridge call, including its first-layout policy. */
    public RecyclerView createList(Context context, int spans, boolean vertical,
                                   boolean retain, int batch) {
        retainInputs = retain;
        autoBatch = batch < 0;
        initialBatch = autoBatch ? 1 : batch;
        RecyclerView view = new RecyclerView(context);
        view.setLayoutManager(spans > 0 ? new GridLayoutManager(context, spans)
                : new LinearLayoutManager(context, vertical ? RecyclerView.VERTICAL
                        : RecyclerView.HORIZONTAL, false));
        if (initialBatch > 0) {
            // Insert animations would hide rows and delay layout by an extra frame.
            view.setItemAnimator(null);
            list = view;
        } else {
            view.setHasFixedSize(true);
        }
        view.setAdapter(this);
        view.setItemViewCacheSize(retain ? 2 : 40);
        view.getRecycledViewPool().setMaxRecycledViews(0, 40);
        return view;
    }

    private void growViewport() {
        if (pendingTotal == 0) return;
        if (list.canScrollVertically(1) || list.canScrollHorizontally(1)
                || pendingTotal - itemCount <= initialBatch) {
            finishInitialBatch();
        } else {
            appendVisible(initialBatch);
        }
    }

    private float frameBudgetMs() {
        float hz = 60f;
        try {
            Display display = list != null ? list.getDisplay() : null;
            if (display != null) hz = display.getRefreshRate();
        } catch (Exception ignored) {
        }
        if (hz <= 65f) return 8f;
        if (hz <= 95f) return 5f;
        return 3f;
    }

    private void appendVisible(int count) {
        int start = itemCount;
        itemCount += count;
        notifyItemRangeInserted(start, count);
    }

    private void cancelBatch() {
        if (pendingTotal == 0) return;
        pendingTotal = 0;
        list.removeOnLayoutChangeListener(afterLayout);
        list.removeCallbacks(grow);
    }

    public void finishInitialBatch() {
        if (pendingTotal == 0) return;
        int remaining = pendingTotal - itemCount;
        cancelBatch();
        appendVisible(remaining);
    }

    @Override public void onDetachedFromRecyclerView(@NonNull RecyclerView view) {
        if (pendingTotal != 0) {
            itemCount = pendingTotal;
            cancelBatch();
        }
        list = null;
        initialBatch = 0;
        super.onDetachedFromRecyclerView(view);
    }

    /** Detached state must never own a View, Editable, span or Context. */
    public static final class InputDraft {
        final String text, error;
        final int start, end, inputType;
        final long focus;

        InputDraft(EditText view, long focus) {
            text = view.getText().toString();
            CharSequence message = view.getError();
            error = message == null ? null : message.toString();
            start = view.getSelectionStart();
            end = view.getSelectionEnd();
            inputType = view.getInputType();
            this.focus = focus;
        }
    }

    public InputDraft captureInput(EditText view, String initial) {
        boolean focused = lastEditor.get() == view;
        if (!focused && view.getError() == null && initial.contentEquals(view.getText())
                && view.getSelectionStart() <= 0 && view.getSelectionEnd() <= 0) return null;
        return new InputDraft(view, focused ? focusVersion : -1);
    }

    public void restoreInput(EditText view, InputDraft draft, boolean allowText) {
        if (draft.inputType != view.getInputType()) return;
        if (!draft.text.contentEquals(view.getText())) {
            if (!allowText) return;
            view.setText(draft.text);
        }
        int length = view.length();
        if (draft.start >= 0 && draft.end >= 0) {
            view.setSelection(Math.min(draft.start, length), Math.min(draft.end, length));
        }
        if (draft.error != null && view.getError() == null) view.setError(draft.error);
        if (draft.focus == focusVersion) lastEditor = new WeakReference<>(view);
    }

    private final class FormContainer extends FrameLayout {
        FormContainer(Context context) { super(context); }

        @Override public void requestChildFocus(View child, View focused) {
            if (focused instanceof EditText && lastEditor.get() != focused) {
                focusVersion++;
                lastEditor = new WeakReference<>((EditText) focused);
                fallbackFocus.clear();
            }
            super.requestChildFocus(child, focused);
        }

        @Override protected void onDetachedFromWindow() {
            EditText editor = lastEditor.get();
            if (editor != null && containsEditor(editor)) {
                // Android can move focus to a header button when it removes
                // the editor. Remember only that automatic fallback.
                View root = getRootView();
                long version = focusVersion;
                root.post(() -> {
                    if (version != focusVersion) return;
                    View fallback = root.findFocus();
                    if (fallback != null && !fallback.onCheckIsTextEditor()) {
                        fallbackFocus = new WeakReference<>(fallback);
                    }
                });
            }
            super.onDetachedFromWindow();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            EditText editor = lastEditor.get();
            if (editor == null || !containsEditor(editor)) return;
            // Wait for layout. Never scroll to a prefetched row or steal focus
            // from a different editor the user selected while this one was away.
            post(() -> {
                if (editor != lastEditor.get() || !isAttachedToWindow() || !containsEditor(editor)
                        || !editor.getGlobalVisibleRect(new Rect())) return;
                View focus = getRootView().findFocus();
                if (focus == null || focus == getParent() || focus == this || focus == fallbackFocus.get()) {
                    int start = editor.getSelectionStart(), end = editor.getSelectionEnd();
                    if (editor.requestFocus() && start >= 0 && end >= 0) {
                        editor.setSelection(Math.min(start, editor.length()), Math.min(end, editor.length()));
                    }
                }
            });
        }

        private boolean containsEditor(View view) {
            while (view.getParent() instanceof View) {
                if (view.getParent() == this) return true;
                view = (View) view.getParent();
            }
            return false;
        }
    }

    public void setItemCount(int itemCount) {
        cancelBatch();
        this.itemCount = Math.max(itemCount, 0);
        notifyDataSetChanged();
    }

    public void notifyItemsInserted(int start, int count) {
        if (itemCount == 0 && start == 0 && initialBatch > 0 && count > initialBatch) {
            pendingTotal = count;
            list.addOnLayoutChangeListener(afterLayout);
            appendVisible(initialBatch);
            return;
        }
        if (pendingTotal > 0) {
            setItemCount(pendingTotal + count);
            return;
        }
        itemCount += Math.max(count, 0);
        if (count > 0) {
            notifyItemRangeInserted(start, count);
        }
    }

    public void notifyItemsRemoved(int start, int count) {
        if (pendingTotal > 0) {
            setItemCount(pendingTotal - count);
            return;
        }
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
        FrameLayout container = retainInputs ? new FormContainer(context) : new FrameLayout(context);
        container.setLayoutParams(new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        return new Holder(container, ++nextHolderId);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        long bindStart = autoBatch ? System.nanoTime() : 0L;
        View next = bridge.bindItemView(holder.id, position);
        if (autoBatch) {
            float elapsedMs = (System.nanoTime() - bindStart) / 1_000_000f;
            // 第一次 bind 含 EditText 等类加载（实测 ~21ms），是一次性冷成本。
            // 把它喂进 EMA 会把之后十几批都压成 1 行 —— 首屏铺满从 ~450ms 拖到 ~680ms。
            // 冷样本只计数、不入均值；第二个样本起才参与。
            if (bindSamples > 0) {
                rowCostMs = rowCostMs < 0f ? elapsedMs : rowCostMs * 0.7f + elapsedMs * 0.3f;
                float budget = frameBudgetMs();
                int target = (int) Math.ceil(budget * 0.9f / Math.max(rowCostMs, 0.05f));
                initialBatch = Math.max(1, Math.min(64, target));
            }
            bindSamples++;
        }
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
        holder.container.removeAllViews();
        if (holder.content != null) {
            holder.content = null;
            bridge.recycleItemView(holder.id);
        }
    }

    static class Holder extends RecyclerView.ViewHolder {
        final FrameLayout container;
        final int id;
        View content;

        Holder(FrameLayout container, int id) {
            super(container);
            this.container = container;
            this.id = id;
        }
    }
}
