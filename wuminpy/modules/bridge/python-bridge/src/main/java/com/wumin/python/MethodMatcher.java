package com.wumin.python;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 反射重载解析：按实参类型给候选方法评分，选最匹配的那个。
 *
 * <p>只做「选哪个重载」，**不改实参值** —— 真正的类型转换在
 * {@link ArgumentConverter}。两者共用 {@link TypeUtils} 的判据，
 * 保证「评分认为能转」与「转换真的能转」一致。
 *
 * <p>查找结果进 LRU 缓存（512 条）。键里带 {@code Class} 的身份哈希，
 * 避免不同 ClassLoader 下的同名类串味。
 */
public final class MethodMatcher {

    private static final int MAX_CACHE_ENTRIES = 512;

    private static final Map<String, Method> METHOD_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, Method>(128, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Method> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            });

    private MethodMatcher() {
    }

    static String buildCacheKey(Class<?> clazz, String methodName, Object[] args) {
        StringBuilder sb = new StringBuilder();
        sb.append(System.identityHashCode(clazz)).append('#')
                .append(clazz.getName()).append("#").append(methodName);
        if (args != null) {
            for (Object arg : args) {
                sb.append(arg == null ? "-null-" : arg.getClass().getName()).append(",");
            }
        }
        return sb.toString();
    }

    /** 包内可见，供单测验证缓存治理。 */
    static int cacheSize() {
        return METHOD_CACHE.size();
    }

    /** 包内可见，供单测/显式清理使用。 */
    static void clearCache() {
        METHOD_CACHE.clear();
    }

    /**
     * 找出与实参最匹配的方法；没有可接受的候选时返回 {@code null}。
     *
     * <p>同名方法会同时搜 {@code getMethods()} 与 {@code getDeclaredMethods()}：
     * 前者拿 public 与继承来的，后者补上非 public（桥接层调用前会 setAccessible）。
     */
    public static Method findBestMethod(Class<?> clazz, String methodName, Object... args) {
        String cacheKey = buildCacheKey(clazz, methodName, args);
        Method cachedMethod = METHOD_CACHE.get(cacheKey);
        if (cachedMethod != null) {
            return cachedMethod;
        }

        Set<Method> candidates = new LinkedHashSet<>();
        for (Method method : clazz.getMethods()) {
            if (method.getName().equals(methodName)) candidates.add(method);
        }
        for (Method method : clazz.getDeclaredMethods()) {
            if (method.getName().equals(methodName)) candidates.add(method);
        }

        if (candidates.isEmpty()) return null;

        Method bestMethod = null;
        int bestScore = -1;

        for (Method method : candidates) {
            int score = calculateScore(method, args);
            if (score > bestScore) {
                bestScore = score;
                bestMethod = method;
            }
        }

        if (bestMethod != null) {
            METHOD_CACHE.put(cacheKey, bestMethod);
        }
        return bestMethod;
    }

    // ================== 核心解耦：解决 Android 低版本 Executable 找不到的问题 ==================
    // 不用 java.lang.reflect.Executable（API 26+ 才有），改成两个重载各自取
    // getParameterTypes()/isVarArgs() 再进同一个内部方法。

    public static int calculateScore(Method method, Object[] args) {
        return calculateScoreInternal(method.getParameterTypes(), method.isVarArgs(), args);
    }

    public static int calculateScore(Constructor<?> constructor, Object[] args) {
        return calculateScoreInternal(constructor.getParameterTypes(), constructor.isVarArgs(), args);
    }

    private static int calculateScoreInternal(Class<?>[] paramTypes, boolean isVarArgs, Object[] args) {
        int argCount = args == null ? 0 : args.length;

        if (isVarArgs) {
            if (argCount < paramTypes.length - 1) return -1;
        } else {
            if (argCount != paramTypes.length) return -1;
        }

        int score = 0;
        for (int i = 0; i < argCount; i++) {
            Object arg = args[i];
            int paramIndex = (isVarArgs && i >= paramTypes.length - 1) ? paramTypes.length - 1 : i;
            Class<?> paramType = paramTypes[paramIndex];

            if (isVarArgs && i >= paramTypes.length - 1) {
                paramType = paramType.getComponentType();
            }

            int paramScore = calculateArgumentScore(paramType, arg);
            if (paramScore < 0) return -1;
            score += paramScore;
        }
        return score;
    }

    /**
     * 单个实参的匹配分：越高越匹配，{@code -1} 表示该形参无法接受这个实参。
     *
     * <p>分值梯度体现 Java 的重载优先规则：精确匹配 &gt; 引用类型兼容 &gt;
     * 装箱/拆箱 &gt; 宽化 &gt; Object 兜底。
     */
    private static int calculateArgumentScore(Class<?> paramType, Object arg) {
        if (arg == null) {
            return paramType.isPrimitive() ? -1 : 100;
        }

        Class<?> argType = arg.getClass();
        if (paramType.equals(argType)) return 100;

        if (paramType.isArray() && argType.isArray()) {
            Class<?> paramComp = paramType.getComponentType();
            Class<?> argComp = argType.getComponentType();
            if (paramComp.equals(argComp)) return 90;
            if (paramComp.isAssignableFrom(argComp)) return 80;
            if (argComp.isAssignableFrom(paramComp)) return 70;
            if (paramComp == char.class && argComp == Object.class) {
                if (TypeUtils.canConvertToCharArray((Object[]) arg)) return 70;
            }
            if (TypeUtils.isPrimitiveType(paramComp) && argComp == Object.class) return 65;
            if (TypeUtils.isNumericType(paramComp) && TypeUtils.isNumericType(argComp)) return 60;
            return -1;
        }

        if (paramType.isPrimitive() && TypeUtils.isWrapperType(argType)) {
            Class<?> primitiveType = TypeUtils.WRAPPER_TO_PRIMITIVE.get(argType);
            if (paramType.equals(primitiveType)) return 95;
            if (primitiveType != null && TypeUtils.isWideningConversion(primitiveType, paramType)) return 90;
        }

        if (TypeUtils.isWrapperType(paramType) && TypeUtils.isPrimitiveType(argType)) {
            Class<?> wrapperType = TypeUtils.PRIMITIVE_TO_WRAPPER.get(argType);
            if (paramType.equals(wrapperType)) return 95;
        }

        if (paramType.isPrimitive() && argType.isPrimitive()
                && TypeUtils.isWideningConversion(argType, paramType)) {
            return 90;
        }

        if (TypeUtils.isWrapperType(paramType) && TypeUtils.isWrapperType(argType)) {
            Class<?> paramPrimitive = TypeUtils.WRAPPER_TO_PRIMITIVE.get(paramType);
            Class<?> argPrimitive = TypeUtils.WRAPPER_TO_PRIMITIVE.get(argType);
            if (paramPrimitive != null && argPrimitive != null
                    && TypeUtils.isWideningConversion(argPrimitive, paramPrimitive)) {
                return 85;
            }
        }

        if (paramType.isAssignableFrom(argType)) {
            return 80 - TypeUtils.getInheritanceDepth(argType, paramType) * 5;
        }

        if (paramType == Object.class) return 60;
        if (TypeUtils.isPrimitiveType(paramType) && TypeUtils.isWrapperType(argType)) return 0;

        // 窄化：只在评分阶段"放过"，真正的收窄由 ArgumentConverter 做
        if ((paramType == float.class || paramType == Float.class) && argType == Double.class)
            return 70;
        if ((paramType == short.class || paramType == Short.class) && argType == Integer.class)
            return 70;
        if ((paramType == byte.class || paramType == Byte.class) && argType == Integer.class)
            return 70;

        return -1;
    }
}
