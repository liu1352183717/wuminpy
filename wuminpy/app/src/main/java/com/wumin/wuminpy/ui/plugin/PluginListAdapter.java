package com.wumin.wuminpy.ui.plugin;

import android.annotation.SuppressLint;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.wumin.core.plugin.PluginDescriptor;
import com.wumin.plugin.sdk.PluginConstants;
import com.wumin.wuminpy.R;

import java.util.ArrayList;
import java.util.List;

public class PluginListAdapter extends RecyclerView.Adapter<PluginListAdapter.ViewHolder> {

    private final List<PluginDescriptor> mPlugins = new ArrayList<>();
    private OnPluginActionListener mListener;

    public interface OnPluginActionListener {
        void onActivate(PluginDescriptor plugin);
        void onDeactivate(PluginDescriptor plugin);
        void onDetail(PluginDescriptor plugin);
    }

    public void setOnPluginActionListener(OnPluginActionListener listener) {
        mListener = listener;
    }

    // 插件列表刷新为整表替换（安装/激活/卸载都会改变行状态与数量）
    @SuppressLint("NotifyDataSetChanged")
    public void setPlugins(List<PluginDescriptor> plugins) {
        mPlugins.clear();
        if (plugins != null) mPlugins.addAll(plugins);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_plugin, parent, false);
        return new ViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        PluginDescriptor p = mPlugins.get(position);
        holder.tvName.setText(p.pluginName);
        holder.tvId.setText(p.pluginId);
        holder.tvVersion.setText("v" + p.versionName);
        holder.tvType.setText(typeLabel(p.pluginType));
        holder.tvStatus.setText(statusLabel(p));
        if (p.isActive) {
            holder.tvStatus.setTextColor(themeColor(holder.itemView, "colorTertiary", 0xFF2E7D32));
        } else if (p.statusCode == PluginConstants.STATUS_ERROR) {
            holder.tvStatus.setTextColor(themeColor(holder.itemView, "colorError", 0xFFC62828));
        } else {
            holder.tvStatus.setTextColor(themeColor(holder.itemView, "colorOnSurfaceVariant", 0xFF757575));
        }

        boolean active = p.isActive;
        holder.btnAction.setText(active ? "停用" : "激活");
        holder.btnAction.setOnClickListener(v -> {
            if (mListener == null) return;
            if (active) {
                mListener.onDeactivate(p);
            } else {
                mListener.onActivate(p);
            }
        });
        holder.itemView.setOnClickListener(v -> {
            if (mListener != null) mListener.onDetail(p);
        });
    }

    @Override
    public int getItemCount() {
        return mPlugins.size();
    }

    private String typeLabel(String type) {
        if (PluginConstants.TYPE_APK_NATIVE.equals(type)) return "APK";
        if (PluginConstants.TYPE_APK_LOCAL.equals(type)) return "本地APK";
        if (PluginConstants.TYPE_PYTHON.equals(type)) return "Python";
        return type != null ? type : "未知";
    }

    private String statusLabel(PluginDescriptor p) {
        if (p.isActive) {
            if (p.statusMessage != null && !p.statusMessage.isEmpty()) {
                return "已激活 · " + p.statusMessage;
            }
            return "已激活";
        }
        if (p.statusCode == PluginConstants.STATUS_ERROR) return "错误: " + p.statusMessage;
        if (p.statusMessage != null && !p.statusMessage.isEmpty()) return p.statusMessage;
        return "已加载";
    }

    private int themeColor(View view, String attrName, int fallback) {
        int attr = view.getResources().getIdentifier(attrName, "attr", view.getContext().getPackageName());
        if (attr == 0) {
            return fallback;
        }
        TypedValue value = new TypedValue();
        if (!view.getContext().getTheme().resolveAttribute(attr, value, true)) {
            return fallback;
        }
        return value.resourceId != 0
                ? view.getContext().getColor(value.resourceId)
                : value.data;
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        TextView tvName, tvId, tvVersion, tvType, tvStatus;
        Button btnAction;

        ViewHolder(View v) {
            super(v);
            tvName = v.findViewById(R.id.tv_plugin_name);
            tvId = v.findViewById(R.id.tv_plugin_id);
            tvVersion = v.findViewById(R.id.tv_plugin_version);
            tvType = v.findViewById(R.id.tv_plugin_type);
            tvStatus = v.findViewById(R.id.tv_plugin_status);
            btnAction = v.findViewById(R.id.btn_action);
        }
    }
}
