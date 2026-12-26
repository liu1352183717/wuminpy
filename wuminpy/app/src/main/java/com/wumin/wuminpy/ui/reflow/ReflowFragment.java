package com.wumin.wuminpy.ui.reflow;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.ViewModelProvider;

import com.wumin.wuminpy.R;
import com.wumin.wuminpy.ui.BaseFileBrowserFragment;
import com.wumin.wuminpy.ui.BaseFileBrowserViewModel;

public class ReflowFragment extends BaseFileBrowserFragment {

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_reflow, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        init(view);
        // 空目录空态：只根据现有文件列表切换显示，不改变加载/点击/排序逻辑。
        View emptyView = view.findViewById(R.id.empty_view);
        if (emptyView != null && viewModel != null) {
            viewModel.getFiles().observe(getViewLifecycleOwner(), list ->
                    emptyView.setVisibility(list == null || list.isEmpty() ? View.VISIBLE : View.GONE));
        }
    }

    @Override
    protected BaseFileBrowserViewModel createViewModel() {
        return new ViewModelProvider(requireActivity(),
                ViewModelProvider.AndroidViewModelFactory.getInstance(requireActivity().getApplication()))
                .get(ReflowViewModel.class);
    }

    @Override
    protected int getItemLayoutResId() {
        return R.layout.item_file_row;
    }
}
