package com.byteplugins.unitydiff.core;

import com.byteplugins.unitydiff.core.Change.Component;
import com.byteplugins.unitydiff.core.Change.Field;
import com.byteplugins.unitydiff.core.Change.Kind;
import com.byteplugins.unitydiff.core.Change.Obj;
import com.byteplugins.unitydiff.core.Change.Quiet;
import com.byteplugins.unitydiff.core.Change.Raw;
import com.byteplugins.unitydiff.core.Change.State;
import com.byteplugins.unitydiff.core.Change.Status;
import com.byteplugins.unitydiff.core.UnityFile.Doc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Compares two revisions of a scene or prefab.
 *
 * <p>Every reported change claims the lines it explains. Whatever is left of a changed document after removing
 * the claimed lines has to read the same on both sides; any difference is reported as {@link Raw}. That way a
 * gap in the rules shows up in the result instead of disappearing.
 */
public final class SceneDiff {
    /** Everything the comparison found. */
    public static final class Result {
        public final List<Obj> objects = new ArrayList<>();
        public final List<Raw> raw = new ArrayList<>();
        /** The documents were written in another order. */
        public boolean reordered;
        /** One side is missing, so this is a new or deleted file. */
        public boolean wholeFile;
        /** Lines whose value is the same but which are wrapped or quoted differently. */
        public int layoutLines;
        /** Git conflict markers were committed into one of the sides. */
        public boolean conflictMarkers;
    }

    private static final Set<String> BOILERPLATE = Set.of("m_ObjectHideFlags", "m_CorrespondingSourceObject", "m_PrefabInstance", "m_PrefabAsset",
            "m_GameObject", "m_EditorHideFlags", "m_Script", "m_EditorClassIdentifier", "serializedVersion", "m_Father", "m_Children",
            "m_Component", "m_LocalEulerAnglesHint", "m_RootOrder", "m_PrefabParentObject", "m_PrefabInternal");
    private static final Set<String> LINKS = Set.of("m_CorrespondingSourceObject", "m_PrefabInstance", "m_PrefabAsset", "m_PrefabParentObject", "m_PrefabInternal");
    private static final int MAX_ELEMENT_ROWS = 60;

    private final UnityFile a, b;
    private final Prefabs pa, pb;
    private final Scene sa, sb;
    private final Values va, vb;
    private final Scripts ca, cb;
    private final BitSet claimedA = new BitSet(), claimedB = new BitSet();
    /** Nodes that have a row of their own. */
    private final Set<Node> shown = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Doc> added = new LinkedHashSet<>(), removed = new LinkedHashSet<>();
    private final Map<String, Obj> objects = new LinkedHashMap<>();
    private final Result result = new Result();

    private SceneDiff(UnityFile a, UnityFile b, Source sourceA, Source sourceB) {
        this.a = a;
        this.b = b;
        pa = new Prefabs(sourceA);
        pb = new Prefabs(sourceB);
        sa = new Scene(a, pa, 0);
        sb = new Scene(b, pb, 0);
        va = new Values(sa);
        vb = new Values(sb);
        ca = new Scripts(sourceA);
        cb = new Scripts(sourceB);
    }

    /** Either text may be null when the file does not exist on that side. */
    public static Result compare(String before, String after, Source beforeSource, Source afterSource) {
        Lines shared = new Lines();
        return compare(before == null ? null : UnityFile.parse(before, shared), after == null ? null : UnityFile.parse(after, shared), beforeSource, afterSource);
    }

    /** Either file may be null when it does not exist on that side. */
    public static Result compare(UnityFile before, UnityFile after, Source beforeSource, Source afterSource) {
        SceneDiff d = new SceneDiff(before == null ? UnityFile.empty() : before, after == null ? UnityFile.empty() : after, beforeSource, afterSource);
        d.result.wholeFile = before == null || after == null;
        d.run();
        return d.result;
    }

    private void run() {
        List<Doc[]> changed = new ArrayList<>();
        List<String> orderA = new ArrayList<>(), orderB = new ArrayList<>();
        for (Doc x : a.docs.values()) {
            Doc y = b.docs.get(x.key);
            if (y == null || y.classId != x.classId) removed.add(x);
            else {
                orderA.add(x.key);
                if (!x.sameText(y, b)) changed.add(new Doc[]{x, y});
            }
        }
        for (Doc y : b.docs.values()) {
            Doc x = a.docs.get(y.key);
            if (x == null || x.classId != y.classId) added.add(y);
            else orderB.add(y.key);
        }
        result.reordered = !orderA.equals(orderB);
        result.conflictMarkers = Arrays.stream(a.lines).anyMatch(Text::conflictMarker) || Arrays.stream(b.lines).anyMatch(Text::conflictMarker);
        if (!result.wholeFile) residual("", "", 0, a.preamble, 0, b.preamble);
        for (Doc d : removed) if (d.classId == 1 && !d.stripped || d.classId == 1001) object(d, false, Status.REMOVED);
        for (Doc d : added) if (d.classId == 1 && !d.stripped || d.classId == 1001) object(d, true, Status.ADDED);
        for (Doc d : removed) whole(d, false);
        for (Doc d : added) whole(d, true);
        for (Doc[] p : changed) {
            document(p[0], p[1]);
            residual(sb.path(p[1]), pb.typeOf(p[1]), p[0].start, p[0].end, p[1].start, p[1].end);
        }
        for (Obj o : objects.values()) {
            o.components.removeIf(c -> c.status == Status.CHANGED && c.fields.isEmpty());
            if (o.status == Status.CHANGED && o.kind == Kind.GAME_OBJECT && b.docs.get(o.key) != null) o.untouched = untouched(o, b.docs.get(o.key));
            if (o.status != Status.CHANGED || !o.components.isEmpty()) result.objects.add(o);
        }
    }

    // ---- objects

    private Obj object(Doc d, boolean after, Status status) {
        Scene s = after ? sb : sa;
        Doc owner = s.owner(d);
        Doc id = owner == null ? d : owner;
        return objects.computeIfAbsent((status == Status.REMOVED ? "-" : "") + id.key, k -> {
            Kind kind = id.classId == 1001 ? Kind.PREFAB_INSTANCE : id.classId == 1 ? Kind.GAME_OBJECT
                    : Names.SCENE_SETTINGS.contains(id.classId) || id.classId == Names.SCENE_ROOTS ? Kind.SCENE_SETTINGS : Kind.EMBEDDED_ASSET;
            Value src = id.classId == 1001 ? (after ? vb : va).of(id.body().get("m_SourcePrefab")) : null;
            return new Obj(k, kind, status, kind == Kind.SCENE_SETTINGS ? "" : s.path(id), src);
        });
    }

    private boolean isNew(Doc d, boolean after) {
        return d != null && (after ? added : removed).contains(d);
    }

    /** An added or removed document. Its lines need no claim: the whole document is the change. */
    private void whole(Doc d, boolean after) {
        Scene s = after ? sb : sa;
        Status status = after ? Status.ADDED : Status.REMOVED;
        Doc owner = s.owner(d);
        if (d.stripped) {
            // A stand-in for something inside a prefab instance; it only exists because another document points to it.
            if (owner == null || isNew(owner, after) && owner.classId == 1001) return;
            Doc inst = s.ref(d, "m_PrefabInstance");
            if (inst == null || isNew(inst, after)) return;
            Obj o = object(inst, after, Status.CHANGED);
            Component c = new Component(Status.CHANGED, d.classId, Names.className(d.classId), "");
            Field f = new Field(after ? State.ADDED : State.REMOVED, "", "", null, null, Quiet.BOOKKEEPING);
            place(f, after ? null : d.start, after ? null : d.end, after ? d.start : null, after ? d.end : null);
            c.fields.add(f);
            o.components.add(c);
            return;
        }
        boolean ownerNew = owner == null || isNew(owner, after);
        Obj o = ownerNew ? object(d, after, status) : object(owner, after, Status.CHANGED);
        Component c = new Component(status, d.classId, (after ? pb : pa).typeOf(d), "");
        c.lazy(() -> d.classId == 1001 ? overridesOf(d, after) : fieldsOf(d, after));
        if (d.classId == 1 && d == owner) o.components.add(0, c);
        else o.components.add(c);
    }

    private static void place(Field f, Integer os, Integer oe, Integer ns, Integer ne) {
        if (os != null) {
            f.oldStart = os;
            f.oldEnd = oe;
        }
        if (ns != null) {
            f.newStart = ns;
            f.newEnd = ne;
        }
    }

    private List<Field> fieldsOf(Doc d, boolean after) {
        Ctx c = new Ctx(d, d, null);
        for (Node.Entry e : d.body().entries) {
            if (BOILERPLATE.contains(e.key()) || e.key().equals("m_Name") && d.classId != 1) continue;
            one(c, e.key(), e.value(), after);
        }
        return c.out;
    }

