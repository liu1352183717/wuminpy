package com.wumin.wuminpy.ui.home;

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

public class TransformFragment extends BaseFileBrowserFragment {

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_transform, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        init(view);
        // 空目录空态：只根据现有文件列表切换显示；无存储权限时由基类隐藏整个列表区域。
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
                .get(TransformViewModel.class);
    }

    @Override
    protected int getItemLayoutResId() {
        return R.layout.item_file_row;
    }
}
