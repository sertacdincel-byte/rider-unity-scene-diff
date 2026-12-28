package com.byteplugins.unitydiff.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Answers what a MonoBehaviour's script serializes on one side of the diff. */
final class Scripts {
    private static final Set<String> ENGINE_BASES = Set.of("MonoBehaviour", "ScriptableObject", "Object", "UIBehaviour",
            "VolumeComponent", "PlayableAsset", "StateMachineBehaviour", "ValueType", "object");

    /** A type with its base classes, most derived first. {@code complete} means every base was read too. */
    record Schema(List<ScriptInfo> chain, boolean complete) {
        ScriptInfo.Field field(String name) {
            for (ScriptInfo t : chain) {
                ScriptInfo.Field f = t.fields.get(name);
                if (f != null) return f;
            }
            return null;
        }

        /** The header a field is listed under: its own, or the last one before it. */
        String section(ScriptInfo.Field f) {
            String h = null;
            for (int i = chain.size() - 1; i >= 0; i--) {
                for (ScriptInfo.Field x : chain.get(i).fields.values()) {
                    if (x.header() != null) h = x.header();
                    if (x == f) return h;
                }
            }
            return h;
        }

        /** Inspector position: Unity lists base class fields first. */
        int order(ScriptInfo.Field f) {
            int at = 0;
            for (int i = chain.size() - 1; i >= 0; i--) {
                if (chain.get(i).fields.get(f.name()) == f) return at + f.order();
                at += chain.get(i).fields.size();
            }
            return at;
        }
    }

    /** {@code absent} is only true when the type that should declare the field was read completely. */
    record Lookup(ScriptInfo.Field field, Schema owner, int order, boolean absent) {
        static final Lookup NOTHING = new Lookup(null, null, -1, false);
    }

    private final Source source;
    private final Map<String, List<ScriptInfo>> files = new HashMap<>();
    private final Map<String, Optional<Schema>> schemas = new HashMap<>();
    private final Map<ScriptInfo, List<ScriptInfo>> siblings = new IdentityHashMap<>();
    private final Map<ScriptInfo, Boolean> foreign = new IdentityHashMap<>();

    Scripts(Source source) {
        this.source = source;
    }

    Schema of(String guid, String className) {
        if (guid == null || !source.exact()) return null;
        return schemas.computeIfAbsent(guid + "|" + className, k -> {
            Source.Asset a = source.asset(guid);
            if (a == null || !a.exists() || !a.path().endsWith(".cs")) return Optional.empty();
            List<ScriptInfo> types = file(a.path());
            ScriptInfo t = pick(types, className);
            if (t == null) t = pick(types, a.name());
            return t == null ? Optional.empty() : Optional.of(schema(t));
        }).orElse(null);
    }

    private static ScriptInfo pick(List<ScriptInfo> types, String name) {
        for (ScriptInfo t : types) if (t.name.equals(name)) return t;
        return null;
    }

    private List<ScriptInfo> file(String path) {
        List<ScriptInfo> hit = files.get(path);
        if (hit != null) return hit;
        String s = source.text(path);
        List<ScriptInfo> types = s == null ? List.of() : ScriptInfo.parse(s);
        // Package sources are read from the working copy, not from the revision, so they prove nothing about removals.
        for (ScriptInfo t : types) register(t, types, path.startsWith("Library/"));
        files.put(path, types);
        return types;
    }

    private void register(ScriptInfo t, List<ScriptInfo> types, boolean pkg) {
        siblings.put(t, types);
        foreign.put(t, pkg);
        for (ScriptInfo n : t.nested.values()) register(n, types, pkg);
    }

    private Schema schema(ScriptInfo t) {
        List<ScriptInfo> chain = new ArrayList<>();
        boolean complete = true;
        while (t != null && !chain.contains(t)) {
            chain.add(t);
            if (t.partial || foreign.getOrDefault(t, true)) complete = false;
            if (t.base == null || ENGINE_BASES.contains(t.base) || isInterface(t.base)) return new Schema(chain, complete);
            t = type(t.base, t);
        }
        return new Schema(chain, false);
    }

    private static boolean isInterface(String n) {
        return n.length() > 1 && n.charAt(0) == 'I' && Character.isUpperCase(n.charAt(1));
    }

    /** Resolves a type name as seen from {@code from}: nested types, the same file, then a file of that name. */
    private ScriptInfo type(String name, ScriptInfo from) {
        String n = name.substring(name.lastIndexOf('.') + 1);
        for (ScriptInfo o = from; o != null; o = o.outer) {
            ScriptInfo t = o.nested.get(n);
            if (t != null) return t;
        }
        ScriptInfo t = pick(siblings.getOrDefault(from, List.of()), n);
        if (t != null && t != from) return t;
        for (String p : source.named(n + ".cs")) {
            t = pick(file(p), n);
            if (t != null && t != from) return t;
        }
        return null;
    }

