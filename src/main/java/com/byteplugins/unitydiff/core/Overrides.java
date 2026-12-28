package com.byteplugins.unitydiff.core;

import com.byteplugins.unitydiff.core.UnityFile.Doc;

import java.util.ArrayList;
import java.util.List;

/** Reads the modification list of a PrefabInstance document. */
final class Overrides {
    record Mod(long target, String guid, String path, String value, Node ref, Node item) {
        String key() {
            return target + "|" + guid + "|" + path;
        }

        boolean sameValue(Mod o) {
            return value.equals(o.value) && ref.sameAs(o.ref);
        }
    }

    private static final Node NO_REF = Node.scalar("", false, 0, 0);

    private Overrides() {}

    /** The value an entry sets. */
    static Node node(Mod m) {
        return m.ref.isRef() && (m.ref.fileId() != 0 || m.value.isEmpty()) ? m.ref : Node.scalar(m.value, false, 0, 0);
    }

    static Node modification(Doc instance) {
        return instance.body().get("m_Modification");
    }

    static List<Mod> of(Doc instance) {
        List<Mod> out = new ArrayList<>();
        Node m = modification(instance);
        Node l = m == null ? null : m.get("m_Modifications");
        if (l == null) return out;
        for (Node i : l.items) {
            Node t = i.get("target");
            String p = i.str("propertyPath");
            if (t == null || p == null) continue;
            String v = i.str("value");
            Node r = i.get("objectReference");
            out.add(new Mod(t.fileId(), t.guid() == null ? "" : t.guid(), p, v == null ? "" : v, r == null ? NO_REF : r, i));
        }
        return out;
    }

    static String sourceGuid(Doc instance) {
        Node s = instance.body().get("m_SourcePrefab");
        return s == null ? null : s.guid();
    }

    /** Finds a value by Unity property path ({@code m_LODs.Array.data[1].screenRelativeHeight}). */
    static Node find(Node body, String path) {
        Node n = body;
        String[] s = path.split("\\.");
        for (int i = 0; i < s.length && n != null; i++) {
            if (s[i].equals("Array") && i + 1 < s.length) {
                String a = s[++i];
                if (n.kind != Node.Kind.SEQ) return null;
                if (a.equals("size")) return Node.scalar(Integer.toString(n.items.size()), false, n.start, n.end);
                int ix = a.startsWith("data[") ? (int) Text.parseLong(a.substring(5, a.length() - 1)) : -1;
                n = ix >= 0 && ix < n.items.size() ? n.items.get(ix) : null;
            } else {
                n = n.get(s[i]);
            }
        }
        return n;
    }

    /** {@code m_LODs.Array.data[1].x} as {@code m_LODs/[1]/x}. */
    static String slashed(String path) {
        return path.replace(".Array.data[", "/[").replace(".Array.size", "/Size").replace('.', '/');
    }
}
