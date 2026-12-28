package com.byteplugins.unitydiff.ui;

import com.byteplugins.unitydiff.core.Change.Component;
import com.byteplugins.unitydiff.core.Change.Field;
import com.byteplugins.unitydiff.core.Change.Obj;
import com.byteplugins.unitydiff.core.Change.Status;
import com.byteplugins.unitydiff.core.Value;

import java.util.Comparator;
import java.util.List;

/** Naming and comparing sets of objects. */
final class Groups {
    private Groups() {}

    /** Orders "Light 2" before "Light 10". */
    static final Comparator<String> NATURAL = (a, b) -> {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char p = a.charAt(i), q = b.charAt(j);
            if (Character.isDigit(p) && Character.isDigit(q)) {
                int si = i, sj = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                String x = a.substring(si, i).replaceFirst("^0+(?=.)", ""), y = b.substring(sj, j).replaceFirst("^0+(?=.)", "");
                int c = x.length() != y.length() ? Integer.compare(x.length(), y.length()) : x.compareTo(y);
                if (c != 0) return c;
            } else {
                int c = Character.compare(Character.toLowerCase(p), Character.toLowerCase(q));
                if (c != 0) return c;
                i++;
                j++;
            }
        }
        int c = Integer.compare(a.length() - i, b.length() - j);
        return c != 0 ? c : a.compareTo(b);
    };

    static String parent(String path) {
        int s = path.lastIndexOf('/');
        return s < 0 ? "" : path.substring(0, s);
    }

    static String spaced(String path) {
        return path.replace("/", " / ");
    }

    /** "A", "A, B" or "A, B ve 10 obje daha". */
    static String names(List<Obj> objects) {
        List<String> n = objects.stream().map(Obj::name).sorted(NATURAL).toList();
        if (n.size() <= 2) return String.join(", ", n);
        List<String> d = n.stream().distinct().toList();
        if (d.size() == 1) return d.get(0) + "  ×" + n.size();
        String stem = stem(n);
        if (!stem.isEmpty() && n.stream().allMatch(s -> s.substring(stem.length()).matches("[ _(]*\\d*\\)?"))) return n.get(0) + " … " + n.get(n.size() - 1);
        return d.get(0) + ", " + d.get(1) + (n.size() > 2 ? " ve " + (n.size() - 2) + " obje daha" : "");
    }

    /** The shared start of the names without a trailing number, or "" when too short to mean anything. */
    static String stem(List<String> n) {
        String s = n.get(0);
        for (String o : n) while (!o.startsWith(s)) s = s.substring(0, s.length() - 1);
        s = s.replaceFirst("[ _(\\d]+$", "");
        return s.length() < 3 ? "" : s;
    }

    /** Objects with the same signature had exactly the same edit. Folded rows count only while they are shown. */
    static String signature(Obj o, boolean minor) {
        if (o.status != Status.CHANGED) return o.status + "|" + o.key;
        StringBuilder s = new StringBuilder(o.kind.toString());
        for (Component c : o.components) {
            if (!minor && !c.visible()) continue;
            s.append('|').append(c.status).append(c.type).append('@').append(c.child);
            if (c.status != Status.CHANGED) return o.key;
            s.append(fields(c, minor));
        }
        return s.toString();
    }

    static String fields(Component c, boolean minor) {
        StringBuilder s = new StringBuilder();
        for (Field f : c.fields()) {
            if (minor || f.quiet == null) s.append(';').append(f.state).append(f.path).append('=').append(exact(f.before)).append('>').append(exact(f.after));
        }
        return s.toString();
    }

    /** Two assets can share a name and two numbers can round to the same text, so the text alone is not enough. */
    static String exact(Value v) {
        return v == null ? "" : v.type() + v.text() + v.parts();
    }
}
