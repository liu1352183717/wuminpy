package com.wumin.wuminpy.ui.plugin;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.tabs.TabLayout;
import com.wumin.wuminpy.R;
import com.wumin.wuminpy.components.ComponentsFragment;

/**
 * 「扩展」一级页宿主：顶部在「插件 / 扩展包」两个子页间切换。
 *
 * <p>底部导航的 nav_plugin 路由保持不变；插件列表逻辑在 {@link PluginListFragment}，
 * 原组件管理（运行组件下载）逻辑在 {@link ComponentsFragment}。</p>
 */
public class PluginFragment extends Fragment {

    private static final String TAG_PLUGIN_LIST = "plugin_list";
    private static final String TAG_EXTENSION_PACKS = "extension_packs";
    private static final String STATE_SELECTED_TAB = "selected_tab";

    private TabLayout mTabs;
    private MaterialButton mBtnImport;
    private MaterialButton mBtnManifest;
    private MaterialButton mBtnRescan;
    private PluginListFragment mPluginList;
    private ComponentsFragment mExtensionPacks;
    private int mSelectedTab;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_plugin, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        mTabs = view.findViewById(R.id.tab_extension);
        mBtnImport = view.findViewById(R.id.btn_import);
        mBtnManifest = view.findViewById(R.id.btn_manifest);
        mBtnRescan = view.findViewById(R.id.btn_rescan);

        if (savedInstanceState == null) {
            mSelectedTab = 0;
            mPluginList = new PluginListFragment();
            mExtensionPacks = new ComponentsFragment();
            getChildFragmentManager().beginTransaction()
                    .add(R.id.plugin_tab_container, mPluginList, TAG_PLUGIN_LIST)
                    .add(R.id.plugin_tab_container, mExtensionPacks, TAG_EXTENSION_PACKS)
                    .hide(mExtensionPacks)
                    .commitNow();
        } else {
            mSelectedTab = savedInstanceState.getInt(STATE_SELECTED_TAB, 0);
            mPluginList = (PluginListFragment) getChildFragmentManager().findFragmentByTag(TAG_PLUGIN_LIST);
            mExtensionPacks = (ComponentsFragment) getChildFragmentManager().findFragmentByTag(TAG_EXTENSION_PACKS);
        }

        mTabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                switchTab(tab.getPosition());
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });

        mBtnImport.setOnClickListener(v -> {
            if (mPluginList != null) mPluginList.launchImport();
        });
        mBtnManifest.setOnClickListener(v -> {
            if (mExtensionPacks != null) mExtensionPacks.showManifestDialog();
        });
        mBtnRescan.setOnClickListener(v -> {
            if (mSelectedTab == 0) {
                if (mPluginList != null) mPluginList.rescanAndRefresh();
            } else if (mExtensionPacks != null) {
                mExtensionPacks.refresh();
            }
        });

        TabLayout.Tab tab = mTabs.getTabAt(mSelectedTab);
        if (tab != null) tab.select();
        switchTab(mSelectedTab);
    }

    @Override
    public void onViewStateRestored(@Nullable Bundle savedInstanceState) {
        super.onViewStateRestored(savedInstanceState);
        if (mTabs != null) {
            TabLayout.Tab tab = mTabs.getTabAt(mSelectedTab);
            if (tab != null) tab.select();
            switchTab(mSelectedTab);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_SELECTED_TAB, mSelectedTab);
    }

    private void switchTab(int position) {
        if (position != 0 && position != 1) return;
        mSelectedTab = position;
        if (mPluginList != null && mExtensionPacks != null) {
            FragmentTransaction tx = getChildFragmentManager().beginTransaction();
            if (position == 0) {
                tx.show(mPluginList).hide(mExtensionPacks);
            } else {
                tx.hide(mPluginList).show(mExtensionPacks);
            }
            tx.commit();
        }
        mBtnImport.setVisibility(position == 0 ? View.VISIBLE : View.GONE);
        mBtnManifest.setVisibility(position == 0 ? View.GONE : View.VISIBLE);
    }
}
