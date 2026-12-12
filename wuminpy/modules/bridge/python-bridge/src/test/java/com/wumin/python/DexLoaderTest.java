package com.wumin.python;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

public class DexLoaderTest {

    public static class Fixture {
        public Fixture(int value) {}
        public Fixture(String value) {}
        public static String pick(int value) { return "int:" + value; }
        public static String pick(String value) { return "string:" + value; }
        public static long sum(long left, long right) { return left + right; }
    }

    @Test
    public void constructorIsSelectedByArgumentType() throws Exception {
        assertEquals(int.class, DexLoader.resolveConstructor(Fixture.class,
                new Object[]{Integer.valueOf(1)}).getParameterTypes()[0]);
        assertEquals(String.class, DexLoader.resolveConstructor(Fixture.class,
                new Object[]{"text"}).getParameterTypes()[0]);
    }

    @Test
    public void staticMethodIsSelectedByArgumentType() throws Exception {
        assertEquals(int.class, DexLoader.resolveStaticMethod(Fixture.class, "pick",
                new Object[]{Integer.valueOf(1)}).getParameterTypes()[0]);
        assertEquals(String.class, DexLoader.resolveStaticMethod(Fixture.class, "pick",
                new Object[]{"text"}).getParameterTypes()[0]);
    }

    @Test
    public void callStaticMethodConvertsNumericArguments() {
        assertEquals(5L, DexLoader.callStaticMethod(Fixture.class, "sum",
                Integer.valueOf(2), Integer.valueOf(3)));
    }


    @Test
    public void missingStaticMethodThrowsMeaningfulError() {
        try {
            DexLoader.resolveStaticMethod(Fixture.class, "missing", new Object[]{Integer.valueOf(1)});
            fail("expected NoSuchMethodException");
        } catch (NoSuchMethodException expected) {
            assertTrue(expected.getMessage().contains("missing"));
        }
    }
}
