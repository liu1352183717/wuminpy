package com.wumin.python;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 把「N 次 Java 调用」压成「1 次 JNI 穿越」的服务端。
 *
 * <p>方法解析与实参转换复用 {@link MethodMatcher}，避免这里另写一套只按参数个数
 * 匹配的逻辑：同 arity 的重载会选错并被永久缓存。
 */
public final class BatchInvoker {

    private BatchInvoker() {
    }

    /** 方法查找缓存：key 含类身份、静态性、方法名与实参运行时类型。 */
    private static final Map<String, Method> CACHE = new HashMap<>();

    private static String cacheKey(Class<?> cls, String name, Object[] args, boolean isStatic) {
        StringBuilder key = new StringBuilder();
        key.append(System.identityHashCode(cls)).append('#')
                .append(isStatic ? "static#" : "instance#")
                .append(name);
        for (Object arg : args) {
            key.append('|').append(arg == null ? "null" : arg.getClass().getName());
        }
        return key.toString();
    }

    private static Set<Method> candidates(Class<?> cls, String name, boolean isStatic) {
        Set<Method> result = new LinkedHashSet<>();
        for (Method m : cls.getMethods()) {
            if (m.getName().equals(name) && !m.isBridge()
                    && Modifier.isStatic(m.getModifiers()) == isStatic) {
                result.add(m);
            }
        }
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getName().equals(name) && !m.isBridge()
                    && Modifier.isStatic(m.getModifiers()) == isStatic) {
                result.add(m);
            }
        }
        return result;
    }

    private static Method resolve(Class<?> cls, String name, Object[] args, boolean isStatic) {
        String key = cacheKey(cls, name, args, isStatic);
        synchronized (CACHE) {
            Method cached = CACHE.get(key);
            if (cached != null) return cached;
        }
        Method best = null;
        int bestScore = -1;
        for (Method m : candidates(cls, name, isStatic)) {
            int score = MethodMatcher.calculateScore(m, args);
            if (score > bestScore) {
                bestScore = score;
                best = m;
            }
        }
        if (best != null) {
            best.setAccessible(true);
            synchronized (CACHE) {
                CACHE.put(key, best);
            }
        }
        return best;
    }

    private static Object invokeOne(Object[] op) throws Throwable {
        boolean isStatic = Boolean.TRUE.equals(op[0]);
        Object target = op[1];
        String name = (String) op[2];
        Object[] args = op[3] == null ? new Object[0] : (Object[]) op[3];

        Class<?> cls = isStatic ? (Class<?>) target : target.getClass();
        Method m = resolve(cls, name, args, isStatic);
        if (m == null) {
            throw new NoSuchMethodException(cls.getName() + '.' + name
                    + " with " + args.length + " args (" + (isStatic ? "static" : "instance") + ")");
        }
        Object receiver = isStatic ? null : target;
        Object r = m.invoke(receiver, ArgumentConverter.convertArguments(m, args));
        return m.getReturnType() == void.class ? null : r;
    }

    /**
     * 依次执行 ops。任何一个 op 失败都不会中断整批——失败项在结果里是 Throwable，
     * 由调用方决定是抛出还是忽略。
     */
    public static Object[] invokeOps(Object[] ops) {
        Object[] out = new Object[ops.length];
        for (int i = 0; i < ops.length; i++) {
            try {
                out[i] = invokeOne((Object[]) ops[i]);
            } catch (Throwable t) {
                out[i] = t;
            }
        }
        return out;
    }

    /** 纯 Java 循环基准：返回每次迭代的纳秒数（不经过 JNI，不含反射）。 */
    public static long benchLoop(int n) {
        long t0 = System.nanoTime();
        long acc = 0;
        for (int i = 0; i < n; i++) {
            acc += Math.max(1, 2);
        }
        long t1 = System.nanoTime();
        if (acc == -1) {
            throw new IllegalStateException();
        }
        return n == 0 ? 0 : (t1 - t0) / n;
    }

    /** 同一个 op 反复走反射的纳秒数（含装箱与 Method.invoke，不含 JNI 数组编组）。 */
    public static long benchReflect(Object[] op, int n) throws Throwable {
        invokeOne(op);
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            invokeOne(op);
        }
        long t1 = System.nanoTime();
        return n == 0 ? 0 : (t1 - t0) / n;
    }

    /** 反射派发本身的成本（不含 JNI 数组编组）。 */
    public static long benchReflectMath(int n) throws Throwable {
        Object[] op = new Object[]{
                Boolean.TRUE, Math.class, "max", new Object[]{Integer.valueOf(1), Integer.valueOf(2)}
        };
        invokeOne(op);
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            invokeOne(op);
        }
        long t1 = System.nanoTime();
        return n == 0 ? 0 : (t1 - t0) / n;
    }
}
