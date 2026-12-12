package com.wumin.python;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;

import org.junit.Test;

class SameNameFixture {
    public static String pick(int value) { return "int:" + value; }
    public static String pick(String value) { return "string:" + value; }
}

public class MethodMatcherTest {

    private static final String FIXTURE_NAME = "com.wumin.python.SameNameFixture";

    private static class BytesLoader extends ClassLoader {
        private final String targetName;
        private final byte[] bytes;

        BytesLoader(String targetName, byte[] bytes) {
            super(MethodMatcherTest.class.getClassLoader());
            this.targetName = targetName;
            this.bytes = bytes;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.equals(targetName)) return super.loadClass(name, resolve);
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) loaded = defineClass(name, bytes, 0, bytes.length);
            if (resolve) resolveClass(loaded);
            return loaded;
        }
    }

    private static byte[] fixtureBytes() throws IOException {
        try (InputStream in = MethodMatcherTest.class.getResourceAsStream(
                "/com/wumin/python/SameNameFixture.class")) {
            if (in == null) throw new IOException("fixture class resource missing");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static Class<?> loadCopy(byte[] bytes) throws Exception {
        return new BytesLoader(FIXTURE_NAME, bytes).loadClass(FIXTURE_NAME);
    }

    @Test
    public void cacheKeyDistinguishesSameNamedClassesFromDifferentLoaders() throws Exception {
        byte[] bytes = fixtureBytes();
        Class<?> first = loadCopy(bytes);
        Class<?> second = loadCopy(bytes);
        assertNotSame(first, second);
        String k1 = MethodMatcher.buildCacheKey(first, "pick", new Object[]{Integer.valueOf(1)});
        String k2 = MethodMatcher.buildCacheKey(second, "pick", new Object[]{Integer.valueOf(1)});
        assertFalse(k1.equals(k2));
    }

    @Test
    public void methodLookupDoesNotLeakAcrossClassLoaders() throws Exception {
        byte[] bytes = fixtureBytes();
        Class<?> first = loadCopy(bytes);
        Class<?> second = loadCopy(bytes);
        MethodMatcher.clearCache();
        Method m1 = MethodMatcher.findBestMethod(first, "pick", Integer.valueOf(1));
        Method m2 = MethodMatcher.findBestMethod(second, "pick", Integer.valueOf(1));
        assertEquals(first, m1.getDeclaringClass());
        assertEquals(second, m2.getDeclaringClass());
    }

    @Test
    public void overloadSelectionStillPicksByArgumentType() {
        MethodMatcher.clearCache();
        Method m = MethodMatcher.findBestMethod(SameNameFixture.class, "pick", "text");
        assertEquals(String.class, m.getParameterTypes()[0]);
    }

    @Test
    public void cacheCanBeClearedAndIsObservable() {
        MethodMatcher.clearCache();
        assertEquals(0, MethodMatcher.cacheSize());
        MethodMatcher.findBestMethod(SameNameFixture.class, "pick", Integer.valueOf(1));
        assertEquals(1, MethodMatcher.cacheSize());
        MethodMatcher.clearCache();
        assertEquals(0, MethodMatcher.cacheSize());
    }
}