    /** Finds the declaration behind a '/'-separated property path. */
    Lookup find(Schema schema, String path) {
        Schema at = schema;
        ScriptInfo.Field f = null;
        for (String seg : path.split("/")) {
            if (seg.startsWith("[")) continue;
            if (f != null) {
                ScriptInfo t = type(element(f.type()), at.chain().get(0));
                if (t == null || t.kind.equals("enum")) return Lookup.NOTHING;
                at = schema(t);
            }
            if (at == null) return Lookup.NOTHING;
            f = at.field(seg);
            if (f == null) return new Lookup(null, at, -1, at.complete());
        }
        return f == null ? Lookup.NOTHING : new Lookup(f, at, at.order(f), false);
    }

    private static String element(String type) {
        String t = type;
        while (t.endsWith("[]") || t.endsWith("?")) t = t.substring(0, t.length() - (t.endsWith("?") ? 1 : 2));
        if (t.startsWith("List<") && t.endsWith(">")) t = t.substring(5, t.length() - 1);
        return t;
    }

    /** Engine enums a project script may use; their source is not part of the project. */
    private static final Map<String, List<String>> ENGINE_ENUMS = Map.of(
            "FogMode", List.of("", "Linear", "Exponential", "ExponentialSquared"),
            "LightType", List.of("Spot", "Directional", "Point", "Area", "Disc"),
            "ShadowCastingMode", List.of("Off", "On", "TwoSided", "ShadowsOnly"),
            "Space", List.of("World", "Self"),
            "WrapMode", List.of("Default", "Once", "Loop", "", "PingPong", "", "", "", "ClampForever"));

    String enumName(Lookup l, String value) {
        if (l.field() == null || Num.parse(value) == null) return null;
        String el = element(l.field().type());
        if (PRIMITIVES.containsKey(el)) return null;
        List<String> engine = ENGINE_ENUMS.get(el);
        if (engine != null) {
            long i = Text.parseLong(value);
            return i >= 0 && i < engine.size() && !engine.get((int) i).isEmpty() ? Names.nicify(engine.get((int) i)) : null;
        }
        ScriptInfo t = type(el, l.owner().chain().get(0));
        if (t == null || !t.kind.equals("enum")) return null;
        long v = Text.parseLong(value);
        for (Map.Entry<String, Long> e : t.enumValues.entrySet()) if (e.getValue() == v) return Names.nicify(e.getKey());
        return null;
    }

    private static final Map<String, String> PRIMITIVES = new HashMap<>();

    static {
        for (String t : new String[]{"int", "float", "double", "long", "uint", "short", "byte", "ulong", "ushort", "sbyte", "bool", "char"}) PRIMITIVES.put(t, "0");
        PRIMITIVES.put("string", "");
        PRIMITIVES.put("Vector2", "0,0");
        PRIMITIVES.put("Vector2Int", "0,0");
        PRIMITIVES.put("Vector3", "0,0,0");
        PRIMITIVES.put("Vector3Int", "0,0,0");
        PRIMITIVES.put("Vector4", "0,0,0,0");
        PRIMITIVES.put("Color", "0,0,0,0");
    }

    private static final Map<String, String> STATICS = Map.ofEntries(
            Map.entry("Vector2.zero", "0,0"), Map.entry("Vector2.one", "1,1"), Map.entry("Vector2.up", "0,1"), Map.entry("Vector2.right", "1,0"),
            Map.entry("Vector3.zero", "0,0,0"), Map.entry("Vector3.one", "1,1,1"), Map.entry("Vector3.up", "0,1,0"), Map.entry("Vector3.down", "0,-1,0"),
            Map.entry("Vector3.forward", "0,0,1"), Map.entry("Vector3.back", "0,0,-1"), Map.entry("Vector3.right", "1,0,0"), Map.entry("Vector3.left", "-1,0,0"),
            Map.entry("Color.white", "1,1,1,1"), Map.entry("Color.black", "0,0,0,1"), Map.entry("Color.clear", "0,0,0,0"), Map.entry("Color.red", "1,0,0,1"),
            Map.entry("Color.green", "0,1,0,1"), Map.entry("Color.blue", "0,0,1,1"), Map.entry("Color.gray", "0.5,0.5,0.5,1"), Map.entry("Color.cyan", "0,1,1,1"),
            Map.entry("Color.magenta", "1,0,1,1"), Map.entry("Color.yellow", "1,0.92156863,0.015686275,1"));

    record Default(String shown, boolean equal) {}

