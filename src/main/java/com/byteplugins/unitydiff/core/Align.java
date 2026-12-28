package com.byteplugins.unitydiff.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Longest-common-subsequence alignment (Myers) of two token lists. */
final class Align {
    private static final int MAX_EDITS = 4000;

    private Align() {}

    /** For each element of {@code a}, the index of its partner in {@code b}, or -1. Partners are always equal. */
    static int[] match(List<String> a, List<String> b) {
        Map<String, Integer> ids = new HashMap<>();
        int[] x = ids(a, ids), y = ids(b, ids);
        int[] out = new int[x.length];
        java.util.Arrays.fill(out, -1);
        int lo = 0, ha = x.length, hb = y.length;
        while (lo < ha && lo < hb && x[lo] == y[lo]) out[lo] = lo++;
        while (ha > lo && hb > lo && x[ha - 1] == y[hb - 1]) out[--ha] = --hb;
        if (lo < ha && lo < hb) myers(x, y, lo, ha, hb, out);
        return out;
    }

    private static int[] ids(List<String> l, Map<String, Integer> ids) {
        int[] r = new int[l.size()];
        for (int i = 0; i < r.length; i++) {
            Integer id = ids.putIfAbsent(l.get(i), ids.size());
            r[i] = id == null ? ids.size() - 1 : id;
        }
        return r;
    }

    private static void myers(int[] a, int[] b, int lo, int ha, int hb, int[] out) {
        int n = ha - lo, m = hb - lo, max = Math.min(n + m, MAX_EDITS);
        int[] v = new int[2 * max + 3];
        List<int[]> trace = new ArrayList<>();
        int off = max + 1;
        for (int d = 0; d <= max; d++) {
            trace.add(java.util.Arrays.copyOfRange(v, off - d - 1, off + d + 2));
            for (int k = -d; k <= d; k += 2) {
                int x = k == -d || k != d && v[off + k - 1] < v[off + k + 1] ? v[off + k + 1] : v[off + k - 1] + 1;
                int y = x - k;
                while (x < n && y < m && x >= 0 && y >= 0 && a[lo + x] == b[lo + y]) {
                    x++;
                    y++;
                }
                v[off + k] = x;
                if (x >= n && y >= m) {
                    walk(trace, d, n, m, lo, out);
                    return;
                }
            }
        }
        // Too different to be worth aligning: everything between the common ends counts as changed.
    }

    private static void walk(List<int[]> trace, int d, int n, int m, int lo, int[] out) {
        int x = n, y = m;
        for (; d >= 0; d--) {
            int[] v = trace.get(d);
            int off = d + 1;
            int k = x - y;
            int pk = d == 0 ? 0 : k == -d || k != d && v[off + k - 1] < v[off + k + 1] ? k + 1 : k - 1;
            int px = d == 0 ? 0 : v[off + pk];
            int py = d == 0 ? 0 : px - pk;
            while (x > px && y > py) out[lo + --x] = lo + --y;
            x = px;
            y = py;
        }
    }

    record Pair(int a, int b) {}

    /**
     * Aligns two lists and then pairs the leftovers of each gap in order, so an edited element is reported
     * as an edit rather than as a removal plus an addition. A side is -1 when the element has no partner.
     */
    static List<Pair> pairs(List<String> a, List<String> b) {
        int[] m = match(a, b);
        List<Pair> out = new ArrayList<>();
        int j = 0;
        int i = 0;
        while (i < m.length || j < b.size()) {
            int gi = i;
            while (gi < m.length && m[gi] < 0) gi++;
            int gj = gi < m.length ? m[gi] : b.size();
            while (i < gi || j < gj) out.add(new Pair(i < gi ? i++ : -1, j < gj ? j++ : -1));
            if (gi < m.length) {
                out.add(new Pair(gi, gj));
                i = gi + 1;
                j = gj + 1;
            }
        }
        return out;
    }
}