    private List<Field> same(Doc d, List<Field> changed) {
        Ctx c = new Ctx(d, d, null);
        Set<String> paths = new HashSet<>();
        for (Field f : changed) paths.add(f.path);
        same(c, d.body(), "", paths);
        List<Field> out = new ArrayList<>();
        for (Field f : c.out) {
            Field s = new Field(State.SAME, f.path, f.label, f.after, f.after, null);
            place(s, null, null, f.newStart, f.newEnd);
            s.header = f.header;
            s.tooltip = f.tooltip;
            s.order = f.order;
            out.add(s);
        }
        return out;
    }

    private void same(Ctx c, Node n, String at, Set<String> changed) {
        for (Node.Entry e : n.entries) {
            String p = join(at, e.key());
            if (changed.contains(p) || at.isEmpty() && (hidden(p) || gone(c, p, true))) continue;
            if (changed.stream().anyMatch(o -> o.startsWith(p + "/"))) {
                if (e.value().kind == Node.Kind.MAP && !e.value().flow) same(c, e.value(), p, changed);
            } else if (e.value().kind != Node.Kind.MAP || e.value().flow || Values.isCurve(e.value()) || Values.isGradient(e.value())) {
                Field f = one(c, p, e.value(), true);
                Value r = p.equals("m_LocalRotation") ? angles(e.value(), n.get("m_LocalEulerAnglesHint")) : null;
                if (r != null) {
                    c.out.remove(f);
                    Field g = new Field(f.state, p, f.label, null, r, null);
                    place(g, null, null, f.newStart, f.newEnd);
                    c.out.add(g);
                }
            }
        }
    }

    private static Value angles(Node rotation, Node hint) {
        Double[] q = rotation.isRef() || !rotation.flow ? null : quaternion(rotation);
        return q == null ? null : angles(q, xyz(hint));
    }

    /** Components of a changed object that are the same on both sides. */
    private List<String> untouched(Obj o, Doc d) {
        Node l = d.classId == 1 && !d.stripped ? d.body().get("m_Component") : null;
        if (l == null) return List.of();
        List<String> out = new ArrayList<>();
        for (Node i : l.items) {
            Node r = i.get("component");
            Doc x = r == null ? null : b.doc(r.fileId());
            if (x != null && !added.contains(x) && a.docs.containsKey(x.key) && x.sameText(a.docs.get(x.key), a)) out.add(pb.typeOf(x));
        }
        return out;
    }

    private List<Field> overridesOf(Doc d, boolean after) {
        List<Field> out = new ArrayList<>();
        Values v = after ? vb : va;
        for (Overrides.Mod m : Overrides.of(d)) {
            String p = Overrides.slashed(m.path());
            Value x = m.ref().isRef() && m.ref().fileId() != 0 ? v.of(m.ref()) : Value.text(m.value());
            Field f = new Field(after ? State.OVERRIDE_ADDED : State.OVERRIDE_REMOVED, p, Names.label(p), after ? null : x, after ? x : null, null);
            place(f, after ? null : m.item().start, after ? null : m.item().end, after ? m.item().start : null, after ? m.item().end : null);
            out.add(f);
        }
        return out;
    }

    // ---- documents

    /** Where the fields of one document pair go, plus what is known about its script. */
    private final class Ctx {
        final Doc da, db;
        final List<Field> out;
        final boolean script;
        private Scripts.Schema schemaA, schemaB;
        private final int classId;
        private boolean read;
        /** Resolves the references of a document that is not part of the compared file. */
        Values values;

        /** For an object whose document cannot be read. */
        Ctx(int classId) {
            da = db = null;
            out = new ArrayList<>();
            script = false;
            this.classId = classId;
        }

        Ctx(Doc da, Doc db, List<Field> out) {
            this.da = da;
            this.db = db;
            this.out = out == null ? new ArrayList<>() : out;
            classId = db.classId;
            script = classId == 114;
        }

        private void read() {
            if (read) return;
            read = true;
            if (!script) return;
            schemaA = schema(ca, da);
            schemaB = schema(cb, db);
        }

        private Scripts.Schema schema(Scripts s, Doc d) {
            Node n = d.body().get("m_Script");
            String id = d.body().str("m_EditorClassIdentifier");
            String cls = id == null || id.isEmpty() ? null : id.substring(Math.max(id.lastIndexOf(':'), id.lastIndexOf('.')) + 1);
            return n == null ? null : s.of(n.guid(), cls);
        }

        Scripts.Lookup look(String path, boolean after) {
            read();
            Scripts.Schema s = after ? schemaB : schemaA;
            return s == null ? Scripts.Lookup.NOTHING : (after ? cb : ca).find(s, path);
        }

        int classId() {
            return classId;
        }
    }

    private void document(Doc x, Doc y) {
        if (y.classId == 1001) {
            instance(x, y);
            return;
        }
        Doc owner = sb.owner(y);
        Obj o = object(owner == null ? y : owner, true, isNew(owner, true) ? Status.ADDED : Status.CHANGED);
        Component c = new Component(Status.CHANGED, y.classId, pb.typeOf(y), "");
        o.components.add(c);
        Ctx ctx = new Ctx(x, y, c.fields);
        if (x.stripped != y.stripped) {
            Field f = new Field(State.CHANGED, "", "Prefab Link", Value.text(x.stripped ? "Linked" : "Unpacked"), Value.text(y.stripped ? "Linked" : "Unpacked"), null);
            place(f, x.start, x.start + 1, y.start, y.start + 1);
            c.fields.add(f);
            claim(f);
        }
        map(ctx, x.body(), y.body(), "", true);
        c.context(() -> same(y, c.fields));
        c.fields.sort(java.util.Comparator.comparingInt(f -> f.order < 0 ? Integer.MAX_VALUE : f.order));
    }

    private void claim(Field f) {
        if (f.oldStart >= 0) claimedA.set(f.oldStart, f.oldEnd);
        if (f.newStart >= 0) claimedB.set(f.newStart, f.newEnd);
    }

    private Field row(Ctx c, State state, String path, Value before, Value after, Node na, Node nb, Quiet quiet) {
        if (before != null && after != null && before.text().equals(after.text()) && na != null && nb != null && state != State.ORDER) {
            Value[] v = apart(before, after, na, nb);
            before = v[0];
            after = v[1];
        }
        Field f = new Field(state, path, Names.label(path), before, after, quiet);
        place(f, na == null ? null : na.start, na == null ? null : na.end, nb == null ? null : nb.start, nb == null ? null : nb.end);
        claim(f);
        if (na != null) shown.add(na);
        if (nb != null) shown.add(nb);
        c.out.add(f);
        return f;
    }

    /** A row must never look unchanged: fall back to the exact text when the short form hides the difference. */
    private static Value[] apart(Value before, Value after, Node na, Node nb) {
        Value folderA = withFolder(before), folderB = withFolder(after);
        return folderA.text().equals(folderB.text()) ? new Value[]{exact(before, na, nb), exact(after, nb, na)} : new Value[]{folderA, folderB};
    }

    /** Two assets of the same name are told apart by their folder. */
    private static Value withFolder(Value v) {
        if (v.parts().size() < 3) return v;
        String[] p = v.parts().get(2).split("/");
        return p.length < 2 ? v : new Value(v.type(), p[p.length - 2] + "/" + v.text(), v.parts());
    }

    private static Value exact(Value v, Node n, Node other) {
        String s;
        if (n.isRef() && other.isRef()) {
            s = v.text() + (n.fileId() != other.fileId() ? " #" + n.fileId() : n.guid() == null ? "" : " (" + n.guid().substring(0, Math.min(8, n.guid().length())) + "…)");
        } else {
            StringBuilder sb = new StringBuilder();
            differing(n, other, "", sb);
            s = sb.length() == 0 ? n.compact() : sb.toString();
        }
        return new Value(v.type(), s.length() > 400 ? s.substring(0, 400) + "…" : s, v.parts());
    }

    /** The parts of {@code n} that are not the same in {@code o}. */
    private static void differing(Node n, Node o, String at, StringBuilder sb) {
        if (n.sameAs(o)) return;
        if (n.kind == Node.Kind.MAP && o.kind == Node.Kind.MAP) {
            for (Node.Entry e : n.entries) {
                Node p = o.get(e.key());
                if (p == null) part(e.value(), join(at, e.key()), sb);
                else differing(e.value(), p, join(at, e.key()), sb);
            }
        } else if (n.kind == Node.Kind.SEQ && o.kind == Node.Kind.SEQ && n.items.size() == o.items.size()) {
            for (int i = 0; i < n.items.size(); i++) differing(n.items.get(i), o.items.get(i), join(at, "[" + i + "]"), sb);
        } else {
            part(n, at, sb);
        }
    }

    private static void part(Node n, String at, StringBuilder sb) {
        if (sb.length() > 0) sb.append(", ");
        if (!at.isEmpty()) sb.append(at).append(' ');
        sb.append(n.compact());
    }

