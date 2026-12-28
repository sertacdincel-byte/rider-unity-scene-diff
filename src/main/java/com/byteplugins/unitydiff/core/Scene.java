package com.byteplugins.unitydiff.core;

import com.byteplugins.unitydiff.core.UnityFile.Doc;

import java.util.HashMap;
import java.util.Map;

/** Names and hierarchy paths of the documents in one file. */
final class Scene {
    private static final int MAX_DEPTH = 200;

    final UnityFile file;
    final Prefabs prefabs;
    private final int nesting;
    private final Map<String, String> paths = new HashMap<>();

    Scene(UnityFile file, Prefabs prefabs, int nesting) {
        this.file = file;
        this.prefabs = prefabs;
        this.nesting = nesting;
    }

    Doc ref(Doc d, String key) {
        Node n = d == null ? null : d.body().get(key);
        return n == null || !n.isRef() ? null : file.doc(n.fileId());
    }

    /** The GameObject or PrefabInstance a document belongs to, itself included; null for settings and embedded assets. */
    Doc owner(Doc d) {
        if (d.classId == 1 || d.classId == 1001) return d;
        Doc go = ref(d, "m_GameObject");
        if (go != null) return go;
        return d.stripped ? ref(d, "m_PrefabInstance") : null;
    }

    Doc transform(Doc gameObject) {
        Node l = gameObject.body().get("m_Component");
        if (l == null) return null;
        for (Node i : l.items) {
            Node c = i.get("component");
            if (c == null && !i.entries.isEmpty()) c = i.entries.get(0).value();
            Doc t = c == null ? null : file.doc(c.fileId());
            if (t != null && (t.classId == 4 || t.classId == 224)) return t;
        }
        return null;
    }

    Doc parent(Doc owner) {
        if (owner.classId == 1001) {
            Node m = Overrides.modification(owner);
            Node p = m == null ? null : m.get("m_TransformParent");
            return p == null ? null : file.doc(p.fileId());
        }
        Doc t = owner.stripped ? null : transform(owner);
        return t == null ? null : ref(t, "m_Father");
    }

    String path(Doc d) {
        return path(d, 0);
    }

    private String path(Doc d, int depth) {
        String p = paths.get(d.key);
        if (p != null) return p;
        if (depth > MAX_DEPTH) return "…";
        p = compute(d, depth);
        paths.put(d.key, p);
        return p;
    }

    private String compute(Doc d, int depth) {
        if (d.stripped) {
            Doc inst = ref(d, "m_PrefabInstance");
            Node c = d.body().get("m_CorrespondingSourceObject");
            if (inst == null) return "?";
            String at = path(inst, depth + 1);
            Prefabs.Target t = c == null || c.guid() == null || nesting > 12 ? null : prefabs.target(c.guid(), c.fileId());
            return t == null || !t.known() ? at : Prefabs.join(at, t.path());
        }
        Doc o = owner(d);
        if (o == null) {
            String n = d.body().str("m_Name");
            return n == null || n.isEmpty() ? d.type() : n;
        }
        if (o != d) return path(o, depth + 1);
        Doc par = parent(o);
        return par == null ? name(o) : path(par, depth + 1) + "/" + name(o);
    }

    String name(Doc owner) {
        if (owner.classId == 1) {
            String n = owner.body().str("m_Name");
            return n == null || n.isEmpty() ? "(unnamed)" : n;
        }
        // The root's name override wins; the root is the only object Unity always writes a name for.
        for (Overrides.Mod m : Overrides.of(owner)) if (m.path().equals("m_Name") && isRoot(m)) return m.value();
        Source.Asset a = prefabs.assetOf(Overrides.sourceGuid(owner));
        return a == null ? "(missing prefab)" : a.name();
    }

    private boolean isRoot(Overrides.Mod m) {
        Prefabs.Target t = prefabs.target(m.guid(), m.target());
        return t.known() && t.path().isEmpty() || !t.known() && !prefabs.isModel(m.guid());
    }
}
