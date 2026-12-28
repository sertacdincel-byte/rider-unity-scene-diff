package com.byteplugins.unitydiff.core;

import java.util.ArrayList;
import java.util.List;

final class Text {
    private Text() {}

    static String[] lines(String s) {
        return lines(s, new Lines());
    }

    static String[] lines(String s, Lines shared) {
        List<String> out = new ArrayList<>();
        int i = !s.isEmpty() && s.charAt(0) == '\uFEFF' ? 1 : 0;
        while (i < s.length()) {
            int n = s.indexOf('\n', i);
            int e = n < 0 ? s.length() : n;
            int t = e > i && s.charAt(e - 1) == '\r' ? e - 1 : e;
            out.add(shared.share(s, i, t));
            i = e + 1;
        }
        return out.toArray(String[]::new);
    }

    static int indent(String s) {
        int i = 0;
        while (i < s.length() && s.charAt(i) == ' ') i++;
        return i;
    }

    /** Git conflict markers that were committed by mistake read as blank lines, so both halves still parse. */
    static boolean blank(String s) {
        return indent(s) == s.length() || conflictMarker(s);
    }

    static boolean conflictMarker(String s) {
        return s.startsWith("<<<<<<< ") || s.startsWith(">>>>>>> ") || s.equals("=======");
    }

    static long parseLong(String s) {
        if (s == null || s.isEmpty()) return 0;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            try {
                return Long.parseUnsignedLong(s);
            } catch (NumberFormatException e2) {
                return 0;
            }
        }
    }
}
