package com.wumin.ui2;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import org.json.JSONObject;

public interface PythonUI2Control {
    View create(Context context);

    default void bindEvents(View view, EventEmitter events) {}

    default void update(View view, JSONObject props, JSONObject previousProps) {}

    default ViewGroup childHost(View view) {
        return view instanceof ViewGroup ? (ViewGroup) view : null;
    }

    interface EventEmitter {
        void emit(String event, String value);
    }
}
