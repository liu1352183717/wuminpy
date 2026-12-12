package com.wumin.wuminpy;

import android.content.Context;

/** 宿主服务初始化唯一入口，具体注册顺序由 AppServiceInstaller 负责。 */
public final class FeatureBootstrap {
    private FeatureBootstrap() {
    }

    public static void init(Context context) {
        AppServiceInstaller.install(context);
    }
}
