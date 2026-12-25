package com.bytelab.unitydiff.core;

import com.bytelab.unitydiff.core.Change.Component;
import com.bytelab.unitydiff.core.Change.Field;
import com.bytelab.unitydiff.core.Change.Obj;
import com.bytelab.unitydiff.core.Change.Quiet;
import com.bytelab.unitydiff.core.Change.State;
import com.bytelab.unitydiff.core.Change.Status;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Rules of the comparison on small invented files. Run by build.ps1 -Check; needs no test library. */
public final class CoreTest {
    private static int failures;
    private static String current = "";

    private static final String HEAD = "%YAML 1.1\n%TAG !u! tag:unity3d.com,2011:\n";
    private static final String SCRIPT = guid('a'), PREFAB = guid('b'), INNER = guid('c'), MODEL = guid('d');

    private static String guid(char c) {
        return String.valueOf(c).repeat(32);
    }

    /** A project made of a few in-memory files. */
    private static final class Project implements Source {
        final Map<String, String> guids = new HashMap<>(), files = new HashMap<>();

        Project put(String guid, String path, String text) {
            if (guid != null) guids.put(guid, path);
            files.put(path, text);
            return this;
        }

        @Override
        public Asset asset(String guid) {
            String p = guids.get(guid);
            return p == null ? null : new Asset(p, files.containsKey(p));
        }

        @Override
        public String text(String path) {
            return files.get(path);
        }

        @Override
        public List<String> named(String fileName) {
            return files.keySet().stream().filter(p -> p.endsWith("/" + fileName)).toList();
        }
    }

    private static String object(long id, String name, long transform, long... more) {
        StringBuilder s = new StringBuilder("--- !u!1 &" + id + "\nGameObject:\n  m_Component:\n  - component: {fileID: " + transform + "}\n");
        for (long m : more) s.append("  - component: {fileID: ").append(m).append("}\n");
        return s + "  m_Name: " + name + "\n  m_IsActive: 1\n";
    }

    private static String transform(long id, long object, long parent, String position, long... children) {
        StringBuilder s = new StringBuilder("--- !u!4 &" + id + "\nTransform:\n  m_GameObject: {fileID: " + object + "}\n  m_LocalRotation: {x: 0, y: 0, z: 0, w: 1}\n  m_LocalPosition: " + position + "\n");
        s.append(children.length == 0 ? "  m_Children: []\n" : "  m_Children:\n");
        for (long c : children) s.append("  - {fileID: ").append(c).append("}\n");
        return s + "  m_Father: {fileID: " + parent + "}\n";
    }

    private static String behaviour(String fields) {
        return HEAD + object(1, "Root", 2, 3) + transform(2, 1, 0, "{x: 0, y: 0, z: 0}")
                + "--- !u!114 &3\nMonoBehaviour:\n  m_GameObject: {fileID: 1}\n  m_Enabled: 1\n  m_Script: {fileID: 11500000, guid: " + SCRIPT + ", type: 3}\n" + fields;
    }

    private static String mod(long target, String guid, String path, String value) {
        return "    - target: {fileID: " + target + ", guid: " + guid + ",\n        type: 3}\n      propertyPath: " + path + "\n      value: " + value + "\n      objectReference: {fileID: 0}\n";
    }

    private static String instance(long id, String guid, String mods) {
        return "--- !u!1001 &" + id + "\nPrefabInstance:\n  m_Modification:\n    m_TransformParent: {fileID: 0}\n"
                + (mods.isEmpty() ? "    m_Modifications: []\n" : "    m_Modifications:\n" + mods) + "    m_RemovedComponents: []\n  m_SourcePrefab: {fileID: 100100000, guid: " + guid + ", type: 3}\n";
    }

    private static SceneDiff.Result diff(String a, String b, Source s) {
        return diff(a, b, s, s);
    }

    private static SceneDiff.Result diff(String a, String b, Source sa, Source sb) {
        return SceneDiff.compare(a, b, sa, sb);
    }

