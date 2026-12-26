package com.wumin.wuminpy.ui.scriptengine;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.color.MaterialColors;
import com.wumin.core.ServiceRegistry;
import com.wumin.core.ScriptRuntime;
import com.wumin.core.plugin.IPluginManager;
import com.wumin.core.script.ScriptInfo;
import com.wumin.wuminpy.R;

import java.util.ArrayList;
import java.util.List;

public class ScriptengineFragment extends Fragment {

    private RecyclerView recyclerView;
    private SwipeRefreshLayout swipeRefresh;
    private ScriptListAdapter adapter;
    private ScriptRuntime scriptRuntime;

    // Stats views
    private TextView tvScriptCount;
    private TextView tvPluginCount;
    private TextView tvPoolSlots;
    private TextView tvEngineStatus;
    private LinearLayout emptyView;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_scriptengine, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        swipeRefresh = view.findViewById(R.id.swipeRefreshLayout);
        recyclerView = view.findViewById(R.id.recyclerview_transform);
        emptyView = view.findViewById(R.id.empty_view);

        // Stats
        tvScriptCount = view.findViewById(R.id.tv_script_count);
        tvPluginCount = view.findViewById(R.id.tv_plugin_count);
        tvPoolSlots = view.findViewById(R.id.tv_pool_slots);
        tvEngineStatus = view.findViewById(R.id.tv_engine_status);
        view.findViewById(R.id.btn_runtime_manager).setOnClickListener(v ->
                startActivity(new Intent(requireContext(),
                        com.wumin.automation.runtime.RuntimeManagerActivity.class)));

        // Pool slots info (hardcoded from ScriptProcessPool.SERVICE_CLASSES.length)
        tvPoolSlots.setText("5");

        recyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        adapter = new ScriptListAdapter();
        recyclerView.setAdapter(adapter);
        scriptRuntime = ServiceRegistry.INSTANCE.get(ScriptRuntime.class);

        swipeRefresh.setOnRefreshListener(() -> {
            scriptRuntime.refreshScriptList();
            updateStats();
            swipeRefresh.setRefreshing(false);
        });

