package com.wumin.python;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class BridgeOptimizationInstrumentedTest {

    public static class Fixture {
        public static String pick(int value) { return "int:" + value; }
        public static String pick(String value) { return "string:" + value; }
        public static long sum(long left, long right) { return left + right; }
        public String echo(int value) { return "echo:" + value; }
    }

    private static Object[] op(boolean isStatic, Object target, String name, Object... args) {
        return new Object[]{Boolean.valueOf(isStatic), target, name, args};
    }

    @Test
    public void batchInvokerSelectsOverloadByArgumentTypeOnDevice() {
        Object[] out = BatchInvoker.invokeOps(new Object[]{
                op(true, Fixture.class, "pick", Integer.valueOf(7)),
                op(true, Fixture.class, "pick", "abc"),
                op(true, Fixture.class, "pick", Integer.valueOf(9))
        });
        assertFalse(out[0] instanceof Throwable);
        assertEquals("int:7", out[0]);
        assertEquals("string:abc", out[1]);
        assertEquals("int:9", out[2]);
    }

    @Test
    public void dexLoaderStaticResolutionUsesArgumentTypesOnDevice() throws Exception {
        assertEquals(int.class, DexLoader.resolveStaticMethod(Fixture.class, "pick",
                new Object[]{Integer.valueOf(1)}).getParameterTypes()[0]);
        assertEquals(5L, DexLoader.callStaticMethod(Fixture.class, "sum",
                Integer.valueOf(2), Integer.valueOf(3)));
    }

    @Test
    public void fixedMethodMatcherCacheIsManageableOnDevice() {
        MethodMatcher.clearCache();
        assertEquals(0, MethodMatcher.cacheSize());
        assertEquals(int.class, MethodMatcher.findBestMethod(Fixture.class, "pick",
                Integer.valueOf(1)).getParameterTypes()[0]);
        assertEquals(1, MethodMatcher.cacheSize());
        MethodMatcher.clearCache();
        assertEquals(0, MethodMatcher.cacheSize());
    }

    @Test
    public void failingBatchItemIsIsolatedOnDevice() {
        Object[] out = BatchInvoker.invokeOps(new Object[]{
                op(false, new Fixture(), "echo", Integer.valueOf(4)),
                op(true, Fixture.class, "missing", Integer.valueOf(1))
        });
        assertEquals("echo:4", out[0]);
        assertTrue(out[1] instanceof Throwable);
    }
}
