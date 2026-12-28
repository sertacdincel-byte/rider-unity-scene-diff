package com.byteplugins.unitydiff.core;

import com.byteplugins.unitydiff.core.UnityFile.Doc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Looks through prefab files, nested prefabs and variants on one side of the diff. */
final class Prefabs {
    private static final int MAX_DEPTH = 12;
    /** Fixed ids Unity gives the root of an imported model. */
    static final long MODEL_ROOT_OBJECT = 919132149155446097L;
    private static final int ASSUMED = -7;
    static final long MODEL_ROOT_TRANSFORM = -8679921383154817045L;

    /** An object inside a prefab; {@code path} is empty for the prefab's root object. */
    record Target(int classId, String type, String path, boolean known) {}

    private final Source source;
    private final Map<String, Optional<UnityFile>> files = new HashMap<>();
    private final Map<String, Target> targets = new HashMap<>();
    private final Map<String, Optional<Located>> located = new HashMap<>();
    private final Map<Doc, Map<String, Overrides.Mod>> mods = new HashMap<>();

    Prefabs(Source source) {
        this.source = source;
    }

    UnityFile file(String guid) {
        if (guid == null) return null;
        return files.computeIfAbsent(guid, g -> {
            Source.Asset a = source.asset(g);
            if (a == null || !a.exists() || !a.path().endsWith(".prefab")) return Optional.empty();
            String t = source.text(a.path());
            return t == null || !UnityFile.isUnityYaml(t) ? Optional.empty() : Optional.of(UnityFile.parse(t));
        }).orElse(null);
    }

    Source.Asset assetOf(String guid) {
        return guid == null ? null : source.asset(guid);
    }

    boolean exact() {
        return source.exact();
    }

    boolean isModel(String guid) {
        Source.Asset a = guid == null ? null : source.asset(guid);
        return a != null && switch (a.extension()) {
            case "fbx", "obj", "blend", "dae", "max", "ma", "mb", "glb", "gltf" -> true;
            default -> false;
        };
    }

    /** Where an id of prefab {@code guid} lives: its own document, or an instance that nests it. */
    private record Located(UnityFile file, Doc doc, Doc instance, String innerGuid, long innerId) {}

    private Located locate(String guid, long id, int depth) {
        String k = guid + ":" + id;
        Optional<Located> hit = located.get(k);
        if (hit != null) return hit.orElse(null);
        Located l = search(guid, id, depth);
        located.put(k, Optional.ofNullable(l));
        return l;
    }

    private Located search(String guid, long id, int depth) {
        UnityFile f = depth > MAX_DEPTH ? null : file(guid);
        if (f == null) return null;
        Doc d = f.doc(id);
        if (d != null) {
            if (!d.stripped) return new Located(f, d, null, null, 0);
            Node corr = d.body().get("m_CorrespondingSourceObject");
            Node inst = d.body().get("m_PrefabInstance");
            if (corr == null || inst == null || corr.guid() == null) return null;
            return new Located(f, d, f.doc(inst.fileId()), corr.guid(), corr.fileId());
        }
        // An object of a nested prefab that this file never mentions: its id is the inner id xor the instance id.
        Located model = null;
        for (Doc i : f.docs.values()) {
            if (i.classId != 1001) continue;
            String g = Overrides.sourceGuid(i);
            if (g == null) continue;
            long inner = (id ^ i.fileId) & Long.MAX_VALUE;
            if (isModel(g)) {
                if (index(i).values().stream().anyMatch(m -> m.target() == inner || (m.target() & Long.MAX_VALUE) == inner)) model = new Located(f, null, i, g, inner);
            } else if (locate(g, inner, depth + 1) != null) {
                return new Located(f, null, i, g, inner);
            }
        }
        return model;
    }

    private Map<String, Overrides.Mod> index(Doc instance) {
        return mods.computeIfAbsent(instance, d -> {
            Map<String, Overrides.Mod> m = new HashMap<>();
            for (Overrides.Mod o : Overrides.of(d)) m.put(o.key(), o);
            return m;
        });
    }

    /** True for a value that was not read from the project; it may be shown but never proves "same as prefab". */
    static boolean assumed(Node n) {
        return n.start == ASSUMED;
    }

    /** The override entry or plain value an instance of {@code guid} inherits; null when it cannot be read. */
    Node value(String guid, long id, String path) {
        return !source.exact() && !isModel(guid) ? null : value(guid, id, path, 0);
    }

