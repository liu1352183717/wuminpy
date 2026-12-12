package com.wumin.python;

import com.wumin.logger.AppLog;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/**
 * 把 Python 侧传来的实参转成目标形参声明的类型。
 *
 * <p>与 {@link MethodMatcher} 的分工：Matcher 只负责「选哪个重载」（评分，不改值），
 * Converter 负责「把值改成形参类型」（真正转换）。两者共用 {@link TypeUtils} 的判据，
 * 避免出现「评分认为能转、转换却失败」的不一致。
 *
 * <p>转换是尽力而为：无法转换时返回原值（而不是抛异常），让后续
 * {@code Method.invoke} 暴露出真实的参数类型错误 —— 那样堆栈更有用。
 */
public final class ArgumentConverter {

    private static final String TAG = "ArgumentConverter";

    private ArgumentConverter() {
    }

    /** 按方法形参转换实参（含可变参数打包）。 */
    public static Object[] convertArguments(Method method, Object... args) {
        return convertArgumentsInternal(method.getParameterTypes(), method.isVarArgs(), args);
    }

    /** 按构造器形参转换实参（含可变参数打包）。 */
    public static Object[] convertArguments(Constructor<?> constructor, Object... args) {
        return convertArgumentsInternal(constructor.getParameterTypes(), constructor.isVarArgs(), args);
    }

    private static Object[] convertArgumentsInternal(Class<?>[] paramTypes, boolean isVarArgs, Object[] args) {
        if (args == null || args.length == 0) {
            if (isVarArgs && paramTypes.length == 1) {
                return new Object[]{java.lang.reflect.Array.newInstance(paramTypes[0].getComponentType(), 0)};
            }
            return args != null ? args : new Object[0];
        }

        if (!isVarArgs) {
            Object[] converted = new Object[args.length];
            for (int i = 0; i < args.length; i++) {
                converted[i] = convertArgument(args[i], paramTypes[i]);
            }
            return converted;
        } else {
            int fixedCount = paramTypes.length - 1;
            Object[] converted = new Object[paramTypes.length];

            for (int i = 0; i < fixedCount; i++) {
                converted[i] = convertArgument(args[i], paramTypes[i]);
            }

            Class<?> varargComponentType = paramTypes[fixedCount].getComponentType();
            int varargSize = args.length - fixedCount;
            Object varargArray = java.lang.reflect.Array.newInstance(varargComponentType, Math.max(0, varargSize));

            for (int i = 0; i < varargSize; i++) {
                Object convertedElem = convertArgument(args[fixedCount + i], varargComponentType);
                java.lang.reflect.Array.set(varargArray, i, convertedElem);
            }

            converted[fixedCount] = varargArray;
            return converted;
        }
    }

    /** 把单个实参转成目标类型；无法转换时原值返回。 */
    public static Object convertArgument(Object arg, Class<?> targetType) {
        if (arg == null) return null;

        Class<?> argType = arg.getClass();
        if (targetType.isAssignableFrom(argType)) return arg;

        if (targetType.isArray() && argType.isArray()) {
            Class<?> targetComp = targetType.getComponentType();
            Class<?> argComp = argType.getComponentType();

            if (targetComp == char.class && argComp == Object.class) {
                Object[] objArray = (Object[]) arg;
                if (TypeUtils.canConvertToCharArray(objArray)) return convertToCharArray(objArray);
            }

            int len = java.lang.reflect.Array.getLength(arg);
            Object newArray = java.lang.reflect.Array.newInstance(targetComp, len);
            for (int i = 0; i < len; i++) {
                Object elem = java.lang.reflect.Array.get(arg, i);
                Object convertedElem = convertArgument(elem, targetComp);
                java.lang.reflect.Array.set(newArray, i, convertedElem);
            }
            return newArray;
        }

        try {
            if (targetType.isPrimitive()) return convertToPrimitive(arg, targetType);
            if (TypeUtils.isWrapperType(targetType) && TypeUtils.isPrimitiveType(argType))
                return convertToWrapper(arg, targetType);
            if (TypeUtils.isNumericType(targetType) && TypeUtils.isNumericType(argType))
                return convertNumeric(arg, targetType);

            // 窄化：Double → float、Integer → short/byte。评分阶段已给这些组合放过行，
            // 这里必须真的把值收窄，否则 Method.invoke 会以类型不符告终。
            if ((targetType == float.class || targetType == Float.class) && arg instanceof Double)
                return ((Double) arg).floatValue();
            if ((targetType == short.class || targetType == Short.class) && arg instanceof Integer)
                return ((Integer) arg).shortValue();
            if ((targetType == byte.class || targetType == Byte.class) && arg instanceof Integer)
                return ((Integer) arg).byteValue();
        } catch (Exception e) {
            AppLog.e(TAG, "参数转换失败: " + arg + " -> " + targetType, e);
        }
        return arg;
    }

    private static char[] convertToCharArray(Object[] objArray) {
        char[] chars = new char[objArray.length];
        for (int i = 0; i < objArray.length; i++) {
            chars[i] = ((String) objArray[i]).charAt(0);
        }
        return chars;
    }

    private static Object convertToPrimitive(Object value, Class<?> primitiveType) {
        if (primitiveType == int.class) {
            if (value instanceof Number) return ((Number) value).intValue();
            else if (value instanceof Character) return (int) ((Character) value);
        } else if (primitiveType == long.class) {
            if (value instanceof Number) return ((Number) value).longValue();
        } else if (primitiveType == double.class) {
            if (value instanceof Number) return ((Number) value).doubleValue();
        } else if (primitiveType == float.class) {
            if (value instanceof Number) return ((Number) value).floatValue();
        } else if (primitiveType == byte.class) {
            if (value instanceof Number) return ((Number) value).byteValue();
        } else if (primitiveType == short.class) {
            if (value instanceof Number) return ((Number) value).shortValue();
        } else if (primitiveType == char.class) {
            if (value instanceof Character) return (Character) value;
            else if (value instanceof Number) return (char) ((Number) value).intValue();
        } else if (primitiveType == boolean.class) {
            if (value instanceof Boolean) return (Boolean) value;
        }
        throw new IllegalArgumentException("无法转换为基本类型: " + value + " -> " + primitiveType);
    }

    private static Object convertToWrapper(Object value, Class<?> wrapperType) {
        if (wrapperType == Integer.class && value instanceof Number)
            return ((Number) value).intValue();
        if (wrapperType == Long.class && value instanceof Number)
            return ((Number) value).longValue();
        if (wrapperType == Double.class && value instanceof Number)
            return ((Number) value).doubleValue();
        if (wrapperType == Float.class && value instanceof Number)
            return ((Number) value).floatValue();
        if (wrapperType == Boolean.class && value instanceof Boolean) return (Boolean) value;
        return value;
    }

    private static Object convertNumeric(Object value, Class<?> targetType) {
        if (!(value instanceof Number)) return value;
        Number number = (Number) value;
        if (targetType == int.class || targetType == Integer.class) return number.intValue();
        if (targetType == long.class || targetType == Long.class) return number.longValue();
        if (targetType == double.class || targetType == Double.class) return number.doubleValue();
        if (targetType == float.class || targetType == Float.class) return number.floatValue();
        if (targetType == byte.class || targetType == Byte.class) return number.byteValue();
        if (targetType == short.class || targetType == Short.class) return number.shortValue();
        return value;
    }
}
