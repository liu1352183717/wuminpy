package com.wumin.core;

import java.util.HashMap;
import java.util.Map;

public enum ServiceRegistry {
    INSTANCE;

    private final Map<Class<?>, Object> services = new HashMap<>();

    public synchronized <T> void register(Class<T> cls, T impl) {
        services.put(cls, impl);
    }

    @SuppressWarnings("unchecked")
    public synchronized <T> T get(Class<T> cls) {
        Object value = services.get(cls);
        if (value == null) {
            throw new IllegalStateException(cls.getSimpleName() + " is not registered in ServiceRegistry");
        }
        return (T) value;
    }

    @SuppressWarnings("unchecked")
    public synchronized <T> T getOrNull(Class<T> cls) {
        return (T) services.get(cls);
    }

    public synchronized boolean isRegistered(Class<?> cls) {
        return services.containsKey(cls);
    }

    public synchronized void unregister(Class<?> cls) {
        services.remove(cls);
    }
}