    /** Compares a stored value with the field's initializer. Null when the initializer is not a simple literal. */
    Default compare(Lookup l, Node value) {
        ScriptInfo.Field f = l.field();
        String type = f.type().endsWith("?") ? f.type().substring(0, f.type().length() - 1) : f.type();
        String init = f.init();
        if (value.kind == Node.Kind.SEQ) {
            boolean emptyInit = init.isEmpty() || init.matches("(?s)new\\b[^{]*(\\{\\s*\\})?") || init.equals("null") || init.startsWith("Array.Empty");
            return emptyInit ? new Default("", value.items.isEmpty()) : null;
        }
        if (value.isRef()) return init.isEmpty() || init.equals("null") ? new Default("None", value.fileId() == 0) : null;
        String want = canonical(type, init, l.owner().chain().get(0));
        if (want == null) return null;
        String have = canonical(value);
        if (have == null) return null;
        String[] a = want.split(",", -1), b = have.split(",", -1);
        boolean eq = a.length == b.length;
        for (int i = 0; eq && i < a.length; i++) eq = type.equals("string") ? a[i].equals(b[i]) : Num.parse(a[i]) != null && Num.parse(b[i]) != null
                && (float) (double) Num.parse(a[i]) == (float) (double) Num.parse(b[i]);
        if (type.equals("string")) eq = want.equals(have);
        String shown = want;
        if (type.equals("bool")) shown = want.equals("1") ? "true" : "false";
        String en = enumName(l, want);
        return new Default(en != null ? en : shown.replace(",", ", "), eq);
    }

    private static String canonical(Node v) {
        if (v.isScalar()) return v.text;
        if (v.kind != Node.Kind.MAP || !v.flow) return null;
        StringBuilder sb = new StringBuilder();
        for (Node.Entry e : v.entries) {
            if (!e.value().isScalar()) return null;
            if (sb.length() > 0) sb.append(',');
            sb.append(e.value().text);
        }
        return sb.toString();
    }

    private String canonical(String type, String init, ScriptInfo from) {
        String x = init.strip();
        if (x.isEmpty() || x.equals("default")) {
            String p = PRIMITIVES.get(type);
            if (p != null) return p;
            ScriptInfo t = type(type, from);
            return t != null && t.kind.equals("enum") ? "0" : null;
        }
        if (type.equals("string")) return x.length() > 1 && x.charAt(0) == '"' && x.indexOf('"', 1) == x.length() - 1 ? x.substring(1, x.length() - 1)
                : x.equals("string.Empty") || x.equals("null") ? "" : null;
        if (x.equals("true")) return "1";
        if (x.equals("false")) return "0";
        String s = STATICS.get(x);
        if (s != null) return s;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?s)new\\s*(?:Vector[234](?:Int)?|Color)?\\s*\\((.*)\\)").matcher(x);
        if (m.matches() && PRIMITIVES.getOrDefault(type, "").contains(",")) {
            int want = PRIMITIVES.get(type).split(",").length;
            String[] args = m.group(1).isBlank() ? new String[0] : m.group(1).split(",");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < want; i++) {
                String v = i < args.length ? number(args[i], from, 0) : type.equals("Color") && i == 3 && args.length == 3 ? "1" : "0";
                if (v == null) return null;
                sb.append(i > 0 ? "," : "").append(v);
            }
            return sb.toString();
        }
        String n = number(x, from, 0);
        if (n != null) return n;
        int dot = x.lastIndexOf('.');
        if (dot > 0 && x.matches("[\\w.]+")) {
            List<String> engine = ENGINE_ENUMS.get(x.substring(x.lastIndexOf('.', dot - 1) + 1, dot));
            if (engine != null) {
                int i = engine.indexOf(x.substring(dot + 1));
                return i < 0 ? null : Integer.toString(i);
            }
            ScriptInfo t = type(x.substring(0, dot), from);
            Long v = t == null ? null : t.enumValues.get(x.substring(dot + 1));
            if (v != null) return v.toString();
        }
        return null;
    }

    private String number(String x, ScriptInfo from, int depth) {
        x = x.strip();
        String sign = "";
        if (x.startsWith("-")) {
            sign = "-";
            x = x.substring(1).strip();
        }
        if (x.matches("(\\d[\\d_]*)?\\.?\\d+([eE][-+]?\\d+)?\\.?[fFdDmMlLuU]*")) return sign + x.replace("_", "").replaceAll("[fFdDmMlLuU]+$", "");
        if (depth < 4 && x.matches("\\w+")) {
            for (ScriptInfo o = from; o != null; o = o.outer) {
                String c = o.constants.get(x);
                if (c == null) continue;
                String v = number(c, from, depth + 1);
                return v == null ? null : sign.isEmpty() ? v : v.startsWith("-") ? v.substring(1) : sign + v;
            }
        }
        return null;
    }
}
