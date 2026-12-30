package com.wumin.codeeditor;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class LogWindowTest {
    @Test public void fullRingRetainsLayoutsAcrossBatches() {
        List<Object> previous = new ArrayList<>();
        for (int i = 0; i < 5000; i++) previous.add(new Object());
        for (int batch = 0; batch < 100; batch++) {
            List<Object> current = new ArrayList<>(previous.subList(10, 5000));
            for (int i = 0; i < 10; i++) current.add(new Object());
            assertEquals(4990, LogWindow.overlap(previous, current));
            previous = current;
        }
    }

    @Test public void onlyContiguousIdenticalEntriesCanReuseLayouts() {
        Object a = new Object(), b = new Object(), c = new Object(), d = new Object();
        List<Object> old = Arrays.asList(a, b, c);
        assertEquals(3, LogWindow.overlap(old, Arrays.asList(a, b, c, d)));
        assertEquals(2, LogWindow.overlap(old, Arrays.asList(b, c)));
        assertEquals(0, LogWindow.overlap(old, Arrays.asList(b, d, c)));
        assertEquals(0, LogWindow.overlap(old, Arrays.asList(d)));
        assertEquals(0, LogWindow.overlap(old, new ArrayList<>()));
    }
}