    private static List<Field> fields(SceneDiff.Result r) {
        List<Field> out = new ArrayList<>();
        for (Obj o : r.objects) for (Component c : o.components) if (c.status == Status.CHANGED) out.addAll(c.fields());
        return out;
    }

    private static Field field(SceneDiff.Result r, String path) {
        for (Field f : fields(r)) if (f.path.equals(path)) return f;
        check(false, "no row for " + path);
        return new Field(State.CHANGED, path, "", null, null, null);
    }

    private static Component component(SceneDiff.Result r, String type) {
        for (Obj o : r.objects) for (Component c : o.components) if (c.type.equals(type)) return c;
        throw new IllegalStateException("no component " + type);
    }

    private static Field unchanged(Component c, String path) {
        for (Field f : c.unchanged()) if (f.path.equals(path)) return f;
        return null;
    }

    private static void check(boolean ok, String what) {
        if (ok) return;
        failures++;
        System.out.println("FAILED " + current + ": " + what);
    }

    private static void same(Object want, Object have) {
        check(Objects.equals(want, have), "expected <" + want + "> but got <" + have + ">");
    }

    private static void clean(SceneDiff.Result r) {
        check(r.raw.isEmpty(), "unexplained lines " + r.raw);
    }

    private static void test(String name, Runnable body) {
        current = name;
        try {
            body.run();
        } catch (RuntimeException e) {
            failures++;
            System.out.println("FAILED " + name + ": " + e);
            e.printStackTrace(System.out);
        }
    }

    private static Project script(String body) {
        return new Project().put(SCRIPT, "Assets/Mover.cs", body);
    }

    /** An element of an instance list; the added object's id is the target's plus 1000. */
    private static String entry(boolean added, long target, int index) {
        String ref = "{fileID: " + target + ", guid: " + PREFAB + ", type: 3}";
        return added ? "{targetCorrespondingSourceObject: " + ref + ", insertIndex: " + index + ", addedObject: {fileID: " + (target + 1000) + "}}" : ref;
    }

    private static String list(String key, boolean flow, List<String> items) {
        if (items.isEmpty()) return "    " + key + ": []\n";
        if (flow) return "    " + key + ": [" + String.join(", ", items) + "]\n";
        StringBuilder s = new StringBuilder("    " + key + ":\n");
        for (String i : items) {
            s.append("    - ").append(i.startsWith("{target") ? i.substring(1, i.length() - 1).replace(", insertIndex", "\n      insertIndex").replace(", unknownKey", "\n      unknownKey").replace(", addedObject", "\n      addedObject") : i).append('\n');
        }
        return s.toString();
    }

    private static SceneDiff.Result listDiff(String key, boolean flowA, boolean flowB, Source s, List<String> x, List<String> y) {
        String base = instance(7, PREFAB, mod(22, PREFAB, "m_Layer", "1")).replace("    m_RemovedComponents: []\n", "%");
        return diff(HEAD + base.replace("%", list(key, flowA, x)), HEAD + base.replace("%", list(key, flowB, y)), s);
    }

    /** Rows that report an element; the lists here name objects that are missing from the file, which is bookkeeping. */
    private static int visible(SceneDiff.Result r) {
        return (int) fields(r).stream().filter(f -> f.quiet == null || f.quiet == Quiet.BOOKKEEPING).count();
    }