    private static final java.util.regex.Pattern INDEX = java.util.regex.Pattern.compile("/\\[\\d+]");

    private Value show(Ctx c, String path, Node n, boolean after) {
        Value v = (c.values != null ? c.values : after ? vb : va).of(n);
        if (v == null || v.type() != Value.Type.NUMBER) return v;
        String bare = INDEX.matcher(path).replaceAll("");
        String e = Names.enumName(c.classId(), bare, v.parts().get(0));
        if (e == null && c.script) {
            Scripts.Lookup l = c.look(path, after);
            if (l.field() != null) {
                if (l.field().type().equals("bool")) return bool(v);
                e = (after ? cb : ca).enumName(l, v.parts().get(0));
            }
        }
        if (e != null) return new Value(Value.Type.ENUM, e, v.parts());
        String last = bare.substring(bare.lastIndexOf('/') + 1);
        if (last.equals("m_Enabled")) return bool(v);
        if (!c.script && (last.equals("m_IsActive") || last.equals("enabled") || last.equals("m_Fog") || last.equals("m_IsTrigger") || last.equals("m_Convex"))) return bool(v);
        return v;
    }

    private static Value bool(Value v) {
        String t = v.parts().get(0);
        return t.equals("0") || t.equals("1") ? new Value(Value.Type.BOOL, t.equals("1") ? "On" : "Off", v.parts()) : v;
    }

    /** Position, header and tooltip from the script, so a viewer can lay the fields out like the Inspector. */
    private void describe(Ctx c, Field f) {
        if (!c.script || f.path.isEmpty()) return;
        String top = f.path.contains("/") ? f.path.substring(0, f.path.indexOf('/')) : f.path;
        Scripts.Lookup l = c.look(top, true);
        if (l.field() == null) l = c.look(top, false);
        if (l.field() == null) return;
        f.order = l.order();
        f.header = l.owner().section(l.field());
        f.tooltip = l.field().tooltip();
    }

    /** A value that exists on one side only. */
    private Field one(Ctx c, String path, Node n, boolean after) {
        Value v = show(c, path, n, after);
        State st = after ? State.ADDED : State.REMOVED;
        Quiet q = null;
        String def = null;
        boolean eq = false;
        boolean element = path.endsWith("]");
        if (c.script && !element) {
            if (after) {
                Scripts.Lookup l = c.look(path, true);
                if (l.field() != null) {
                    st = State.SCRIPT_ADDED;
                    Scripts.Default d = cb.compare(l, n);
                    if (d != null) {
                        def = d.shown();
                        eq = d.equal();
                    }
                }
            } else if (c.da != c.db && c.look(path, true).absent()) {
                st = State.SCRIPT_REMOVED;
            }
        } else if (!element && c.da != c.db && c.classId() != 21) {
            // Unity writes every field of its own components, so a field only appears or goes when the engine version changes.
            q = Quiet.UNITY_UPGRADE;
        }
        Field f = row(c, st, path, after ? null : v, after ? v : null, after ? null : n, after ? n : null, q);
        f.scriptDefault = def;
        f.equalsDefault = eq;
        describe(c, f);
        return f;
    }

    private void map(Ctx c, Node x, Node y, String at, boolean top) {
        Map<String, Node> mx = index(x), my = index(y);
        List<String> kx = new ArrayList<>(mx.keySet()), ky = new ArrayList<>(my.keySet());
        kx.retainAll(my.keySet());
        ky.retainAll(mx.keySet());
        Set<String> done = new HashSet<>();
        if (c.script) renames(c, mx, my, at, done);
        for (Map.Entry<String, Node> e : mx.entrySet()) {
            String k = e.getKey();
            if (done.contains(k)) continue;
            Node nx = e.getValue(), ny = my.get(k);
            if (ny == null) one(c, join(at, k), nx, false);
            else if (!top || !special(c, k, nx, ny)) node(c, nx, ny, join(at, k));
        }
        for (Map.Entry<String, Node> e : my.entrySet()) {
            if (!mx.containsKey(e.getKey()) && !done.contains(e.getKey())) one(c, join(at, e.getKey()), e.getValue(), true);
        }
        if (!kx.equals(ky)) order(c, at, x, y, Quiet.ORDER);
    }

    private static Map<String, Node> index(Node n) {
        Map<String, Node> m = new LinkedHashMap<>();
        for (Node.Entry e : n.entries) {
            String k = e.key();
            for (int i = 2; m.containsKey(k); i++) k = e.key() + "#" + i;
            m.put(k, e.value());
        }
        return m;
    }

    private void renames(Ctx c, Map<String, Node> mx, Map<String, Node> my, String at, Set<String> done) {
        for (Map.Entry<String, Node> e : my.entrySet()) {
            if (mx.containsKey(e.getKey())) continue;
            Scripts.Lookup l = c.look(join(at, e.getKey()), true);
            if (l.field() == null) continue;
            for (String old : l.field().formerNames()) {
                Node nx = mx.get(old);
                if (nx == null || my.containsKey(old) || !done.add(old)) continue;
                done.add(e.getKey());
                Field f = row(c, State.SCRIPT_RENAMED, join(at, e.getKey()), show(c, join(at, old), nx, false), show(c, join(at, e.getKey()), e.getValue(), true), nx, e.getValue(), null);
                f.formerLabel = Names.label(join(at, old));
                describe(c, f);
                break;
            }
        }
    }

    private static String join(String at, String k) {
        return at.isEmpty() ? k : at + "/" + k;
    }

    private Field order(Ctx c, String path, Node x, Node y, Quiet q) {
        return row(c, State.ORDER, path, null, null, x, y, q);
    }

    private void node(Ctx c, Node x, Node y, String path) {
        if (x.sameAs(y)) {
            if (!sameLines(x, y)) row(c, State.CHANGED, path, show(c, path, x, false), show(c, path, y, true), x, y, Quiet.FORMATTING);
            return;
        }
        boolean atomic = Values.isCurve(y) || Values.isGradient(y) || x.flow && !x.isEmptySeq() || y.flow && !y.isEmptySeq();
        if (!atomic && x.kind == Node.Kind.MAP && y.kind == Node.Kind.MAP) map(c, x, y, path, false);
        else if (x.kind == Node.Kind.SEQ && y.kind == Node.Kind.SEQ && !(x.flow && y.flow)) seq(c, x, y, path);
        else leaf(c, x, y, path);
    }

    private boolean sameLines(Node x, Node y) {
        return normalLines(a, x.start, x.end).equals(normalLines(b, y.start, y.end));
    }

    private void leaf(Ctx c, Node x, Node y, String path) {
        String last = path.substring(path.lastIndexOf('/') + 1);
        Quiet q = null;
        if (noise(x, y)) q = Quiet.PRECISION;
        else if (derived(c.classId(), path)) q = Quiet.DERIVED;
        else if (last.equals("serializedVersion") || path.equals("m_EditorClassIdentifier")) q = Quiet.UNITY_UPGRADE;
        else if (LINKS.contains(path)) q = Quiet.BOOKKEEPING;
        Field f = row(c, State.CHANGED, path, show(c, path, x, false), show(c, path, y, true), x, y, q);
        describe(c, f);
    }

    static boolean derived(int classId, String path) {
        return classId == 205 && (path.equals("m_Size") || path.startsWith("m_LocalReferencePoint")) || path.equals("m_RootOrder");
    }

    /** Same shape, and every number that differs is float noise. */
    private static boolean noise(Node x, Node y) {
        if (x.kind != y.kind) return false;
        if (x.isScalar()) return !x.quoted && !y.quoted && Num.noise(x.text, y.text);
        if (x.entries.size() != y.entries.size() || x.items.size() != y.items.size()) return false;
        for (int i = 0; i < x.entries.size(); i++) {
            if (!x.entries.get(i).key().equals(y.entries.get(i).key()) || !noise(x.entries.get(i).value(), y.entries.get(i).value())) return false;
        }
        for (int i = 0; i < x.items.size(); i++) if (!noise(x.items.get(i), y.items.get(i))) return false;
        return true;
    }

    // ---- lists

    /** Elements that carry their own name: material properties, dictionary pairs and managed references. */
    private static Map<String, Node> keyed(int classId, Node l) {
        Map<String, Node> m = new LinkedHashMap<>();
        for (Node i : l.items) {
            if (i.kind != Node.Kind.MAP || i.flow || i.entries.isEmpty()) return null;
            String k;
            if (i.entries.size() == 1 && classId == 21) k = i.entries.get(0).key();
            else if (i.get("rid") != null) k = "rid " + i.str("rid");
            else if (i.entries.size() == 2 && i.get("first") != null && i.get("second") != null) k = i.get("first").compact();
            else return null;
            if (m.put(k, i) != null) return null;
        }
        return m;
    }

