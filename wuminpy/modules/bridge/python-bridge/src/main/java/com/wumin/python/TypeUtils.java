package com.wumin.python;

import java.util.HashMap;
import java.util.Map;

/**
 * 反射调用用到的类型判定与基本类型映射。
 *
 * <p>这些工具原先散在 {@code FixedMethodMatcher} 里，被「评分」与「实参转换」两条
 * 路径共用。两条路径拆成 {@link MethodMatcher} 与 {@link ArgumentConverter} 之后，
 * 判定逻辑收敛到本类，避免两边各写一份而漂移。
 *
 * <p>包内可见（非 public API）：只在桥接层内部使用。
 */
final class TypeUtils {

    /** 基本类型 → 包装类。 */
    static final Map<Class<?>, Class<?>> PRIMITIVE_TO_WRAPPER = new HashMap<>();

    /** 包装类 → 基本类型。 */
    static final Map<Class<?>, Class<?>> WRAPPER_TO_PRIMITIVE = new HashMap<>();

    static {
        PRIMITIVE_TO_WRAPPER.put(boolean.class, Boolean.class);
        PRIMITIVE_TO_WRAPPER.put(byte.class, Byte.class);
        PRIMITIVE_TO_WRAPPER.put(char.class, Character.class);
        PRIMITIVE_TO_WRAPPER.put(short.class, Short.class);
        PRIMITIVE_TO_WRAPPER.put(int.class, Integer.class);
        PRIMITIVE_TO_WRAPPER.put(long.class, Long.class);
        PRIMITIVE_TO_WRAPPER.put(float.class, Float.class);
        PRIMITIVE_TO_WRAPPER.put(double.class, Double.class);
        PRIMITIVE_TO_WRAPPER.put(void.class, Void.class);

        for (Map.Entry<Class<?>, Class<?>> entry : PRIMITIVE_TO_WRAPPER.entrySet()) {
            WRAPPER_TO_PRIMITIVE.put(entry.getValue(), entry.getKey());
        }
    }

    private TypeUtils() {
    }

    /** 是否基本类型的包装类（含 Void）。 */
    static boolean isWrapperType(Class<?> clazz) {
        return WRAPPER_TO_PRIMITIVE.containsKey(clazz);
    }

    /** 是否基本类型。 */
    static boolean isPrimitiveType(Class<?> clazz) {
        return clazz.isPrimitive();
    }

    /** 是否数值类型（基本类型或其包装类，不含 char/boolean）。 */
    static boolean isNumericType(Class<?> clazz) {
        return clazz == byte.class || clazz == short.class || clazz == int.class ||
                clazz == long.class || clazz == float.class || clazz == double.class ||
                clazz == Byte.class || clazz == Short.class || clazz == Integer.class ||
                clazz == Long.class || clazz == Float.class || clazz == Double.class;
    }

    /** 基本类型之间是否存在 Java 的宽化转换（不含窄化）。 */
    static boolean isWideningConversion(Class<?> from, Class<?> to) {
        if (!from.isPrimitive() || !to.isPrimitive()) return false;
        if (from == byte.class)
            return to == short.class || to == int.class || to == long.class
                    || to == float.class || to == double.class;
        if (from == short.class || from == char.class)
            return to == int.class || to == long.class || to == float.class || to == double.class;
        if (from == int.class) return to == long.class || to == float.class || to == double.class;
        if (from == long.class) return to == float.class || to == double.class;
        if (from == float.class) return to == double.class;
        return false;
    }

    /**
     * 继承深度：{@code child} 到 {@code parent} 的层数；不可达返回 -1。
     * 评分用它实现「越具体的重载越优先」。
     */
    static int getInheritanceDepth(Class<?> child, Class<?> parent) {
        int depth = 0;
        Class<?> current = child;
        while (current != null && !current.equals(parent)) {
            current = current.getSuperclass();
            depth++;
        }
        return current != null ? depth : -1;
    }

    /**
     * 判断一个 Object[] 能否安全转成 char[]（元素全是长度为 1 的 String）。
     *
     * <p>评分时用它给 {@code char[]} 形参加分，转换时用它决定是否真的转换 ——
     * 两处必须用同一判据，否则会出现「评分通过但转换失败」。
     */
    static boolean canConvertToCharArray(Object[] objArray) {
        if (objArray == null) return false;
        for (Object elem : objArray) {
            if (elem == null || !(elem instanceof String) || ((String) elem).length() != 1)
                return false;
        }
        return true;
    }
}
