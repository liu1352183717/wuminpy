package com.wumin.wuminpy.ui.aitools;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;

import com.google.android.material.tabs.TabLayout;
import com.wumin.wuminpy.R;

/**
 * 「AI工具」一级页宿主：顶部在「工具 / MCP」两个子页间切换。
 *
 * <p>工具列表（含技能）仍是 {@link AIToolsFragment}；本机 MCP 服务与外部
 * MCP Server 配置在 {@link McpFragment}。</p>
 */
public class AiToolsHostFragment extends Fragment {

    private static final String TAG_TOOLS = "ai_tools_list";
    private static final String TAG_MCP = "ai_mcp";
    private static final String STATE_SELECTED_TAB = "selected_tab";

    private TabLayout mTabs;
    private AIToolsFragment mTools;
    private McpFragment mMcp;
    private int mSelectedTab;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_ai_tools, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        mTabs = view.findViewById(R.id.tab_ai_tools);
        if (savedInstanceState == null) {
            mSelectedTab = 0;
            mTools = new AIToolsFragment();
            mMcp = new McpFragment();
            getChildFragmentManager().beginTransaction()
                    .add(R.id.ai_tools_tab_container, mTools, TAG_TOOLS)
                    .add(R.id.ai_tools_tab_container, mMcp, TAG_MCP)
                    .hide(mMcp)
                    .commitNow();
        } else {
            mSelectedTab = savedInstanceState.getInt(STATE_SELECTED_TAB, 0);
            mTools = (AIToolsFragment) getChildFragmentManager().findFragmentByTag(TAG_TOOLS);
            mMcp = (McpFragment) getChildFragmentManager().findFragmentByTag(TAG_MCP);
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
        if (mTools != null && mMcp != null) {
            FragmentTransaction tx = getChildFragmentManager().beginTransaction();
            if (position == 0) {
                tx.show(mTools).hide(mMcp);
            } else {
                tx.hide(mTools).show(mMcp);
            }
            tx.commit();
        }
    }
}