    private void seq(Ctx c, Node x, Node y, String path) {
        if (x.items.isEmpty() != y.items.isEmpty()) {
            // The key line itself changes between "key: []" and "key:".
            claimedA.set(x.start);
            claimedB.set(y.start);
        }
        Map<String, Node> kx = keyed(c.classId(), x), ky = keyed(c.classId(), y);
        if (kx != null && ky != null && !(x.items.isEmpty() && y.items.isEmpty())) {
            for (Map.Entry<String, Node> e : kx.entrySet()) {
                Node o = ky.get(e.getKey());
                if (o == null) element(c, join(path, e.getKey()), e.getValue(), false);
                else if (e.getValue().entries.size() == 1) node(c, e.getValue().entries.get(0).value(), o.entries.get(0).value(), join(path, e.getKey()));
                else node(c, e.getValue(), o, join(path, e.getKey()));
            }
            for (Map.Entry<String, Node> e : ky.entrySet()) if (!kx.containsKey(e.getKey())) element(c, join(path, e.getKey()), e.getValue(), true);
            List<String> ox = new ArrayList<>(kx.keySet()), oy = new ArrayList<>(ky.keySet());
            ox.retainAll(ky.keySet());
            oy.retainAll(kx.keySet());
            if (!ox.equals(oy)) order(c, path, x, y, Quiet.ORDER);
            return;
        }
        List<String> tx = tokens(x), ty = tokens(y);
        List<String> qx = new ArrayList<>(tx), qy = new ArrayList<>(ty);
        qx.sort(null);
        qy.sort(null);
        if (qx.equals(qy) && !tx.equals(ty)) {
            describe(c, order(c, path, x, y, null));
            return;
        }
        List<Align.Pair> pairs = Align.pairs(tx, ty);
        long differing = pairs.stream().filter(p -> p.a() < 0 || p.b() < 0 || !tx.get(p.a()).equals(ty.get(p.b()))).count();
        boolean plain = x.items.stream().allMatch(i -> i.isScalar() || i.flow) && y.items.stream().allMatch(i -> i.isScalar() || i.flow);
        if (plain && differing > MAX_ELEMENT_ROWS) {
            Value before = new Value(Value.Type.LIST, x.items.size() + " elements", List.of(Integer.toString(x.items.size())));
            Value after = new Value(Value.Type.LIST, y.items.size() + " elements, " + differing + " changed", List.of(Integer.toString(y.items.size())));
            describe(c, row(c, State.CHANGED, path, before, after, x, y, derived(c.classId(), path) ? Quiet.DERIVED : null));
            return;
        }
        for (Align.Pair p : pairs) {
            if (p.a() < 0) element(c, path + "/[" + p.b() + "]", y.items.get(p.b()), true);
            else if (p.b() < 0) element(c, path + "/[" + p.a() + "]", x.items.get(p.a()), false);
            else node(c, x.items.get(p.a()), y.items.get(p.b()), path + "/[" + p.b() + "]");
        }
    }

    private void element(Ctx c, String path, Node n, boolean after) {
        Value v = show(c, path, c.classId() == 21 && n.entries.size() == 1 && !n.flow ? n.entries.get(0).value() : n, after);
        describe(c, row(c, after ? State.ADDED : State.REMOVED, path, after ? null : v, after ? v : null, after ? null : n, after ? n : null, null));
    }

    private static List<String> tokens(Node l) {
        List<String> t = new ArrayList<>(l.items.size());
        for (Node i : l.items) t.add(i.compact());
        return t;
    }

    // ---- hierarchy

    /** Fields of Unity's own types that mean something other than their raw value. Returns true when handled. */
    private boolean special(Ctx c, String key, Node x, Node y) {
        int cls = c.classId();
        if (cls == 1 && key.equals("m_Component")) {
            refs(c, key, x, y, "component");
            settle(c, key, x, y, null);
            return true;
        }
        if ((cls == 4 || cls == 224) && key.equals("m_Children") || cls == Names.SCENE_ROOTS && key.equals("m_Roots")) {
            refs(c, key, x, y, null);
            settle(c, key, x, y, null);
            return true;
        }
        if ((cls == 4 || cls == 224) && key.equals("m_Father")) {
            if (!x.sameAs(y)) parent(c, x, y);
            return true;
        }
        if ((cls == 4 || cls == 224) && key.equals("m_LocalRotation")) {
            if (!x.sameAs(y)) rotation(c, x, y, c.da.body().get("m_LocalEulerAnglesHint"), c.db.body().get("m_LocalEulerAnglesHint"));
            return true;
        }
        if ((cls == 4 || cls == 224) && key.equals("m_LocalEulerAnglesHint")) {
            // The rotation row covers the hint; alone it is only the way the Inspector writes the same angle.
            if (!x.sameAs(y)) row(c, State.CHANGED, key, va.of(x), vb.of(y), x, y, noise(x, y) ? Quiet.PRECISION : Quiet.DERIVED);
            return true;
        }
        return false;
    }

    private void parent(Ctx c, Node x, Node y) {
        Doc px = a.doc(x.fileId()), py = b.doc(y.fileId());
        Value vx = Value.text(px == null ? "(root)" : sa.path(px)), vy = Value.text(py == null ? "(root)" : sb.path(py));
        row(c, State.CHANGED, "m_Father", vx, vy, x, y, null);
    }

    private static Double[] quaternion(Node n) {
        Double[] q = {Num.parse(n.str("x")), Num.parse(n.str("y")), Num.parse(n.str("z")), Num.parse(n.str("w"))};
        for (Double d : q) if (d == null) return null;
        return q;
    }

    private static boolean sameRotation(Double[] p, Double[] q) {
        double dot = 0, np = 0, nq = 0;
        for (int i = 0; i < 4; i++) {
            dot += p[i] * q[i];
            np += p[i] * p[i];
            nq += q[i] * q[i];
        }
        return np > 0 && nq > 0 && Math.abs(dot) / Math.sqrt(np * nq) > 1 - 4e-11;
    }

    /** The angles the Inspector shows: Unity's own hint when it describes this rotation, computed ones otherwise. */
    private static Value angles(Double[] q, String[] hint) {
        double[] e = Num.euler(q[0], q[1], q[2], q[3]);
        if (hint != null) {
            Double hx = Num.parse(hint[0]), hy = Num.parse(hint[1]), hz = Num.parse(hint[2]);
            if (hx != null && hy != null && hz != null) {
                double rx = Math.toRadians(hx) / 2, ry = Math.toRadians(hy) / 2, rz = Math.toRadians(hz) / 2;
                double cx = Math.cos(rx), sx = Math.sin(rx), cy = Math.cos(ry), sy = Math.sin(ry), cz = Math.cos(rz), sz = Math.sin(rz);
                double x = cy * sx * cz + sy * cx * sz, y = sy * cx * cz - cy * sx * sz, z = cy * cx * sz - sy * sx * cz, w = cy * cx * cz + sy * sx * sz;
                double dot = Math.abs(x * q[0] + y * q[1] + z * q[2] + w * q[3]) / Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
                if (dot > 1 - 1e-6) return Values.vector(List.of(hint));
            }
        }
        return Values.vector(List.of(Num.show(e[0]), Num.show(e[1]), Num.show(e[2])));
    }

    private static String[] xyz(Node n) {
        return n == null || n.str("x") == null || n.str("y") == null || n.str("z") == null ? null : new String[]{n.str("x"), n.str("y"), n.str("z")};
    }

    private void rotation(Ctx c, Node x, Node y, Node hx, Node hy) {
        Double[] p = quaternion(x), q = quaternion(y);
        if (p == null || q == null) {
            leaf(c, x, y, "m_LocalRotation");
            return;
        }
        Value before = angles(p, xyz(hx)), after = angles(q, xyz(hy));
        if (before.text().equals(after.text())) {
            // The hint is rounded; the computed angles may still tell the two apart.
            before = angles(p, null);
            after = angles(q, null);
        }
        row(c, State.CHANGED, "m_LocalRotation", before, after, x, y, noise(x, y) || sameRotation(p, q) ? Quiet.PRECISION : null);
    }

