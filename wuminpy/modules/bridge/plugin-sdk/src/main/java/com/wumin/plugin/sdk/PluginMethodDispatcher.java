package com.wumin.plugin.sdk;

import android.os.Bundle;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Method dispatcher for APK plugin RPC calls.
 *
 * Throws {@link MethodNotFoundException} when no handler is registered,
 * so callers can distinguish "unknown method" from "handler threw an error".
 *
 * <pre>{@code
 *   private final PluginMethodDispatcher dispatcher = new PluginMethodDispatcher()
 *       .on("echo",    (params) -> { Bundle r = new Bundle(); r.putString("echo", params.getString("msg")); return r; })
 *       .on("add",     (params) -> { Bundle r = new Bundle(); r.putInt("result", params.getInt("a") + params.getInt("b")); return r; })
 *       .on("getInfo", (params) -> { return buildInfoBundle(); });
 *
 *   &#64;Override
 *   protected Bundle onCall(String method, Bundle params) {
 *       try {
 *           return dispatcher.dispatch(method, params);
 *       } catch (MethodNotFoundException e) {
 *           return unknownMethod(method);
 *       }
 *   }
 * }</pre>
 */
public class PluginMethodDispatcher {

    /** Thrown by {@link #dispatch} when no handler is registered for a method name. */
    public static class MethodNotFoundException extends RuntimeException {
        public MethodNotFoundException(String method) {
            super("No handler for method: " + method);
        }
    }

    public interface Handler {
        Bundle handle(Bundle params);
    }

    private final Map<String, Handler> handlers = new LinkedHashMap<>();

    /** Register a handler for a method name. Returns this for chaining. */
    public PluginMethodDispatcher on(String method, Handler handler) {
        handlers.put(method, handler);
        return this;
    }

    /**
     * Dispatch a call to the registered handler.
     *
     * @param method the method name
     * @param params the parameters (never null)
     * @return the handler's result
     * @throws MethodNotFoundException if no handler is registered for {@code method}
     */
    public Bundle dispatch(String method, Bundle params) {
        Handler handler = handlers.get(method);
        if (handler == null) {
            throw new MethodNotFoundException(method);
        }
        try {
            return handler.handle(params != null ? params : Bundle.EMPTY);
        } catch (MethodNotFoundException e) {
            throw e; // rethrow, don't wrap
        } catch (Exception e) {
            Bundle error = new Bundle();
            error.putString("error", method + " failed: " + e.getMessage());
            return error;
        }
    }

    /** Returns true if a handler is registered for the given method. */
    public boolean hasHandler(String method) {
        return handlers.containsKey(method);
    }
}
