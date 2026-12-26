package com.wumin.ui;

import android.view.View;

public interface PythonRecyclerViewBridge {
    View bindItemView(int holderId, int position);
    void recycleItemView(int holderId);
}