    /** Component, child and root lists. An entry whose object is reported elsewhere needs no row of its own. */
    private void refs(Ctx c, String key, Node x, Node y, String field) {
        Map<Long, Node> mx = ids(x, field), my = ids(y, field);
        if (mx.size() != x.items.size() || my.size() != y.items.size()) {
            node(c, x, y, key);
            return;
        }
        if (x.items.isEmpty() != y.items.isEmpty()) {
            claimedA.set(x.start);
            claimedB.set(y.start);
        }
        for (Map.Entry<Long, Node> e : mx.entrySet()) if (!my.containsKey(e.getKey())) link(c, key, e.getKey(), e.getValue(), false);
        for (Map.Entry<Long, Node> e : my.entrySet()) if (!mx.containsKey(e.getKey())) link(c, key, e.getKey(), e.getValue(), true);
        List<Long> ox = new ArrayList<>(mx.keySet()), oy = new ArrayList<>(my.keySet());
        ox.retainAll(my.keySet());
        oy.retainAll(mx.keySet());
        if (ox.equals(oy)) return;
        List<String> tx = new ArrayList<>(), ty = new ArrayList<>(), moved = new ArrayList<>();
        ox.forEach(i -> tx.add(i.toString()));
        oy.forEach(i -> ty.add(i.toString()));
        int[] m = Align.match(tx, ty);
        for (int i = 0; i < m.length; i++) {
            Doc d = m[i] >= 0 ? null : b.doc(ox.get(i));
            if (m[i] < 0) moved.add(d == null ? "?" : key.equals("m_Component") ? pb.typeOf(d) : sb.path(d).substring(sb.path(d).lastIndexOf('/') + 1));
        }
        Field f = row(c, State.ORDER, key, null, new Value(Value.Type.LIST, String.join(", ", moved), moved), x, y, null);
        f.order = -1;
    }

    /**
     * Closes a list whose elements were compared one by one. Elements on a {@code [..]} line share that line, so a
     * claimed one would hide its neighbours: whatever is neither equal on the other side nor shown in a row is
     * reported raw.
     */
    private void settle(Ctx c, String key, Node x, Node y, Quiet order) {
        if (shown.contains(x)) return;
        boolean flow = x.flow && !x.items.isEmpty() || y.flow && !y.items.isEmpty();
        if (order == null && (!flow || x.sameAs(y) && x.flow == y.flow)) return;
        settle(c, x, y, a, claimedA, false);
        settle(c, y, x, b, claimedB, true);
        Field f = new Field(State.ORDER, key, Names.label(key), null, null, order != null ? order : Quiet.FORMATTING);
        place(f, x.start, x.end, y.start, y.end);
        c.out.add(f);
    }

    private void settle(Ctx c, Node l, Node other, UnityFile f, BitSet claimed, boolean after) {
        Map<String, Integer> there = new HashMap<>();
        for (Node i : other.items) there.merge(i.compact(), 1, Integer::sum);
        if (l.flow) claimed.set(l.start, l.end);
        else claimed.set(l.start);
        for (Node i : l.items) {
            if (there.merge(i.compact(), -1, Integer::sum) >= 0) {
                claimed.set(i.start, i.end);
            } else if (l.flow && !shown.contains(i)) {
                List<String> text = List.of(i.compact());
                result.raw.add(new Raw(sb.path(c.db), pb.typeOf(c.db), after ? c.db.start : i.start, after ? i.start : c.da.start, after ? List.of() : text, after ? text : List.of()));
            }
        }
    }

    private static Map<Long, Node> ids(Node l, String field) {
        Map<Long, Node> m = new LinkedHashMap<>();
        for (Node i : l.items) {
            Node r = field == null ? i : i.get(field);
            if (r != null && r.isRef()) m.put(r.fileId(), i);
        }
        return m;
    }

    private void link(Ctx c, String key, long id, Node item, boolean after) {
        UnityFile here = after ? b : a, there = after ? a : b;
        Doc d = here.doc(id), other = there.doc(id);
        boolean told = d != null && (isNew(d, after) || other != null && !sameParent(after ? other : d, after ? d : other));
        if (told) {
            shown.add(item);
            if (after) claimedB.set(item.start, item.end);
            else claimedA.set(item.start, item.end);
            return;
        }
        Value v = Value.text(d == null ? "Missing (" + id + ")" : (after ? sb : sa).path(d));
        row(c, after ? State.ADDED : State.REMOVED, key, after ? null : v, after ? v : null, after ? null : item, after ? item : null, d == null ? Quiet.BOOKKEEPING : null);
    }

    private boolean sameParent(Doc x, Doc y) {
        Node p = parentRef(x), q = parentRef(y);
        return p == null || q == null || p.fileId() == q.fileId();
    }

    private static Node parentRef(Doc d) {
        if (d.classId == 1001) {
            Node m = Overrides.modification(d);
            return m == null ? null : m.get("m_TransformParent");
        }
        return d.body().get("m_Father");
    }

    // ---- prefab instances

    private void instance(Doc x, Doc y) {
        Obj o = object(y, true, Status.CHANGED);
        Component own = new Component(Status.CHANGED, 1001, "PrefabInstance", "");
        Ctx c = new Ctx(x, y, own.fields);
        o.components.add(own);
        Map<String, Node> bx = index(x.body()), by = index(y.body());
        Node mx = bx.remove("m_Modification"), my = by.remove("m_Modification");
        for (String k : bx.keySet()) {
            if (by.containsKey(k)) node(c, bx.get(k), by.get(k), k);
            else one(c, k, bx.get(k), false);
        }
        for (String k : by.keySet()) if (!bx.containsKey(k)) one(c, k, by.get(k), true);
        if (mx == null || my == null) {
            if (mx != null) one(c, "m_Modification", mx, false);
            if (my != null) one(c, "m_Modification", my, true);
            return;
        }
        Map<String, Node> ix = index(mx), iy = index(my);
        for (String k : ix.keySet()) {
            Node nx = ix.get(k), ny = iy.get(k);
            if (ny == null) one(c, k, nx, false);
            else if (k.equals("m_Modifications")) continue;
            else if (k.equals("m_TransformParent")) {
                if (!nx.sameAs(ny)) parent(c, nx, ny);
            } else if (k.equals("m_AddedGameObjects") || k.equals("m_AddedComponents")) additions(c, k, nx, ny);
            else if (k.equals("m_RemovedComponents") || k.equals("m_RemovedGameObjects")) removals(c, k, nx, ny);
            else node(c, nx, ny, k);
        }
        for (String k : iy.keySet()) if (!ix.containsKey(k)) one(c, k, iy.get(k), true);
        Node lx = ix.get("m_Modifications"), ly = iy.get("m_Modifications");
        if (lx != null && ly != null) overrides(o, c, x, y, lx, ly);
    }

    private void additions(Ctx c, String key, Node x, Node y) {
        if (x.items.isEmpty() != y.items.isEmpty()) {
            claimedA.set(x.start);
            claimedB.set(y.start);
        }
        Map<Long, Node> mx = ids(x, "addedObject"), my = ids(y, "addedObject");
        if (mx.size() != x.items.size() || my.size() != y.items.size()) {
            node(c, x, y, key);
            return;
        }
        for (Map.Entry<Long, Node> e : mx.entrySet()) {
            Node n = my.get(e.getKey());
            if (n == null) link(c, key, e.getKey(), e.getValue(), false);
            else if (!n.sameAs(e.getValue())) {
                Doc d = b.doc(e.getKey());
                boolean index = e.getValue().get("targetCorrespondingSourceObject") != null && e.getValue().get("targetCorrespondingSourceObject").sameAs(n.get("targetCorrespondingSourceObject"));
                Value v = Value.text(d == null ? "?" : sb.path(d));
                String was = e.getValue().str("insertIndex"), now = n.str("insertIndex");
                if (index) row(c, State.ORDER, key, Value.text(v.text() + " @" + was), Value.text(v.text() + " @" + now), e.getValue(), n, null);
                else node(c, e.getValue(), n, key + "/" + v.text());
                shown.add(e.getValue());
                shown.add(n);
            }
        }
        for (Map.Entry<Long, Node> e : my.entrySet()) if (!mx.containsKey(e.getKey())) link(c, key, e.getKey(), e.getValue(), true);
        List<Long> ox = new ArrayList<>(mx.keySet()), oy = new ArrayList<>(my.keySet());
        ox.retainAll(my.keySet());
        oy.retainAll(mx.keySet());
        settle(c, key, x, y, ox.equals(oy) ? null : Quiet.ORDER);
    }

    private void removals(Ctx c, String key, Node x, Node y) {
        if (x.sameAs(y)) {
            settle(c, key, x, y, null);
            return;
        }
        if (x.items.isEmpty() != y.items.isEmpty()) {
            claimedA.set(x.start);
            claimedB.set(y.start);
        }
        List<String> tx = tokens(x), ty = tokens(y);
        for (int i = 0; i < tx.size(); i++) if (!ty.contains(tx.get(i))) removal(c, key, x.items.get(i), false);
        for (int i = 0; i < ty.size(); i++) if (!tx.contains(ty.get(i))) removal(c, key, y.items.get(i), true);
        List<String> ox = new ArrayList<>(tx), oy = new ArrayList<>(ty);
        ox.retainAll(ty);
        oy.retainAll(tx);
        settle(c, key, x, y, ox.equals(oy) ? null : Quiet.ORDER);
    }

