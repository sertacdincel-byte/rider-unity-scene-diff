package com.byteplugins.unitydiff.core;

import java.util.HashMap;
import java.util.Map;

/** Gives equal lines one String: a large scene repeats few distinct lines millions of times, on both sides of a diff. */
public final class Lines {
    private static final int LONG = 400;

    private final String[] recent = new String[1 << 16];
    private final Map<String, String> large = new HashMap<>();

    String share(CharSequence s, int from, int to) {
        if (to - from > LONG) {
            String n = s.subSequence(from, to).toString();
            String known = large.putIfAbsent(n, n);
            return known == null ? n : known;
        }
        int h = 0;
        for (int i = from; i < to; i++) h = 31 * h + s.charAt(i);
        int slot = (h ^ h >>> 16) & recent.length - 1;
        String known = recent[slot];
        if (known != null && same(known, s, from, to)) return known;
        return recent[slot] = s.subSequence(from, to).toString();
    }

    private static boolean same(String a, CharSequence s, int from, int to) {
        if (a.length() != to - from) return false;
        for (int i = 0; i < a.length(); i++) if (a.charAt(i) != s.charAt(from + i)) return false;
        return true;
    }
}
