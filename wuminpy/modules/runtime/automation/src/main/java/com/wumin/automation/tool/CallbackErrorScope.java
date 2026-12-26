package com.wumin.automation.tool;

import org.json.JSONObject;

import java.util.concurrent.Callable;
import java.util.function.Consumer;

final class CallbackErrorScope {

    interface ResultAttacher {
        void attach(JSONObject result) throws Exception;
    }

    private static final Object LOCK = new Object();

    private CallbackErrorScope() {
    }

    static JSONObject execute(Callable<JSONObject> execution, ResultAttacher attacher)
            throws Exception {
        synchronized (LOCK) {
            JSONObject result = execution.call();
            attacher.attach(result);
            return result;
        }
    }

    static JSONObject executeWithStartupFallback(Callable<Void> startup,
                                                 Callable<JSONObject> execution,
                                                 Callable<JSONObject> fallback,
                                                 ResultAttacher attacher,
                                                 Consumer<Exception> startupFailure)
            throws Exception {
        synchronized (LOCK) {
            try {
                startup.call();
            } catch (Exception error) {
                startupFailure.accept(error);
                JSONObject fallbackResult = fallback.call();
                attacher.attach(fallbackResult);
                return fallbackResult;
            }
            JSONObject result = execution.call();
            attacher.attach(result);
            return result;
        }
    }
}