    private void removal(Ctx c, String key, Node n, boolean after) {
        Value v = null;
        if (n.isRef() && n.guid() != null) {
            Prefabs.Target t = (after ? pb : pa).target(n.guid(), n.fileId());
            if (t.known()) v = Value.text((t.path().isEmpty() ? "(root)" : t.path()) + (t.classId() == 1 ? "" : " (" + t.type() + ")"));
        }
        if (v == null) v = (after ? vb : va).of(n);
        row(c, after ? State.OVERRIDE_ADDED : State.OVERRIDE_REMOVED, key, after ? null : v, after ? v : null, after ? null : n, after ? n : null, null);
    }

    /** One property of one object inside the prefab, with the components of a vector gathered together. */
    private static final class Group {
        final long target;
        final String guid, base;
        final Map<String, Overrides.Mod[]> parts = new TreeMap<>();

        Group(long target, String guid, String base) {
            this.target = target;
            this.guid = guid;
            this.base = base;
        }
    }

    private static final Set<String> VECTOR_PARTS = Set.of("x", "y", "z", "w", "r", "g", "b", "a");
    private static final String HINT = "hint.";

    private void overrides(Obj o, Ctx own, Doc x, Doc y, Node lx, Node ly) {
        List<Overrides.Mod> x1 = Overrides.of(x), y1 = Overrides.of(y);
        if (x1.isEmpty() != y1.isEmpty()) {
            claimedA.set(lx.start);
            claimedB.set(ly.start);
        }
        Map<String, List<Overrides.Mod>> mx = byKey(x1), my = byKey(y1);
        Map<String, Group> groups = new LinkedHashMap<>();
        Set<String> keys = new LinkedHashSet<>(mx.keySet());
        keys.addAll(my.keySet());
        for (String k : keys) {
            List<Overrides.Mod> p = mx.getOrDefault(k, List.of()), q = my.getOrDefault(k, List.of());
            Overrides.Mod u = p.isEmpty() ? null : p.get(p.size() - 1), v = q.isEmpty() ? null : q.get(q.size() - 1);
            if (p.size() == q.size() && u != null && u.sameValue(v)) {
                boolean same = true;
                for (int i = 0; i < p.size(); i++) same &= p.get(i).sameValue(q.get(i));
                if (same) continue;
            }
            if (u != null && v != null && u.sameValue(v)) {
                // The same property is listed twice and only a copy that has no effect differs.
                for (int i = 0; i < Math.max(p.size(), q.size()); i++) row(own, State.CHANGED, Overrides.slashed(u.path()), null, null, i < p.size() ? p.get(i).item() : null, i < q.size() ? q.get(i).item() : null, Quiet.BOOKKEEPING);
                continue;
            }
            for (int i = 0; i < p.size() - 1; i++) if (shown.add(p.get(i).item())) claimedA.set(p.get(i).item().start, p.get(i).item().end);
            for (int i = 0; i < q.size() - 1; i++) if (shown.add(q.get(i).item())) claimedB.set(q.get(i).item().start, q.get(i).item().end);
            Overrides.Mod any = v != null ? v : u;
            String base = any.path(), part = "";
            int dot = base.lastIndexOf('.');
            if (dot > 0 && VECTOR_PARTS.contains(base.substring(dot + 1))) {
                part = base.substring(dot + 1);
                base = base.substring(0, dot);
                if (base.equals("m_LocalEulerAnglesHint")) {
                    base = "m_LocalRotation";
                    part = HINT + part;
                }
            }
            String fb = base;
            groups.computeIfAbsent(any.target() + "|" + any.guid() + "|" + base, g -> new Group(any.target(), any.guid(), fb)).parts.put(part, new Overrides.Mod[]{u, v});
        }
        Map<String, Component> comps = new LinkedHashMap<>();
        for (Group g : groups.values()) override(o, comps, g, mx, my);
        untouched(o, y, groups.values());
        List<String> ox = new ArrayList<>(mx.keySet()), oy = new ArrayList<>(my.keySet());
        ox.retainAll(my.keySet());
        oy.retainAll(mx.keySet());
        settle(own, "m_Modifications", lx, ly, ox.equals(oy) ? null : Quiet.ORDER);
        if (x1.size() != lx.items.size() || y1.size() != ly.items.size()) {
            // Entries without a target or path cannot be keyed; leave their lines to the raw report.
            return;
        }
    }

    private static Map<String, List<Overrides.Mod>> byKey(List<Overrides.Mod> l) {
        Map<String, List<Overrides.Mod>> m = new LinkedHashMap<>();
        for (Overrides.Mod o : l) m.computeIfAbsent(o.key(), k -> new ArrayList<>()).add(o);
        return m;
    }

    /** What the instance ends up with for one property: its override, else the prefab's value, else null. */
    private Node effective(Map<String, List<Overrides.Mod>> mods, Prefabs p, Group g, String path) {
        List<Overrides.Mod> l = mods.get(g.target + "|" + g.guid + "|" + path);
        if (l != null) {
            Overrides.Mod m = l.get(l.size() - 1);
            return Overrides.node(m);
        }
        return p.value(g.guid, g.target, path);
    }

    private void override(Obj o, Map<String, Component> comps, Group g, Map<String, List<Overrides.Mod>> mx, Map<String, List<Overrides.Mod>> my) {
        Prefabs.Target t = pb.target(g.guid, g.target);
        if (!t.known()) t = pa.target(g.guid, g.target);
        int cls = t.classId() != 0 ? t.classId() : Names.guessClass(g.base);
        String type = t.type() != null ? t.type() : cls != 0 ? Names.className(cls) : "?";
        boolean known = t.known();
        String child = t.path();
        Component c = comps.computeIfAbsent(g.target + "|" + type, k -> {
            Component n = new Component(Status.CHANGED, cls, type, child);
            n.childUnknown = !known;
            n.context(() -> inherited(g.target, g.guid, cls, n.fields, mx, my));
            o.components.add(n);
            return n;
        });
        boolean onlyNew = true, onlyOld = true, noise = true, same = true, guessed = false;
        boolean hintOnly = g.parts.keySet().stream().allMatch(k -> k.startsWith(HINT));
        for (Map.Entry<String, Overrides.Mod[]> e : g.parts.entrySet()) {
            Overrides.Mod u = e.getValue()[0], v = e.getValue()[1];
            onlyNew &= u == null;
            onlyOld &= v == null;
            if (e.getKey().startsWith(HINT) && !hintOnly) continue;
            String path = (u != null ? u : v).path();
            Node p = effective(mx, pa, g, path), q = effective(my, pb, g, path);
            boolean eq = p != null && q != null && equalValue(p, q);
            if (eq && (Prefabs.assumed(p) || Prefabs.assumed(q))) {
                eq = false;
                guessed = true;
            }
            same &= eq;
            noise &= eq || !guessed && p != null && q != null && p.isScalar() && q.isScalar() && Num.noise(p.text, q.text);
        }
        State st = onlyNew ? State.OVERRIDE_ADDED : onlyOld ? State.OVERRIDE_REMOVED : State.OVERRIDE_CHANGED;
        Value before, after;
        Quiet quiet = same ? Quiet.SAME_AS_PREFAB : noise ? Quiet.PRECISION : hintOnly || derived(cls, g.base) ? Quiet.DERIVED : null;
        if (g.base.equals("m_LocalRotation")) {
            Double[] p = rotation(mx, pa, g), q = rotation(my, pb, g);
            before = p == null ? Value.UNKNOWN_PREFAB : angles(p, hint(mx, pa, g));
            after = q == null ? Value.UNKNOWN_PREFAB : angles(q, hint(my, pb, g));
            if (quiet == null && p != null && q != null && sameRotation(p, q)) quiet = Quiet.PRECISION;
            if (p == null) before = partial(mx, pa, g);
            if (q == null) after = partial(my, pb, g);
        } else {
            before = shown(mx, pa, g, cls, va);
            after = shown(my, pb, g, cls, vb);
        }
        if (guessed) {
            if (onlyNew) before = Value.UNKNOWN_PREFAB;
            else after = Value.UNKNOWN_PREFAB;
        }
        String path = Overrides.slashed(g.base);
        if (before.text().equals(after.text()) && quiet == null) {
            Value folderA = withFolder(before), folderB = withFolder(after);
            boolean told = !folderA.text().equals(folderB.text());
            before = told ? folderA : precise(before, mx, pa, g);
            after = told ? folderB : precise(after, my, pb, g);
        }
        Field f = new Field(st, path, Names.label(path), before, after, quiet);
        for (Overrides.Mod[] m : g.parts.values()) {
            if (m[0] != null) {
                Node n = m[0].item();
                claimedA.set(n.start, n.end);
                shown.add(n);
                if (f.oldStart < 0 || n.start < f.oldStart) place(f, n.start, n.end, null, null);
            }
            if (m[1] != null) {
                Node n = m[1].item();
                claimedB.set(n.start, n.end);
                shown.add(n);
                if (f.newStart < 0 || n.start < f.newStart) place(f, null, null, n.start, n.end);
            }
        }
        c.fields.add(f);
    }

