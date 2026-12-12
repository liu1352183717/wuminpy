package com.wumin.ai;

import android.content.Context;
import android.content.Intent;

import com.wumin.ai.api.AINavigation;

public class AINavigationImpl implements AINavigation {
    @Override
    public void openConfig(Context context) {
        context.startActivity(new Intent(context, AIConfigActivity.class));
    }

    @Override
    public void openMCPConfig(Context context) {
        context.startActivity(new Intent(context, MCPConfigActivity.class));
    }

    @Override
    public void startFloating(Context context) {
        AIFloatingService.start(context);
    }

    @Override
    public void stopFloating(Context context) {
        AIFloatingService.stop(context);
    }
}