    private Node value(String guid, long id, String path, int depth) {
        // What Unity's importer normally gives a model's root. An import script may change it: see assumed.
        if (id == MODEL_ROOT_OBJECT && isModel(guid)) {
            String v = switch (path) {
                case "m_IsActive" -> "1";
                case "m_Layer", "m_StaticEditorFlags" -> "0";
                case "m_TagString" -> "Untagged";
                default -> null;
            };
            return v == null ? null : Node.scalar(v, false, ASSUMED, ASSUMED);
        }
        Located l = depth > MAX_DEPTH ? null : locate(guid, id, depth);
        if (l == null) return null;
        if (l.innerGuid == null) return Overrides.find(l.doc.body(), path);
        if (l.instance != null) {
            Overrides.Mod m = index(l.instance).get(l.innerId + "|" + l.innerGuid + "|" + path);
            if (m != null) return m.ref().isRef() && m.ref().fileId() != 0 ? m.ref() : Node.scalar(m.value(), false, 0, 0);
        }
        return value(l.innerGuid, l.innerId, path, depth + 1);
    }

    /** Overrides one nesting level puts on an object, with the file they stand in. */
    record Layer(UnityFile file, List<Overrides.Mod> mods) {}

    /** The document an object inside a prefab is stored in, null when unreadable, and the overrides on it, innermost first. */
    record Origin(UnityFile file, Doc doc, List<Layer> layers) {}

    Origin origin(String guid, long id) {
        List<Layer> layers = new ArrayList<>();
        if (!source.exact()) return new Origin(null, null, layers);
        for (int depth = 0; depth <= MAX_DEPTH; depth++) {
            Located l = isModel(guid) ? null : locate(guid, id, depth);
            if (l == null) break;
            if (l.innerGuid == null) return new Origin(l.file, l.doc, layers);
            if (l.instance != null) {
                List<Overrides.Mod> m = new ArrayList<>();
                for (Overrides.Mod o : index(l.instance).values()) if (o.target() == l.innerId && o.guid().equals(l.innerGuid)) m.add(o);
                layers.add(0, new Layer(l.file, m));
            }
            guid = l.innerGuid;
            id = l.innerId;
        }
        return new Origin(null, null, layers);
    }

    Target target(String guid, long id) {
        String k = guid + ":" + id;
        Target t = targets.get(k);
        if (t == null) targets.put(k, t = target(guid, id, 0));
        return t;
    }

    private Target target(String guid, long id, int depth) {
        if (isModel(guid)) {
            if (id == MODEL_ROOT_OBJECT) return new Target(1, "GameObject", "", true);
            if (id == MODEL_ROOT_TRANSFORM) return new Target(4, "Transform", "", true);
            return new Target(0, null, "", false);
        }
        Located l = depth > MAX_DEPTH ? null : locate(guid, id, depth);
        if (l == null) return new Target(0, null, "", false);
        if (l.innerGuid == null) return new Target(l.doc.classId, typeOf(l.doc), path(guid, l.file, l.doc, depth), true);
        Target in = target(l.innerGuid, l.innerId, depth + 1);
        String at = l.instance == null ? "" : path(guid, l.file, l.instance, depth);
        return new Target(in.classId, in.type, join(at, in.path), in.known);
    }

    static String join(String a, String b) {
        return a.isEmpty() ? b : b.isEmpty() ? a : a + "/" + b;
    }

    /** Path below the prefab root. */
    private String path(String guid, UnityFile f, Doc d, int depth) {
        String p = new Scene(f, this, depth + 1).path(d);
        int slash = p.indexOf('/');
        return slash < 0 ? "" : p.substring(slash + 1);
    }

    String typeOf(Doc d) {
        if (d.classId != 114) return d.type();
        Node s = d.body().get("m_Script");
        String n = scriptName(s == null ? null : s.guid(), d.body().str("m_EditorClassIdentifier"), s);
        return n == null ? "MonoBehaviour" : n;
    }

    String scriptName(String guid, String classIdentifier, Node ref) {
        if (classIdentifier != null && !classIdentifier.isEmpty()) {
            String n = classIdentifier.substring(classIdentifier.lastIndexOf(':') + 1);
            return n.substring(n.lastIndexOf('.') + 1);
        }
        Source.Asset a = guid == null ? null : source.asset(guid);
        if (a != null) return a.name();
        return guid == null ? null : "Script " + guid.substring(0, Math.min(8, guid.length())) + "…";
    }
}