    /** Components next to the changed ones on the prefab's root object. */
    private void untouched(Obj o, Doc y, java.util.Collection<Group> groups) {
        Set<Doc> touched = Collections.newSetFromMap(new IdentityHashMap<>());
        Prefabs.Origin root = null;
        long rootId = 0;
        String rootGuid = null;
        for (Group g : groups) {
            Prefabs.Origin e = pb.origin(g.guid, g.target);
            if (e.doc() == null) continue;
            touched.add(e.doc());
            if (root != null || !pb.target(g.guid, g.target).path().isEmpty()) continue;
            root = e;
            rootId = g.target;
            rootGuid = g.guid;
        }
        if (root == null) return;
        Prefabs.Origin before = pa.origin(rootGuid, rootId);
        if (before.doc() == null || !sameLayers(before.layers(), root.layers())) return;
        Node removals = Overrides.modification(y).get("m_RemovedComponents");
        if (removals != null) for (Node i : removals.items) if (i.isRef() && i.guid() != null) touched.add(pb.origin(i.guid(), i.fileId()).doc());
        Doc go = new Scene(root.file(), pb, 1).owner(root.doc());
        Node l = go == null ? null : go.body().get("m_Component");
        if (l == null) return;
        List<String> same = new ArrayList<>(), changed = new ArrayList<>();
        for (Node i : l.items) {
            Node r = i.get("component");
            Doc d = r == null ? null : root.file().doc(r.fileId());
            if (d == null || touched.contains(d)) continue;
            Doc was = before.file().docs.get(d.key);
            (was != null && d.sameText(was, before.file()) ? same : changed).add(pb.typeOf(d));
        }
        o.untouched = same;
        o.changedInPrefab = changed;
    }

    private static boolean sameLayers(List<Prefabs.Layer> p, List<Prefabs.Layer> q) {
        if (p.size() != q.size()) return false;
        for (int i = 0; i < p.size(); i++) if (!Arrays.equals(p.get(i).file().lines, q.get(i).file().lines)) return false;
        return true;
    }

    /** A value an instance ends up with, and the node it came from. */
    private record Effective(Field field, Node node) {}

    private record Over(Node node, Values values) {}

    /** The fields of an object inside a prefab that this file did not change, with the values the instance has on each side. */
    private List<Field> inherited(long target, String guid, int cls, List<Field> changed, Map<String, List<Overrides.Mod>> mx, Map<String, List<Overrides.Mod>> my) {
        Set<String> paths = new HashSet<>();
        for (Field f : changed) paths.add(f.path);
        Prefabs.Origin p = pa.origin(guid, target), q = pb.origin(guid, target);
        Map<String, Effective> x = effective(p, target, guid, cls, paths, mx, false), y = effective(q, target, guid, cls, paths, my, true);
        List<Field> out = new ArrayList<>();
        for (Map.Entry<String, Effective> e : y.entrySet()) {
            Field f = e.getValue().field;
            Effective was = x.get(e.getKey());
            Value before = was != null ? was.field.after : p.doc() == null && q.doc() != null ? Value.UNKNOWN_PREFAB : null, after = f.after;
            if (was != null) {
                Node n = was.node, m = e.getValue().node;
                if (n.sameAs(m) || equalValue(n, m)) before = after;
                else if (before.text().equals(after.text())) {
                    Value[] v = apart(before, after, n, m);
                    before = v[0];
                    after = v[1];
                }
            }
            out.add(context(f, before, after));
        }
        Ctx now = q.doc() == null ? null : new Ctx(q.doc(), q.doc(), null);
        for (Map.Entry<String, Effective> e : x.entrySet()) {
            String k = e.getKey(), top = k.contains("/") ? k.substring(0, k.indexOf('/')) : k;
            // A field the script no longer has is not something the prefab changed.
            if (y.containsKey(k) || now != null && gone(now, top, true)) continue;
            out.add(context(e.getValue().field, e.getValue().field.after, now == null && p.doc() != null ? Value.UNKNOWN_PREFAB : null));
        }
        return out;
    }

    private static Field context(Field f, Value before, Value after) {
        Field s = new Field(State.SAME, f.path, f.label, before, after, null);
        s.header = f.header;
        s.tooltip = f.tooltip;
        s.order = f.order;
        return s;
    }

    private Map<String, Effective> effective(Prefabs.Origin o, long target, String guid, int cls, Set<String> changed, Map<String, List<Overrides.Mod>> mods, boolean after) {
        Prefabs p = after ? pb : pa;
        Map<String, Over> over = new LinkedHashMap<>();
        for (Prefabs.Layer l : o.layers()) {
            Values v = new Values(new Scene(l.file(), p, 1));
            for (Overrides.Mod m : l.mods()) over.put(Overrides.slashed(m.path()), new Over(Overrides.node(m), v));
        }
        for (List<Overrides.Mod> l : mods.values()) {
            Overrides.Mod m = l.get(l.size() - 1);
            if (m.target() == target && m.guid().equals(guid)) over.put(Overrides.slashed(m.path()), new Over(Overrides.node(m), after ? vb : va));
        }
        Map<String, Effective> out = new LinkedHashMap<>();
        Ctx c = o.doc() == null ? new Ctx(cls) : new Ctx(o.doc(), o.doc(), null);
        Set<String> used = new HashSet<>();
        if (o.doc() != null) walk(c, new Values(new Scene(o.file(), p, 1)), o.doc().body(), "", over, used, changed, after, out);
        // Overrides of fields the prefab does not store: new list elements, new script fields, everything on a model.
        Map<String, Node> rest = new LinkedHashMap<>();
        Map<String, Values> from = new HashMap<>();
        for (Map.Entry<String, Over> e : over.entrySet()) {
            String k = e.getKey(), top = k.contains("/") ? k.substring(0, k.indexOf('/')) : k;
            if (used.contains(k) || gone(c, top, after)) continue;
            int slash = k.lastIndexOf('/');
            boolean part = slash > 0 && VECTOR_PARTS.contains(k.substring(slash + 1));
            String base = part ? k.substring(0, slash) : k;
            from.put(base, e.getValue().values);
            if (part) rest.computeIfAbsent(base, b -> new Node(Node.Kind.MAP, true, "", false, 0, 0)).entries.add(new Node.Entry(k.substring(slash + 1), e.getValue().node));
            else rest.put(base, e.getValue().node);
        }
        for (Map.Entry<String, Node> e : rest.entrySet()) {
            String k = e.getKey();
            if (hidden(k) || changed.stream().anyMatch(s -> k.equals(s) || k.startsWith(s + "/"))) continue;
            e.getValue().entries.sort(java.util.Comparator.comparingInt(n -> "xyzwrgba".indexOf(n.key())));
            keep(c, from.get(k), k, e.getValue(), rest.get("m_LocalEulerAnglesHint"), after, out);
        }
        return out;
    }

    /** Left over in the file from a field the script no longer has. */
    private static boolean gone(Ctx c, String field, boolean after) {
        return c.script && !field.equals("m_Enabled") && c.look(field, after).absent();
    }

    private static boolean hidden(String path) {
        return BOILERPLATE.contains(path) || path.equals("m_Name");
    }

    private void walk(Ctx c, Values v, Node n, String at, Map<String, Over> over, Set<String> used, Set<String> changed, boolean after, Map<String, Effective> out) {
        if (n.kind == Node.Kind.SEQ) {
            Over size = over.get(at + "/Size");
            Double d = size == null ? null : Num.parse(size.node.text);
            int count = d == null ? n.items.size() : Math.min(n.items.size(), d.intValue());
            for (int i = 0; i < n.items.size(); i++) {
                String p = at + "/[" + i + "]";
                if (i < count) value(c, v, n.items.get(i), p, null, over, used, changed, after, out);
                else over.keySet().stream().filter(k -> k.equals(p) || k.startsWith(p + "/")).forEach(used::add);
            }
            return;
        }
        for (Node.Entry e : n.entries) {
            String p = join(at, e.key());
            if (at.isEmpty() && (hidden(p) || gone(c, p, after))) over.keySet().stream().filter(k -> k.equals(p) || k.startsWith(p + "/")).forEach(used::add);
            else value(c, v, e.value(), p, n.get("m_LocalEulerAnglesHint"), over, used, changed, after, out);
        }
    }

    private void value(Ctx c, Values v, Node n, String p, Node hint, Map<String, Over> over, Set<String> used, Set<String> changed, boolean after, Map<String, Effective> out) {
        if (changed.contains(p)) return;
        Over o = over.get(p);
        if (o != null) {
            used.add(p);
            keep(c, o.values, p, o.node, null, after, out);
            return;
        }
        boolean inner = over.keySet().stream().anyMatch(k -> k.startsWith(p + "/")) || changed.stream().anyMatch(k -> k.startsWith(p + "/"));
        boolean unit = n.kind != Node.Kind.MAP || n.flow || Values.isCurve(n) || Values.isGradient(n);
        if (n.kind == Node.Kind.MAP && n.flow && !n.isRef()) keep(c, v, p, merged(n, p, over, used), hint == null ? null : merged(hint, "m_LocalEulerAnglesHint", over, used), after, out);
        else if (n.isScalar() || unit && !inner) keep(c, v, p, n, null, after, out);
        else walk(c, v, n, p, over, used, changed, after, out);
    }

