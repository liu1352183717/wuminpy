package com.wumin.python;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BatchInvokerTest {

    public static class Fixture {
        public static String pick(int value) { return "int:" + value; }
        public static String pick(String value) { return "string:" + value; }
        public static long sum(long left, long right) { return left + right; }
        public String echo(int value) { return "echo:" + value; }
    }

    private static Object[] op(boolean isStatic, Object target, String name, Object... args) {
        return new Object[]{Boolean.valueOf(isStatic), target, name, args};
    }

    private static Object[] run(Object[] ops) {
        return BatchInvoker.invokeOps(ops);
    }

    @Test
    public void overloadedStaticMethodIsSelectedByArgumentType() {
        Object[] out = run(new Object[]{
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
    public void numericWideningIsConvertedBeforeInvoke() {
        Object[] out = run(new Object[]{
                op(true, Fixture.class, "sum", Integer.valueOf(2), Integer.valueOf(3))
        });
        assertFalse("numeric widening failed: " + out[0], out[0] instanceof Throwable);
        assertEquals(5L, out[0]);
    }

    @Test
    public void instanceMethodUsesSameResolver() {
        Object[] out = run(new Object[]{
                op(false, new Fixture(), "echo", Integer.valueOf(4))
        });
        assertFalse("instance call failed: " + out[0], out[0] instanceof Throwable);
        assertEquals("echo:4", out[0]);
    }

    @Test
    public void failingItemDoesNotAbortTheBatch() {
        Object[] out = run(new Object[]{
                op(true, Fixture.class, "pick", Integer.valueOf(1)),
                op(true, Fixture.class, "doesNotExist", Integer.valueOf(1))
        });
        assertEquals("int:1", out[0]);
        assertTrue(out[1] instanceof Throwable);
    }
}
