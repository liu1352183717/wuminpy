package com.wumin.python;

import java.io.File;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.Collections;

import com.android.dx.stock.ProxyBuilder;
import com.wumin.core.AppContext;
import com.wumin.core.ProcessInfo;
import com.wumin.logger.AppLog;
import com.wumin.logger.LogManager;
import com.wumin.logger.LogSource;

import android.content.Context;

public class PythonSubclassFactory {
    // JNI 只在代理已注销、Java 仍持有监听器时返回此标记。与正常返回 null 分开。
    private static final Object NO_CALLBACK_TARGET = new Object();
    // Python 侧已删除/不存在该方法（例如动态删除覆盖）时返回此标记：
    // 由 Java 侧回退到父类实现，避免通过代理实例 __getattr__ 再次触发同名 Java 方法造成递归。
    private static final Object MISSING_PYTHON_METHOD = new Object();
    // 身份语义的弱键映射：代理对象本身用弱引用持有，避免 getPyRefForProxy 的
    // 查找表把每个代理永久钉死。ReferenceQueue 负责清除已被 GC 的条目。
    private static final class IdentityWeakRef extends WeakReference<Object> {
        private final int hash;

        IdentityWeakRef(Object referent, ReferenceQueue<Object> queue) {
            super(referent, queue);
            hash = System.identityHashCode(referent);
        }