    private static Node merged(Node n, String p, Map<String, Over> over, Set<String> used) {
        Node m = new Node(Node.Kind.MAP, true, "", false, n.start, n.end);
        for (Node.Entry e : n.entries) {
            Over o = over.get(p + "/" + e.key());
            if (o != null) used.add(p + "/" + e.key());
            m.entries.add(o == null ? e : new Node.Entry(e.key(), o.node));
        }
        return m;
    }

    private void keep(Ctx c, Values v, String p, Node n, Node hint, boolean after, Map<String, Effective> out) {
        c.values = v;
        Value r = p.equals("m_LocalRotation") ? angles(n, hint) : null;
        Field f = new Field(State.SAME, p, Names.label(p), null, r != null ? r : show(c, p, n, after), null);
        describe(c, f);
        out.put(p, new Effective(f, n));
    }

    private static boolean equalValue(Node p, Node q) {
        if (p.isRef() && q.isRef()) return p.fileId() == q.fileId() && (p.fileId() == 0 || p.guid() != null && p.guid().equals(q.guid()));
        return p.isScalar() && q.isScalar() && Num.equal(p.text, q.text);
    }

    private Value partial(Map<String, List<Overrides.Mod>> mods, Prefabs p, Group g) {
        List<String> parts = new ArrayList<>();
        for (String k : List.of("x", "y", "z", "w")) {
            Node n = effective(mods, p, g, g.base + "." + k);
            parts.add(n == null ? null : n.text);
        }
        return parts.stream().allMatch(java.util.Objects::isNull) ? Value.UNKNOWN_PREFAB : Values.vector(parts);
    }

    private Double[] rotation(Map<String, List<Overrides.Mod>> mods, Prefabs p, Group g) {
        Double[] q = new Double[4];
        String[] k = {"x", "y", "z", "w"};
        for (int i = 0; i < 4; i++) {
            Node n = effective(mods, p, g, "m_LocalRotation." + k[i]);
            if (n == null || (q[i] = Num.parse(n.text)) == null) return null;
        }
        return q;
    }

    private String[] hint(Map<String, List<Overrides.Mod>> mods, Prefabs p, Group g) {
        String[] h = new String[3], k = {"x", "y", "z"};
        for (int i = 0; i < 3; i++) {
            Node n = effective(mods, p, g, "m_LocalEulerAnglesHint." + k[i]);
            if (n == null) return null;
            h[i] = n.text;
        }
        return h;
    }

    private static boolean local(Node n) {
        return n.isRef() && n.fileId() != 0 && n.guid() == null;
    }

    /** A reference without a guid means the file it is written in: this one, or the prefab the value is inherited from. */
    private Values owner(Map<String, List<Overrides.Mod>> mods, Prefabs p, Group g, Values own) {
        if (mods.containsKey(g.target + "|" + g.guid + "|" + g.base)) return own;
        Prefabs.Origin o = p.origin(g.guid, g.target);
        UnityFile f = o.file();
        for (Prefabs.Layer l : o.layers()) if (l.mods().stream().anyMatch(m -> m.path().equals(g.base))) f = l.file();
        return f == null ? own : new Values(new Scene(f, p, 1));
    }

    private Value shown(Map<String, List<Overrides.Mod>> mods, Prefabs p, Group g, int cls, Values values) {
        if (g.parts.containsKey("")) {
            Node n = effective(mods, p, g, g.base);
            if (n == null) return Value.UNKNOWN_PREFAB;
            Value v = local(n) ? owner(mods, p, g, values).of(n) : values.of(n);
            if (v.type() != Value.Type.NUMBER) return v;
            String bare = INDEX.matcher(Overrides.slashed(g.base)).replaceAll("");
            String e = Names.enumName(cls, bare, n.text);
            return e != null ? new Value(Value.Type.ENUM, e, v.parts()) : bare.equals("m_IsActive") || bare.equals("m_Enabled") ? bool(v) : v;
        }
        boolean color = g.parts.keySet().stream().anyMatch(k -> "rgba".contains(k));
        List<String> parts = new ArrayList<>();
        boolean any = false, all = true;
        for (String k : color ? List.of("r", "g", "b", "a") : List.of("x", "y", "z", "w")) {
            Node n = effective(mods, p, g, g.base + "." + k);
            if (n == null && !color && (k.equals("w") || k.equals("z")) && !g.parts.containsKey(k)) continue;
            any |= n != null;
            all &= n != null;
            parts.add(n == null ? null : n.text);
        }
        if (!any) return Value.UNKNOWN_PREFAB;
        return color && all ? Values.color(parts) : Values.vector(parts);
    }

    private Value precise(Value v, Map<String, List<Overrides.Mod>> mods, Prefabs p, Group g) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Overrides.Mod[]> e : g.parts.entrySet()) {
            Overrides.Mod any = e.getValue()[0] != null ? e.getValue()[0] : e.getValue()[1];
            Node n = effective(mods, p, g, any.path());
            if (sb.length() > 0) sb.append(", ");
            if (!e.getKey().isEmpty()) sb.append(e.getKey()).append(' ');
            sb.append(n == null ? "prefab" : n.compact());
        }
        return new Value(v.type(), sb.toString(), v.parts());
    }

    // ---- completeness

    /** A line as YAML sees it: wrapped flow maps joined, list dash, indentation and quotes around the value dropped. */
    private record Logical(String text, int start, int end) {}

    private static List<Logical> logical(UnityFile f, int from, int to, BitSet claimed) {
        List<Logical> out = new ArrayList<>();
        for (int i = from; i < to; i++) {
            if (claimed.get(i)) continue;
            int start = i;
            String s = normal(f.lines[i]);
            while (open(s) && i + 1 < to && !claimed.get(i + 1)) s += " " + f.lines[++i].strip();
            out.add(new Logical(unquote(s), start, i + 1));
        }
        return out;
    }

    private static boolean open(String s) {
        int b = s.lastIndexOf('{');
        return b >= 0 && s.indexOf('}', b) < 0 && (b == 0 || s.charAt(b - 1) == ' ');
    }

    private static String unquote(String s) {
        int c = s.indexOf(": ");
        int v = c < 0 ? 0 : c + 2;
        int e = s.length() - 1;
        return e > v && (s.charAt(v) == '\'' || s.charAt(v) == '"') && s.charAt(e) == s.charAt(v) ? s.substring(0, v) + s.substring(v + 1, e) : s.stripTrailing();
    }

    private static String normal(String s) {
        int i = 0;
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '-' && (i + 1 == s.length() || s.charAt(i + 1) == ' '))) i++;
        return s.substring(i);
    }

    private static List<String> normalLines(UnityFile f, int from, int to) {
        List<String> out = new ArrayList<>();
        for (int i = from; i < to; i++) out.add(normal(f.lines[i]));
        return out;
    }

    private static List<String> unclaimed(UnityFile f, int from, int to, BitSet claimed) {
        List<String> out = new ArrayList<>();
        for (int i = from; i < to; i++) if (!claimed.get(i)) out.add(normal(f.lines[i]));
        return out;
    }

    private void residual(String path, String type, int fromA, int toA, int fromB, int toB) {
        if (unclaimed(a, fromA, toA, claimedA).equals(unclaimed(b, fromB, toB, claimedB))) return;
        List<Logical> x = logical(a, fromA, toA, claimedA), y = logical(b, fromB, toB, claimedB);
        int[] m = Align.match(x.stream().map(Logical::text).toList(), y.stream().map(Logical::text).toList());
        int i = 0, j = 0;
        while (i < x.size() || j < y.size()) {
            List<String> del = new ArrayList<>(), add = new ArrayList<>();
            int oldLine = i < x.size() ? x.get(i).start : toA, newLine = j < y.size() ? y.get(j).start : toB;
            while (i < x.size() && m[i] < 0) del.addAll(Arrays.asList(a.lines).subList(x.get(i).start, x.get(i++).end));
            int stop = i < x.size() ? m[i] : y.size();
            while (j < stop) add.addAll(Arrays.asList(b.lines).subList(y.get(j).start, y.get(j++).end));
            if (!del.isEmpty() || !add.isEmpty()) result.raw.add(new Raw(path, type, oldLine, newLine, del, add));
            if (i < x.size() && !sameLines(x.get(i), y.get(j))) result.layoutLines++;
            i++;
            j++;
        }
    }

    private boolean sameLines(Logical p, Logical q) {
        return normalLines(a, p.start, p.end).equals(normalLines(b, q.start, q.end));
    }
}
