package com.wumin.codeeditor;

import java.util.List;

/** Snapshots from LogRing retain the same entries while the head rolls off. */
final class LogWindow {
    private LogWindow() {}

    /** Length of the retained suffix of previous that is also a prefix of current. */
    static int overlap(List<?> previous, List<?> current) {
        if (previous.isEmpty() || current.isEmpty()) return 0;
        int limit = Math.min(previous.size(), current.size());
        Object first = current.get(0);
        int start = previous.size() - limit;
        while (start < previous.size() && previous.get(start) != first) start++;
        int kept = previous.size() - start;
        for (int i = 1; i < kept; i++) {
            if (previous.get(start + i) != current.get(i)) return 0;
        }
        return kept;
    }
}
