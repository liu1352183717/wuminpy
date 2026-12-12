package com.wumin.core;

/** 服务注册表的类型化门面；新代码优先走这里，避免散落 ServiceRegistry.INSTANCE 调用。 */
public final class AppServices {
    private AppServices() {}

    public static <T> void register(Class<T> cls, T impl) {
        ServiceRegistry.INSTANCE.register(cls, impl);
    }

    public static <T> T get(Class<T> cls) {
        return ServiceRegistry.INSTANCE.get(cls);
    }

    public static <T> T find(Class<T> cls) {
        return ServiceRegistry.INSTANCE.getOrNull(cls);
    }

    public static <T> T require(Class<T> cls) {
        T value = find(cls);
        if (value == null) throw new IllegalStateException(cls.getSimpleName() + " is not registered");
        return value;
    }

    public static void unregister(Class<?> cls) {
        ServiceRegistry.INSTANCE.unregister(cls);
    }
}