        adapter.bindRuntime(scriptRuntime);
        scriptRuntime.getScriptListLive().observe(getViewLifecycleOwner(), scripts -> {
            adapter.setData(scripts);
            boolean empty = scripts == null || scripts.isEmpty();
            emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
            recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
            adapter.setEmpty(empty);
            updateStats();
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        if (adapter != null) adapter.startAutoRefresh();
        updateStats();
    }

    @Override
    public void onPause() {
        super.onPause();
        if (adapter != null) adapter.stopAutoRefresh();
    }

    private void updateStats() {
        if (scriptRuntime == null) return;
        int running = scriptRuntime.getRunningScriptCount();
        tvScriptCount.setText(String.valueOf(running));

        // Count active plugins
        int activePlugins = 0;
        try {
            IPluginManager pm = ServiceRegistry.INSTANCE.get(IPluginManager.class);
            if (pm != null) {
                for (com.wumin.core.plugin.PluginDescriptor d : pm.getDiscoveredPlugins()) {
                    if (pm.isPluginActive(d.pluginId)) activePlugins++;
                }
            }
        } catch (Exception ignored) {}
        tvPluginCount.setText(String.valueOf(activePlugins));

        // Status indicator（设计规范 §3.5：StatusChip 语义色，背景与文字色必须成对改）
        if (running > 0) {
            tvEngineStatus.setText("运行中");
            applyStatusChip(tvEngineStatus, true);
        } else if (activePlugins > 0) {
            tvEngineStatus.setText("插件活跃");
            applyStatusChip(tvEngineStatus, true);
        } else {
            tvEngineStatus.setText("待机");
            applyStatusChip(tvEngineStatus, false);
        }
    }

    /**
     * 切换 StatusChip 的语义色。
     *
     * <p>为什么背景和文字色必须一起改：成功底的底色是 tertiaryContainer（浅色调），
     * 中性底的文字色是 onSurfaceVariant（深/浅随主题）。只换背景不换文字色，
     * 就会出现浅色文字压在浅色底上——这正是改造前 {@code circle_green} 的问题：
     * 它写死 #FF81C784，不跟深色模式变化。
     */
    private static void applyStatusChip(TextView chip, boolean active) {
        if (active) {
            chip.setBackgroundResource(R.drawable.app_bg_chip_active);
            chip.setTextColor(MaterialColors.getColor(
                    chip, com.google.android.material.R.attr.colorOnTertiaryContainer));
        } else {
            chip.setBackgroundResource(R.drawable.app_bg_chip_neutral);
            chip.setTextColor(MaterialColors.getColor(
                    chip, com.google.android.material.R.attr.colorOnSurfaceVariant));
        }
    }

    // ── Adapter ──────────────────────────────────────────────
    static class ScriptListAdapter extends RecyclerView.Adapter<ScriptListAdapter.ViewHolder> {

        private List<ScriptInfo> data = new ArrayList<>();
        private boolean isEmpty = false;
        private ScriptRuntime scriptRuntime;

        private final Handler refreshHandler = new Handler(Looper.getMainLooper());
        private final Runnable refreshRunnable = new Runnable() {
            @Override
            public void run() {
                if (scriptRuntime != null) {
                    scriptRuntime.refreshScriptList();
                }
                notifyItemRangeChanged(0, getItemCount());
                refreshHandler.postDelayed(this, 1000);
            }
        };

        void startAutoRefresh() {
            stopAutoRefresh();
            refreshHandler.postDelayed(refreshRunnable, 1000);
        }

        void stopAutoRefresh() {
            refreshHandler.removeCallbacks(refreshRunnable);
        }

        // 脚本列表来自运行态快照，行数随时变化，整表替换比逐项 diff 更稳妥
        @SuppressLint("NotifyDataSetChanged")
        void setData(List<ScriptInfo> list) {
            data = new ArrayList<>(list);
            notifyDataSetChanged();
        }

        void setEmpty(boolean empty) {
            isEmpty = empty;
        }

        void bindRuntime(ScriptRuntime runtime) {
            scriptRuntime = runtime;
        }

        @Override
        public int getItemCount() {
            return isEmpty ? 0 : data.size();
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_script, parent, false);
            return new ViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            ScriptInfo info = data.get(position);

            String label = info.displayName;
            if (info.isUI) {
                label += " (UI)";
                holder.typeBadge.setText("UI");
                holder.typeBadge.setVisibility(View.VISIBLE);
            } else {
                label += " (后台)";
                holder.typeBadge.setVisibility(View.GONE);
            }
            holder.tvName.setText(label);

            String stateText;
            int dotColor;
            switch (info.state) {
                case RUNNING:
                    stateText = "运行中 " + info.elapsedSeconds() + " 秒";
                    dotColor = ContextCompat.getColor(holder.itemView.getContext(),
                            R.color.green_500);
                    break;
                case STOPPING:
                    stateText = "正在停止...";
                    dotColor = ContextCompat.getColor(holder.itemView.getContext(),
                            R.color.orange_500);
                    break;
                default:
                    stateText = "已结束";
                    dotColor = ContextCompat.getColor(holder.itemView.getContext(),
                            R.color.grey_500);
            }
            holder.tvState.setText(stateText);

            // Update status dot color
            GradientDrawable dot = (GradientDrawable) holder.statusDot.getBackground();
            dot.setColor(dotColor);

            boolean canStop = info.state == ScriptInfo.State.RUNNING;
            holder.btnStop.setEnabled(canStop);
            holder.btnStop.setAlpha(canStop ? 1.0f : 0.3f);
            holder.btnStop.setOnClickListener(v -> {
                if (scriptRuntime != null) scriptRuntime.stopScript(info.id);
            });
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            TextView tvName, tvState, btnStop, typeBadge;
            View statusDot;

            ViewHolder(@NonNull View itemView) {
                super(itemView);
                tvName = itemView.findViewById(R.id.script_name);
                tvState = itemView.findViewById(R.id.script_state);
                btnStop = itemView.findViewById(R.id.script_stop);
                typeBadge = itemView.findViewById(R.id.script_type_badge);
                statusDot = itemView.findViewById(R.id.status_dot);
            }
        }
    }
}