    public static void main(String[] args) {
        test("parser", () -> {
            UnityFile f = UnityFile.parse(HEAD + "--- !u!114 &5\nMonoBehaviour:\n  text: 'it''s\n\n    two'\n  escaped: \"a\\u0041\\n\"\n  folded: one\n    two\n  ref: {fileID: 1, guid: abc,\n    type: 3}\n"
                    + "  list:\n  - a: 1\n    b: 2\n  - - x\n    - y\n  none: []\n  last:\n");
            Node n = f.doc(5).body();
            same("it's\ntwo", n.str("text"));
            same("aA\n", n.str("escaped"));
            same("one two", n.str("folded"));
            same("3", n.get("ref").str("type"));
            same("[{a: 1, b: 2}, [x, y]]", n.get("list").compact());
            check(n.get("none").isEmptySeq(), "[] is an empty list");
            same("", n.str("last"));
            same(0, f.doc(5).malformed());
        });

        test("line endings are not a change", () -> {
            String s = behaviour("  speed: 1\n");
            SceneDiff.Result r = diff(s, s.replace("\n", "\r\n"), Source.NONE);
            check(r.objects.isEmpty() && r.raw.isEmpty(), "CRLF must compare equal");
        });

        String before = behaviour("  speed: 1\n  oldName: 7\n  gone: 3\n  hidden: 4\n");
        String after = behaviour("  speed: 2\n  newName: 7\n  extra: 0.5\n  range: {x: 6, y: 9}\n");
        String source = "\uFEFFusing UnityEngine;\nnamespace Game {\n  // int gone;\n  public class Mover : Base {\n    [Header(\"Motion\")] [Tooltip(\"m/s\")] public float speed = 1f;\n"
                + "    [FormerlySerializedAs(\"oldName\")] [SerializeField] private int newName;\n    public float extra = 0.5f;\n    public Vector2 range = new Vector2(6f, 8f);\n"
                + "    private int hidden;\n    public int Later => 3;\n    void Update() { if (speed > 0) { int gone = 1; } }\n  }\n  public class Base : MonoBehaviour { public int id; }\n}\n";
        test("script fields", () -> {
            SceneDiff.Result r = diff(before, after, script(source));
            clean(r);
            same(State.CHANGED, field(r, "speed").state);
            same("Motion", field(r, "speed").header);
            same("Motion", field(r, "range").header);
            same("Old Name", field(r, "newName").formerLabel);
            same("m/s", field(r, "speed").tooltip);
            same(State.SCRIPT_RENAMED, field(r, "newName").state);
            same(State.SCRIPT_REMOVED, field(r, "gone").state);
            same(State.SCRIPT_REMOVED, field(r, "hidden").state);
            same(State.SCRIPT_ADDED, field(r, "extra").state);
            check(field(r, "extra").equalsDefault, "0.5 is the script default");
            check(!field(r, "range").equalsDefault, "(6, 9) is not the script default");
            same("6, 8", field(r, "range").scriptDefault);
        });
        test("a deletion is only claimed when it is proven", () -> {
            same(State.REMOVED, field(diff(before, after, Source.NONE), "gone").state);
            same(State.REMOVED, field(diff(before, after, script(source.replace("public class Mover", "public partial class Mover"))), "gone").state);
            same(State.REMOVED, field(diff(before, after, script(source.replace("Mover : Base", "Mover : Elsewhere"))), "gone").state);
            same(State.REMOVED, field(diff(before, after, script(source.replace("public int id;", "public int id, gone;"))), "gone").state);
        });
        test("the script is read at each side's own revision", () -> {
            Project old = script(source.replace("private int hidden;", "public int gone, hidden;"));
            same(State.SCRIPT_REMOVED, field(diff(before, after, old, script(source)), "gone").state);
            same(State.REMOVED, field(diff(before, after, script(source), old), "gone").state);
        });
        test("enum names and nested types", () -> {
            Project p = script("public class Mover : MonoBehaviour { public enum Mode { Idle, RunFast = 5 } [System.Serializable] public struct Step { public Mode mode; } public Step[] steps; }");
            Field f = field(diff(behaviour("  steps:\n  - mode: 0\n"), behaviour("  steps:\n  - mode: 5\n"), p), "steps/[0]/mode");
            same("Idle", f.before.text());
            same("Run Fast", f.after.text());
        });

        test("list elements keep their identity", () -> {
            SceneDiff.Result r = diff(behaviour("  names:\n  - a\n  - b\n  - c\n"), behaviour("  names:\n  - a\n  - new\n  - b\n  - c\n"), Source.NONE);
            clean(r);
            same(1, fields(r).size());
            same(State.ADDED, field(r, "names/[1]").state);
            r = diff(behaviour("  names: []\n"), behaviour("  names:\n  - a\n"), Source.NONE);
            clean(r);
            same(1, fields(r).size());
            r = diff(behaviour("  names:\n  - a\n  - b\n"), behaviour("  names:\n  - b\n  - a\n"), Source.NONE);
            clean(r);
            same(State.ORDER, field(r, "names").state);
        });

        test("noise is folded, whole numbers never are", () -> {
            SceneDiff.Result r = diff(behaviour("  a: 1\n  b: 0\n  id: 100000001\n"), behaviour("  a: 0.9999999\n  b: -0\n  id: 100000002\n"), Source.NONE);
            same(Quiet.PRECISION, field(r, "a").quiet);
            same(Quiet.PRECISION, field(r, "b").quiet);
            same(null, field(r, "id").quiet);
        });

        test("rotation reads as angles", () -> {
            String s = HEAD + object(1, "Root", 2) + transform(2, 1, 0, "{x: 0, y: 0, z: 0}");
            Field f = field(diff(s, s.replace("{x: 0, y: 0, z: 0, w: 1}", "{x: 0, y: 0.7071068, z: 0, w: 0.7071068}"), Source.NONE), "m_LocalRotation");
            same("(0, 90, 0)", f.after.text());
            same(null, f.quiet);
            same(Quiet.PRECISION, field(diff(s, s.replace("{x: 0, y: 0, z: 0, w: 1}", "{x: 0, y: 0, z: 0, w: -1}"), Source.NONE), "m_LocalRotation").quiet);
        });

        String two = HEAD + object(1, "Root", 2) + transform(2, 1, 0, "{x: 0, y: 0, z: 0}", 4, 6)
                + object(3, "A", 4) + transform(4, 3, 2, "{x: 0, y: 0, z: 0}") + object(5, "B", 6) + transform(6, 5, 2, "{x: 0, y: 0, z: 0}");
        test("hierarchy", () -> {
            SceneDiff.Result r = diff(two, two.replace("  - {fileID: 4}\n  - {fileID: 6}\n", "  - {fileID: 6}\n  - {fileID: 4}\n"), Source.NONE);
            clean(r);
            same(1, fields(r).size());
            same(State.ORDER, fields(r).get(0).state);
            r = diff(two, two.replace("  - {fileID: 4}\n  - {fileID: 6}\n", "  - {fileID: 4}\n").replace("&6\nTransform:\n  m_GameObject: {fileID: 5}\n", "&6\nTransform:\n  m_GameObject: {fileID: 5}\n")
                    .replaceFirst("(?s)(&6\n.*)m_Father: \\{fileID: 2}", "$1m_Father: {fileID: 4}").replaceFirst("(?s)(&4\n.*?)m_Children: \\[]", "$1m_Children:\n  - {fileID: 6}"), Source.NONE);
            clean(r);
            same(1, fields(r).size());
            same("Root", field(r, "m_Father").before.text());
            same("Root/A", field(r, "m_Father").after.text());
        });
        test("added object is one entry", () -> {
            String one = HEAD + object(1, "Root", 2) + transform(2, 1, 0, "{x: 0, y: 0, z: 0}", 4) + object(3, "A", 4) + transform(4, 3, 2, "{x: 0, y: 0, z: 0}");
            SceneDiff.Result r = diff(one, two, Source.NONE);
            clean(r);
            same(1, r.objects.size());
            same("Root/B", r.objects.get(0).path);
            same(Status.ADDED, r.objects.get(0).status);
            same(2, r.objects.get(0).components.size());
            check(diff(null, two, Source.NONE).wholeFile, "a new file is a whole file change");
        });

        String inner = HEAD + object(11, "Wheel", 12) + transform(12, 11, 0, "{x: 1, y: 2, z: 3}");
        String outer = HEAD + object(21, "Car", 22) + transform(22, 21, 0, "{x: 0, y: 0, z: 0}") + instance(100, INNER, mod(12, INNER, "m_LocalPosition.y", "5"))
                .replace("m_TransformParent: {fileID: 0}", "m_TransformParent: {fileID: 22}");
        Project prefabs = new Project().put(INNER, "Assets/Wheel.prefab", inner).put(PREFAB, "Assets/Car.prefab", outer).put(MODEL, "Assets/Rock.fbx", "");
        long nested = 12 ^ 100;
        test("overrides", () -> {
            String none = HEAD + instance(7, PREFAB, mod(22, PREFAB, "m_Layer", "1")), moved = HEAD + instance(7, PREFAB, mod(22, PREFAB, "m_Layer", "1") + mod(nested, PREFAB, "m_LocalPosition.x", "9"));
            SceneDiff.Result r = diff(none, moved, prefabs);
            clean(r);
            Field f = field(r, "m_LocalPosition");
            same(State.OVERRIDE_ADDED, f.state);
            same("(1, 5, 3)", f.before.text());
            same("(9, 5, 3)", f.after.text());
            same("Wheel", r.objects.get(0).components.get(0).child);
            r = diff(moved, none, prefabs);
            same(State.OVERRIDE_REMOVED, field(r, "m_LocalPosition").state);
            same("(1, 5, 3)", field(r, "m_LocalPosition").after.text());
            r = diff(none, HEAD + instance(7, PREFAB, mod(22, PREFAB, "m_Layer", "1") + mod(nested, PREFAB, "m_LocalPosition.y", "5")), prefabs);
            same(Quiet.SAME_AS_PREFAB, field(r, "m_LocalPosition").quiet);
        });
        test("an unreadable prefab is never called unchanged", () -> {
            Field f = field(diff(HEAD + instance(7, MODEL, mod(1, MODEL, "m_Layer", "1")), HEAD + instance(7, MODEL, mod(1, MODEL, "m_Layer", "1") + mod(5, MODEL, "m_IsActive", "1")), prefabs), "m_IsActive");
            same(Value.Type.PREFAB, f.before.type());
            same(null, f.quiet);
        });
        test("override order and wrapping", () -> {
            String m = mod(22, PREFAB, "m_Layer", "1"), n = mod(21, PREFAB, "m_IsActive", "0");
            SceneDiff.Result r = diff(HEAD + instance(7, PREFAB, m + n), HEAD + instance(7, PREFAB, n + m), prefabs);
            clean(r);
            check(fields(r).stream().allMatch(f -> f.quiet == Quiet.ORDER), "order alone is folded");
            r = diff(HEAD + instance(7, PREFAB, m + n), (HEAD + instance(7, PREFAB, m + n)).replace(",\n        type: 3}", ", type: 3}"), prefabs);
            clean(r);
            check(r.layoutLines > 0, "wrapping is counted");
        });
        test("a repeated override does not hide the effective one", () -> {
            String m = mod(22, PREFAB, "m_Layer", "1");
            SceneDiff.Result r = diff(HEAD + instance(7, PREFAB, m + m), HEAD + instance(7, PREFAB, m + mod(22, PREFAB, "m_Layer", "4")), prefabs);
            clean(r);
            same("4", field(r, "m_Layer").after.text());
        });

        test("an assumed model value is shown but never called unchanged", () -> {
            Field f = field(diff(HEAD + instance(7, MODEL, mod(1, MODEL, "m_X", "1")), HEAD + instance(7, MODEL, mod(1, MODEL, "m_X", "1") + mod(Prefabs.MODEL_ROOT_OBJECT, MODEL, "m_IsActive", "1")), prefabs), "m_IsActive");
            same(null, f.quiet);
            same(Value.Type.PREFAB, f.before.type());
        });
        test("lists of a prefab instance", () -> {
            for (String key : List.of("m_RemovedComponents", "m_RemovedGameObjects", "m_AddedComponents", "m_AddedGameObjects")) {
                boolean added = key.startsWith("m_Added");
                String one = entry(added, 22, 0), two2 = entry(added, 21, 0);
                for (boolean flowA : new boolean[]{false, true}) for (boolean flowB : new boolean[]{false, true}) {
                    String at = key + (flowA ? " flow" : " block") + (flowB ? " to flow" : " to block");
                    SceneDiff.Result r = listDiff(key, flowA, flowB, prefabs, List.of(one), List.of(one));
                    check(visible(r) == 0 && r.raw.isEmpty(), at + ": equal lists must stay quiet");
                    r = listDiff(key, flowA, flowB, prefabs, List.of(one), List.of(one, two2));
                    check(visible(r) == 1 && r.raw.isEmpty(), at + ": one addition is one row, got " + visible(r) + " " + r.raw);
                    r = listDiff(key, flowA, flowB, prefabs, List.of(one, two2), List.of(two2));
                    check(visible(r) == 1 && r.raw.isEmpty(), at + ": one removal is one row, got " + visible(r) + " " + r.raw);
                    r = listDiff(key, flowA, flowB, prefabs, List.of(), List.of(one));
                    check(visible(r) == 1 && r.raw.isEmpty(), at + ": first element, got " + visible(r) + " " + r.raw);
                    r = listDiff(key, flowA, flowB, prefabs, List.of(one, two2), List.of(two2, one));
                    check(visible(r) == 0 && r.raw.isEmpty(), at + ": order alone is folded");
                    if (!added) continue;
                    r = listDiff(key, flowA, flowB, prefabs, List.of(one, two2), List.of(entry(true, 22, 3), two2));
                    check(visible(r) == 1 && r.raw.isEmpty(), at + ": a new index is a row, got " + visible(r) + " " + r.raw);
                    r = listDiff(key, flowA, flowB, prefabs, List.of(one, two2), List.of(one.replace("insertIndex", "unknownKey"), two2));
                    check(visible(r) + r.raw.size() > 0, at + ": an unknown key must be seen");
                }
            }
        });
        test("objects and components added to an instance", () -> {
            String base = HEAD + instance(7, PREFAB, mod(22, PREFAB, "m_Layer", "1")).replace("    m_RemovedComponents: []\n", "    m_AddedGameObjects: []\n    m_AddedComponents: []\n");
            String ref = "\n  m_CorrespondingSourceObject: {fileID: %d, guid: " + PREFAB + ", type: 3}\n  m_PrefabInstance: {fileID: 7}\n";
            String with = base.replace("m_AddedGameObjects: []\n", "m_AddedGameObjects:\n    - " + entry(true, 22, -1).replace("1022", "32").replaceAll("^\\{|}$", "").replace(", insertIndex", "\n      insertIndex").replace(", addedObject", "\n      addedObject") + "\n")
                    .replace("m_AddedComponents: []\n", "m_AddedComponents:\n    - " + entry(true, 21, -1).replace("1021", "41").replaceAll("^\\{|}$", "").replace(", insertIndex", "\n      insertIndex").replace(", addedObject", "\n      addedObject") + "\n")
                    + object(31, "Flag", 32) + transform(32, 31, 50, "{x: 0, y: 0, z: 0}")
                    + "--- !u!4 &50 stripped\nTransform:" + ref.formatted(22) + "--- !u!1 &51 stripped\nGameObject:" + ref.formatted(21)
                    + "--- !u!65 &41\nBoxCollider:\n  m_GameObject: {fileID: 51}\n  m_IsTrigger: 1\n";
            for (boolean add : new boolean[]{true, false}) {
                SceneDiff.Result r = add ? diff(base, with, prefabs) : diff(with, base, prefabs);
                clean(r);
                Status want = add ? Status.ADDED : Status.REMOVED;
                check(r.objects.stream().anyMatch(o -> o.path.endsWith("/Flag") && o.status == want), "the object is " + want + ": " + r.objects.stream().map(o -> o.path + " " + o.status).toList());
                check(r.objects.stream().flatMap(o -> o.components.stream()).anyMatch(k -> k.classId == 65 && k.status == want), "the collider is " + want);
            }
        });
        test("unchanged fields and components", () -> {
            String s = HEAD + object(1, "Root", 2) + transform(2, 1, 0, "{x: 0, y: 0, z: 0}");
            SceneDiff.Result r = diff(s, s.replace("m_Name: Root", "m_Name: Top"), Source.NONE);
            Change.Component c = r.objects.get(0).components.get(0);
            check(c.fields().stream().anyMatch(f -> f.path.equals("m_Name")), "the name changed");
            check(c.unchanged().stream().noneMatch(f -> f.path.equals("m_Name")), "a changed field is not listed as unchanged");
            check(!c.unchanged().isEmpty() && c.unchanged().stream().allMatch(f -> f.state == State.SAME && f.before.equals(f.after)), "unchanged fields have one value");
            same(List.of("Transform"), r.objects.get(0).untouched);
        });
        test("unchanged fields of a prefab instance come from the prefab", () -> {
            String fields = "  speed: 4\n  offset: {x: 1, y: 2, z: 3}\n  names:\n  - a\n  - b\n  target: {fileID: 1}\n";
            Project was = script("using UnityEngine; public class Mover : MonoBehaviour { public int speed; public Vector3 offset; public string[] names; public GameObject target; }").put(PREFAB, "Assets/P.prefab", behaviour(fields));
            String own = mod(2, PREFAB, "m_LocalPosition.y", "7") + mod(3, PREFAB, "offset.x", "9") + mod(3, PREFAB, "names.Array.data[1]", "z") + mod(3, PREFAB, "gone", "1");
            String x = HEAD + instance(7, PREFAB, own + mod(3, PREFAB, "speed", "5")), y = HEAD + instance(7, PREFAB, own + mod(3, PREFAB, "speed", "6"));
            SceneDiff.Result r = diff(x, y, was);
            Component c = component(r, "Mover");
            same(null, unchanged(c, "speed"));
            same(null, unchanged(c, "gone"));
            same("On", unchanged(c, "m_Enabled").after.text());
            String link = mod(3, PREFAB, "target", "").replace("objectReference: {fileID: 0}", "objectReference: {fileID: 1}");
            Field back = field(diff(x.replace(own, own + link) + object(1, "InScene", 2) + transform(2, 1, 0, "{x: 0, y: 0, z: 0}"), x + object(1, "InScene", 2) + transform(2, 1, 0, "{x: 0, y: 0, z: 0}"), was), "target");
            same("InScene", back.before.text());
            same("Root", back.after.text());
            same("(9, 2, 3)", unchanged(c, "offset").after.text());
            same("z", unchanged(c, "names/[1]").after.text());
            same("a", unchanged(c, "names/[0]").after.text());
            same("Root", unchanged(c, "target").after.text());
            check(c.unchanged().stream().allMatch(f -> f.before.equals(f.after) && f.newStart < 0 && f.oldStart < 0), "same on both sides, and no line in this file");
            same(List.of("Transform"), r.objects.get(0).untouched);

            Project now = script("public class Mover : UnityEngine.MonoBehaviour { public int speed; }").put(PREFAB, "Assets/P.prefab", behaviour(fields.replace("- a", "- q")).replace("{x: 0, y: 0, z: 0}", "{x: 3, y: 0, z: 0}"));
            r = diff(x, y, was, now);
            same(List.of(), r.objects.get(0).untouched);
            same(List.of("Transform"), r.objects.get(0).changedInPrefab);
            same(null, unchanged(component(r, "Mover"), "offset"));
            now = script("public class Mover : UnityEngine.MonoBehaviour { public int speed; public string[] names; }").put(PREFAB, "Assets/P.prefab", behaviour(fields.replace("- a", "- q")));
            Field f = unchanged(component(diff(x, y, was, now), "Mover"), "names/[0]");
            same("a", f.before.text());
            same("q", f.after.text());
        });
        test("unchanged fields of a nested prefab and of a model", () -> {
            Project p = new Project().put(INNER, "Assets/In.prefab", HEAD + object(1, "In", 2) + transform(2, 1, 0, "{x: 1, y: 1, z: 1}"))
                    .put(PREFAB, "Assets/Out.prefab", HEAD + instance(8, INNER, mod(2, INNER, "m_LocalPosition.y", "5") + mod(1, INNER, "m_IsActive", "0")));
            long go = 1 ^ 8, tr = 2 ^ 8;
            String x = HEAD + instance(7, PREFAB, mod(tr, PREFAB, "m_LocalPosition.z", "6") + mod(tr, PREFAB, "m_X", "1") + mod(go, PREFAB, "m_Layer", "1"));
            SceneDiff.Result r = diff(x, x.replace("m_X\n      value: 1", "m_X\n      value: 2").replace("m_Layer\n      value: 1", "m_Layer\n      value: 2"), p);
            same("(1, 5, 6)", unchanged(component(r, "Transform"), "m_LocalPosition").after.text());
            same("(0, 0, 0)", unchanged(component(r, "Transform"), "m_LocalRotation").after.text());
            same("Off", unchanged(component(r, "GameObject"), "m_IsActive").after.text());
            Project m = new Project().put(MODEL, "Assets/M.fbx", "");
            x = HEAD + instance(7, MODEL, mod(5, MODEL, "m_LocalPosition.x", "1") + mod(5, MODEL, "m_LocalPosition.y", "2") + mod(5, MODEL, "m_LocalPosition.z", "3") + mod(5, MODEL, "m_LocalScale.x", "1"));
            Component c = component(diff(x, x.replace("m_LocalScale.x\n      value: 1", "m_LocalScale.x\n      value: 2"), m), "Transform");
            same("(1, 2, 3)", unchanged(c, "m_LocalPosition").after.text());
            same(1, c.unchanged().size());
        });
        test("component list on one line", () -> {
            String s = HEAD + object(1, "Root", 2) + transform(2, 1, 0, "{x: 0, y: 0, z: 0}");
            SceneDiff.Result r = diff(s, s.replace("  m_Component:\n  - component: {fileID: 2}\n", "  m_Component: [{component: {fileID: 2}}]\n"), Source.NONE);
            check(visible(r) == 0 && r.raw.isEmpty(), "layout only");
            r = diff(s, s.replace("  m_Component:\n  - component: {fileID: 2}\n", "  m_Component: [{component: {fileID: 2}, extra: 5}]\n"), Source.NONE);
            check(visible(r) + r.raw.size() > 0, "an unknown key must be seen");
        });

        test("material properties are matched by name", () -> {
            String m = HEAD + "--- !u!21 &9\nMaterial:\n  m_Name: Lava\n  m_SavedProperties:\n    m_Floats:\n    - _A: 1\n    - _C: 1\n";
            SceneDiff.Result r = diff(m, m.replace("    - _C", "    - _B: 2\n    - _C"), Source.NONE);
            clean(r);
            same(1, fields(r).size());
            same(State.ADDED, field(r, "m_SavedProperties/m_Floats/_B").state);
        });
        test("what the rules miss is reported raw", () -> {
            SceneDiff.Result r = diff(two, two.replace("%TAG !u! tag:unity3d.com,2011:", "%TAG !u! tag:unity3d.com,2099:"), Source.NONE);
            same(1, r.raw.size());
            r = diff(two, two.replace("  m_Name: A\n", "<<<<<<< HEAD\n  m_Name: A\n"), Source.NONE);
            check(r.conflictMarkers && r.raw.size() == 1, "a committed conflict marker is reported");
        });

        System.out.println(failures == 0 ? "core tests passed" : failures + " checks failed");
        System.exit(failures == 0 ? 0 : 1);
    }
}
