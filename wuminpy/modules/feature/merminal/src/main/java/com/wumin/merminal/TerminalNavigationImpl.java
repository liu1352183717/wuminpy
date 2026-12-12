package com.wumin.merminal;

import android.content.Context;
import android.content.Intent;

import com.wumin.core.TerminalNavigation;

public class TerminalNavigationImpl implements TerminalNavigation {
    @Override
    public void startActivity(Context context) {
        Intent intent = new Intent(context, TerminalActivity.class);
        context.startActivity(intent);
    }
}
