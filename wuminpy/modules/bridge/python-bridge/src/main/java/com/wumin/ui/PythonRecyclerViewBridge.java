package com.wumin.ui;

import android.view.View;

public interface PythonRecyclerViewBridge {
    View bindItemView(View currentView, int position);
}