        @Override public int hashCode() { return hash; }

        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof IdentityWeakRef)) return false;
            Object a = get();
            Object b = ((IdentityWeakRef) other).get();
            return a != null && b != null && a == b;
        }
    }

    private static final Map<IdentityWeakRef, Long> proxyToPyRef = new HashMap<>();
    private static final ReferenceQueue<Object> staleProxyRefs = new ReferenceQueue<>();

    private static synchronized void expungeStaleProxyRefs() {
        java.lang.ref.Reference<?> r;
        while ((r = staleProxyRefs.poll()) != null) {
            proxyToPyRef.remove(r);
        }
    }

    public static synchronized long getPyRefForProxy(Object proxy) {
        expungeStaleProxyRefs();
        if (proxy == null) return 0L;
        Long id = proxyToPyRef.get(new IdentityWeakRef(proxy, null));
        return id == null ? 0L : id;
    }

    private static synchronized void putPyRefForProxy(Object proxy, long pyRef) {
        expungeStaleProxyRefs();
        proxyToPyRef.put(new IdentityWeakRef(proxy, staleProxyRefs), pyRef);
    }

    /** 诊断用：当前仍存活的代理 -> pyRef 映射条目数（会先清掉已回收条目）。 */
    public static synchronized int getProxyCacheSize() {
        expungeStaleProxyRefs();
        return proxyToPyRef.size();
    }

    public static Context getAppContext() {
        return AppContext.get();
    }

    // DexMaker 对同一入口复用 Method。仅记住本代理首个命中的方法，避免
    // 热回调重复调用 ART 的 Method.getName()，多方法交替时也不反复分配。
    private static final class HookLookup {
        private final Set<String> names;
        private volatile Map.Entry<Method, String> first;

        HookLookup(String[] methods) {
            names = new HashSet<>(Arrays.asList(methods));
        }

        String find(Method method) {
            Map.Entry<Method, String> hit = first;
            if (hit != null && hit.getKey() == method) return hit.getValue();
            String name = method.getName();
            if (!names.contains(name)) return null;
            if (hit == null) first = new AbstractMap.SimpleImmutableEntry<>(method, name);
            return name;
        }
    }

    private static Object dispatch(long pyRef, String methodName, Object[] args, Class<?> resultType) {
        try {
            // void 方法没有返回值：传 null 让 native 跳过 Python 返回值的 Java 类型转换，
            // 否则 void 回调返回任意非 None 对象会在桥接层转换失败。
            Object value = callPythonMethod(pyRef, methodName, args,
                    resultType == void.class ? null : resultType);
            if (value == MISSING_PYTHON_METHOD) return MISSING_PYTHON_METHOD;
            return value == NO_CALLBACK_TARGET ? defaultValue(resultType) : value;
        } catch (Throwable t) {
            AppLog.e("PythonSubclassFactory", "Python error", t);
            String crashDetail = AppLog.getStackTraceString(t);
            LogManager.getInstance().addLog("☹ 脚本崩溃: " + crashDetail, true, LogSource.SCRIPT);
            // 原生层失败（空消息，如代理已释放）不要关闭当前界面
            String msg = t.getMessage();
            boolean nativeFailure = (msg == null || msg.trim().isEmpty());
            if (nativeFailure) {
                return defaultValue(resultType);
            }
            // UI 线程：结束 UI 脚本界面（不再继续运行），并返回默认值避免闪退
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                try {
                    com.wumin.ui.PythonUIActivity activity =
                            com.wumin.ui.PythonUIActivity.getCurrentActivity();
                    if (activity != null) activity.finish();
                } catch (Throwable ignored) {
                }
                return defaultValue(resultType);
            }
            // 后台线程：这里原来把异常抛回「Java 调用方」，但回调都是在
            // 线程体里跑的（Runnable.run、监听器回调……），没有任何调用方
            // 能 catch —— 异常一路走到 Thread 的未捕获处理器，被 App 的
            // CrashHandler 接住后直接 killProcess。表现就是：Python 回调
            // 里 raise 一下，整个脚本进程被 SIGKILL，外面等结果的调用永远
            // 不返回，看起来像死锁（真正的原因是进程已经死了）。
            // 异常已经记进日志和 LogManager，这里返回默认值，让线程自己
            // 结束，进程继续活着。
            // 回调异常怎么处理，按「进程」+「Python 栈帧在不在」两个维度决定：
            //
            // 1) 一次性脚本进程（:script_1..5 / :ui_script ...）：
            //    直接抛出去，让进程崩掉。这是**故意**的 —— 进程是隔离的，
            //    主 App 不受影响；池子靠 onServiceDisconnected 回收槽位；
            //    崩溃日志进 CrashHandler；不会给 Java 调用方留下
            //    "看起来成功、其实是默认值"的假结果。
            // 2) 主进程 + Python 栈帧在下面（Python 里直接调 th.run()）：
            //    抛回 Python，它能 catch，语义与普通 Java 异常一致。
            // 3) 主进程且没有 Python 栈帧：绝不能跟着死，只能记日志 +
            //    返回默认值，并把这次降级记下来供上层标记失败。
            if (ProcessInfo.isScriptProcess() || isPythonCall()) {
                if (t instanceof RuntimeException) throw (RuntimeException) t;
                if (t instanceof Error) throw (Error) t;
                throw new RuntimeException(t);
            }
            recordDegraded(t);
            AppLog.e("PythonSubclassFactory",
                  "主进程回调异常（已降级为默认值）: " + t.getClass().getName());
            return defaultValue(resultType);
        }
    }

    // Same Python ownership, JNI callback and failure policy as a generated
    // proxy. No generated dex or reflective Method lookup for these three calls.
    public static final class UiCallback implements com.wumin.ui.UiEventSink.HostCallback {
        private final long pyRef;

        private UiCallback(long pyRef) { this.pyRef = pyRef; }

        @Override public void run() {
            dispatch(pyRef, "run", null, void.class);
        }

        @Override public void doFrame(long timeNanos) {
            dispatch(pyRef, "doFrame", new Object[]{timeNanos}, void.class);
        }

        @Override public void onEvent(String name, String payload) {
            dispatch(pyRef, "onEvent", new Object[]{name, payload}, void.class);
        }
    }

    public static Object createSubclass(String superClassName, String[] interfaceNames,
                                        final long pyRef, Object[] ctorArgs, String[] methodsToHook) {
        try {
            Class<?> superClass = loadClass(superClassName);
            List<Class<?>> interfaces = new ArrayList<>();
            if (interfaceNames != null) {
                for (String n : interfaceNames) interfaces.add(loadClass(n));
            }
            if (superClass.isInterface()) {
                interfaces.add(superClass);
                superClass = Object.class;
            }

            if (superClass == Object.class && interfaces.size() == 1
                    && interfaces.get(0) == com.wumin.ui.UiEventSink.HostCallback.class
                    && (ctorArgs == null || ctorArgs.length == 0)
                    && methodsToHook.length == 3) {
                List<String> methods = Arrays.asList(methodsToHook);
                if (methods.contains("run") && methods.contains("doFrame") && methods.contains("onEvent")) {
                    UiCallback proxy = new UiCallback(pyRef);
                    putPyRefForProxy(proxy, pyRef);
                    return proxy;
                }
            }

            final HookLookup hooks = new HookLookup(methodsToHook);
            InvocationHandler handler = (proxy, method, args) -> {
                String methodName = hooks.find(method);
                if (methodName != null) {
                    Object value = dispatch(pyRef, methodName, args, method.getReturnType());
                    if (value != MISSING_PYTHON_METHOD) return value;
                }
                try {
                    return ProxyBuilder.callSuper(proxy, method, args);
                } catch (Throwable t) {
                    // DexMaker 的 callSuper 只能调用「父类」方法；接口 default
                    // 方法（例如 Android 16 的 View.OnLongClickListener
                    // .onLongClickUseDefaultHapticFeedback）没有 Object 里的
                    // 对应实现，会抛 NoSuchMethodError。这里按 Java 接口默认
                    // 返回值处理，避免代理一调用就崩溃。
                    if (method.getDeclaringClass().isInterface()) {
                        if ("onLongClickUseDefaultHapticFeedback".equals(method.getName())) {
                            return Boolean.TRUE;
                        }
                        return defaultValue(method.getReturnType());
                    }
                    if (t instanceof NoSuchMethodError
                            || t instanceof AbstractMethodError
                            || Modifier.isAbstract(method.getModifiers())) {
                        return defaultValue(method.getReturnType());
                    }
                    throw t;
                }
            };

            File dexDir = getAppContext().getFilesDir();

            // 1. 初始化 ProxyBuilder
            ProxyBuilder<?> builder = ProxyBuilder.forClass(superClass)
                    .implementing(interfaces.toArray(new Class[0]))
                    .dexCache(dexDir)
                    .handler(handler);

            // 2. 处理带有参数的构造函数
            if (ctorArgs != null && ctorArgs.length > 0) {
                Constructor<?> bestCtor = null;
                int bestScore = -1;

                // 寻找最匹配的构造函数
                for (Constructor<?> ctor : superClass.getDeclaredConstructors()) {
                    int score = MethodMatcher.calculateScore(ctor, ctorArgs);
                    if (score > bestScore) {
                        bestScore = score;
                        bestCtor = ctor;
                    }
                }

                if (bestCtor != null) {
                    // 匹配到了精准的 Java 构造函数，转换参数并注入
                    Class<?>[] ctorParamTypes = bestCtor.getParameterTypes();
                    Object[] convertedArgs = new Object[ctorArgs.length];
                    for (int i = 0; i < ctorArgs.length; i++) {
                        convertedArgs[i] = ArgumentConverter.convertArgument(ctorArgs[i], ctorParamTypes[i]);
                    }
                    builder.constructorArgTypes(ctorParamTypes)
                            .constructorArgValues(convertedArgs);
                } else {
                    // 【关键修复：安全回退机制】
                    // 没匹配到带参数的 Java 构造函数？说明这些参数纯粹是给 Python 的 __init__ 用的。
                    // 我们主动退一步，强行调用 Java 的无参构造函数。
                    try {
                        superClass.getDeclaredConstructor(); // 检查是否存在无参构造
                        builder.constructorArgTypes(new Class[0]).constructorArgValues(new Object[0]);
                    } catch (NoSuchMethodException e) {
                        throw new NoSuchMethodException("No matching constructor found in " + superClass.getName() + " for given args, AND no default no-arg constructor exists!");
                    }
                }
            }

            // 3. 构建代理对象
            Object proxy = builder.build();
            putPyRefForProxy(proxy, pyRef);
            return proxy;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static Object callSuper(Object proxy, String methodName, Object[] args) throws Throwable {
        Class<?> superClass = proxy.getClass().getSuperclass();
        Method m = MethodMatcher.findBestMethod(superClass, methodName, args);
        if (m == null) throw new NoSuchMethodException(methodName);
        Object[] converted = ArgumentConverter.convertArguments(m, args);
        return ProxyBuilder.callSuper(proxy, m, converted);
    }

    private static Class<?> loadClass(String name) throws ClassNotFoundException {
        try {
            return Class.forName(name, true, getAppContext().getClassLoader());
        } catch (ClassNotFoundException e) {
            if (name.contains(".")) {
                String internal = name.substring(0, name.lastIndexOf('.')) + "$" + name.substring(name.lastIndexOf('.') + 1);
                return Class.forName(internal, true, getAppContext().getClassLoader());
            }
            throw e;
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (type == void.class) return null;
        if (type == boolean.class) return false;
        // DexMaker 按声明类型拆箱。Long/Double 等返回 Integer 会触发 ClassCastException。
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == double.class) return 0d;
        if (type == float.class) return 0f;
        if (type == short.class) return (short) 0;
        if (type == byte.class) return (byte) 0;
        if (type == char.class) return (char) 0;
        return null;
    }

    public static Object[] getStaticMembersArray(String className) throws Exception {
        Object[] cached = STATIC_MEMBERS.get(className);
        if (cached != null) {
            return cached;
        }
        Class<?> clazz = Class.forName(className, true, getAppContext().getClassLoader());
        Set<String> fields = new HashSet<>();
        Set<String> methods = new HashSet<>();

        for (Field field : clazz.getFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                fields.add(field.getName());
            }
        }

        for (Method method : clazz.getMethods()) {
            if (Modifier.isStatic(method.getModifiers())) {
                methods.add(method.getName());
            }
        }

        Object[] result = new Object[]{
                fields.toArray(new String[0]),
                methods.toArray(new String[0])
        };
        STATIC_MEMBERS.put(className, result);
        return result;
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, Object[]> INSTANCE_MEMBERS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, Object[]> STATIC_MEMBERS =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static Object[] getInstanceMembersArray(String className) throws Exception {
        Object[] cached = INSTANCE_MEMBERS.get(className);
        if (cached != null) {
            return cached;
        }
        Class<?> clazz = Class.forName(className, true, getAppContext().getClassLoader());
        Set<String> fields = new HashSet<>();
        Set<String> methods = new HashSet<>();

        for (Field field : clazz.getFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                fields.add(field.getName());
            }
        }

        // ✅ 没有任何私自过滤，100% 诚实地上报所有继承链上的公共实例方法
        for (Method method : clazz.getMethods()) {
            if (!Modifier.isStatic(method.getModifiers())) {
                methods.add(method.getName());
            }
        }

        Object[] result = new Object[]{
                fields.toArray(new String[0]),
                methods.toArray(new String[0])
        };
        INSTANCE_MEMBERS.put(className, result);
        return result;
    }

    // 关于 @FastNative：实测过（4 次重复，回调 5.7~6.0µs → 5.55~5.75µs，约 5%），
    // 差异在设备噪声范围内，而 ART 对 FastNative 有「不得阻塞、线程不在 native
    // 状态」等约束，而本方法内部会分配 Java 对象并调回 Python。收益不确定 + 有
    // 潜在的 GC/JNI 崩溃风险，因此**不加**。详见 docs/archive/java-py-bridge.md 8.6.1。
    private static native Object callPythonMethod(long pyRef, String methodName, Object[] args, Class<?> resultType);

    /** 当前线程是否处在「Python 发起的 Java 调用」里（由原生层维护）。 */
    private static native boolean isPythonCall();

    /**
     * 主进程里被降级的回调异常。单槽会互相覆盖（同一时刻多个线程各降级一次），
     * 所以改成有界队列 + 单调计数：上层既能拿到明细，也能只看“这次有没有降级”。
     */
    private static final int MAX_DEGRADED = 8;
    private static final java.util.ArrayDeque<String> sDegraded = new java.util.ArrayDeque<>();
    private static final java.util.concurrent.atomic.AtomicLong sDegradedCount =
            new java.util.concurrent.atomic.AtomicLong();

    private static void recordDegraded(Throwable t) {
        String line = t.getClass().getSimpleName() + ": " + t.getMessage();
        sDegradedCount.incrementAndGet();
        synchronized (sDegraded) {
            sDegraded.addLast(line);
            while (sDegraded.size() > MAX_DEGRADED) sDegraded.removeFirst();
        }
    }

    /** 自启动以来累计被降级的回调次数（不清零）。 */
    public static long degradedCount() {
        return sDegradedCount.get();
    }

    /** 取走当前累积的降级明细（取走即清空）。 */
    public static java.util.List<String> drainCallbackErrors() {
        synchronized (sDegraded) {
            if (sDegraded.isEmpty()) return java.util.Collections.emptyList();
            java.util.ArrayList<String> out = new java.util.ArrayList<>(sDegraded);
            sDegraded.clear();
            return out;
        }
    }

    public static String consumeCallbackError() {
        java.util.List<String> all = drainCallbackErrors();
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }
}
