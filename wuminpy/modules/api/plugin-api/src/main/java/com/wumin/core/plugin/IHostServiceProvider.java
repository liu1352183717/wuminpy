package com.wumin.core.plugin;

import android.os.Bundle;

/** Extension point for host services that plugins can request via requestHostService. */
public interface IHostServiceProvider {
    Bundle handleService(String serviceName, Bundle params);
}
