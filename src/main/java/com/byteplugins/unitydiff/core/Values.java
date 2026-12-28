package com.byteplugins.unitydiff.core;

import com.byteplugins.unitydiff.core.UnityFile.Doc;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Turns serialized nodes of one side into displayable values. */
final class Values {
    private static final Map<Long, String> BUILTIN = Map.ofEntries(Map.entry(10202L, "Cube"), Map.entry(10206L, "Cylinder"), Map.entry(10207L, "Sphere"),
            Map.entry(10208L, "Capsule"), Map.entry(10209L, "Plane"), Map.entry(10210L, "Quad"), Map.entry(10303L, "Default-Material"),
            Map.entry(10301L, "Default-Particle"), Map.entry(10304L, "Default-Skybox"), Map.entry(10308L, "Default-ParticleSystem"),
            Map.entry(10754L, "Sprites-Default"), Map.entry(10905L, "UISprite"));

    private final Scene scene;

    Values(Scene scene) {
        this.scene = scene;
    }

    static boolean isCurve(Node n) {
        return n.kind == Node.Kind.MAP && n.get("m_Curve") != null && n.get("m_PreInfinity") != null;
    }

    static boolean isGradient(Node n) {
        return n.kind == Node.Kind.MAP && n.get("key0") != null && n.get("m_NumColorKeys") != null;
    }

    static boolean isBuiltinGuid(String g) {
        return g != null && g.startsWith("0000000000000000") && g.endsWith("0000000000000");
    }

    Value of(Node n) {
        if (n == null) return null;
        if (n.isScalar()) return Value.text(n.text);
        if (n.isRef()) return ref(n);
        if (isCurve(n)) return curve(n);
        if (isGradient(n)) return new Value(Value.Type.GRADIENT, n.str("m_NumColorKeys") + " colors, " + n.str("m_NumAlphaKeys") + " alphas", List.of(n.compact()));
        if (n.kind == Node.Kind.SEQ) {
            if (n.items.isEmpty()) return new Value(Value.Type.LIST, "Empty", List.of("0"));
            if (n.items.size() == 1 && n.items.get(0).isScalar()) return new Value(Value.Type.LIST, "[" + of(n.items.get(0)).text() + "]", List.of("1"));
            return new Value(Value.Type.LIST, n.items.size() + " elements", List.of(Integer.toString(n.items.size())));
        }
        return vector(n);
    }

    private static Value vector(Node n) {
        List<String> keys = new ArrayList<>(), parts = new ArrayList<>();
        for (Node.Entry e : n.entries) {
            if (!e.value().isScalar()) return group(n);
            keys.add(e.key());
            parts.add(e.value().text);
        }
        String k = String.join("", keys);
        if (k.equals("rgba")) return color(parts);
        if (k.equals("xyz") || k.equals("xy") || k.equals("xyzw")) return vector(parts);
        return group(n);
    }

    private static Value group(Node n) {
        String mask = n.str("m_Bits");
        if (mask != null) return new Value(Value.Type.TEXT, mask.equals("0") ? "Nothing" : mask.equals("4294967295") ? "Everything" : "Mask " + mask, List.of(mask));
        String s = n.compact();
        return new Value(Value.Type.GROUP, s.length() > 160 ? s.substring(0, 160) + "…" : s, List.of());
    }

    static Value vector(List<String> parts) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < parts.size(); i++) sb.append(i > 0 ? ", " : "").append(parts.get(i) == null ? "prefab" : Num.show(parts.get(i)));
        List<String> safe = new ArrayList<>();
        for (String p : parts) safe.add(p == null ? "" : p);
        return new Value(Value.Type.VECTOR, sb.append(')').toString(), safe);
    }

    static Value color(List<String> rgba) {
        StringBuilder sb = new StringBuilder("#");
        double max = 1;
        for (int i = 0; i < 3; i++) {
            Double d = Num.parse(rgba.get(i));
            if (d == null) return vector(rgba);
            max = Math.max(max, d);
        }
        for (int i = 0; i < 3; i++) sb.append(String.format("%02X", Math.round(255 * Math.max(0, Num.parse(rgba.get(i)) / max))));
        if (max > 1) sb.append(" HDR ×").append(Num.show(max));
        if (!"1".equals(rgba.get(3))) sb.append(" A ").append(Num.show(rgba.get(3)));
        return new Value(Value.Type.COLOR, sb.toString(), rgba);
    }

    private static Value curve(Node n) {
        StringBuilder sb = new StringBuilder();
        List<String> parts = new ArrayList<>();
        Node keys = n.get("m_Curve");
        for (Node k : keys.items) {
            String t = k.str("time"), v = k.str("value");
            if (t == null || v == null) continue;
            if (sb.length() > 0) sb.append(", ");
            if (parts.size() < 24) sb.append('(').append(Num.show(t)).append(" → ").append(Num.show(v)).append(')');
            for (String f : new String[]{"time", "value", "inSlope", "outSlope"}) parts.add(k.str(f) == null ? "0" : k.str(f));
        }
        return new Value(Value.Type.CURVE, sb.length() == 0 ? "Empty curve" : sb.toString(), parts);
    }

    private Value ref(Node n) {
        long id = n.fileId();
        String g = n.guid();
        if (id == 0) return new Value(Value.Type.REFERENCE, "None", List.of("0"));
        if (g == null) {
            Doc d = scene.file.doc(id);
            if (d == null) return new Value(Value.Type.MISSING_REFERENCE, "Missing (" + id + ")", List.of(Long.toString(id)));
            String t = d.classId == 1 ? "" : " (" + (d.stripped ? Names.className(d.classId) : scene.prefabs.typeOf(d)) + ")";
            return new Value(Value.Type.REFERENCE, scene.path(d) + t, List.of(Long.toString(id)));
        }
        if (isBuiltinGuid(g)) return new Value(Value.Type.REFERENCE, BUILTIN.getOrDefault(id, "Built-in " + id), List.of(Long.toString(id), g));
        Source.Asset a = scene.prefabs.assetOf(g);
        String cut = " (" + g.substring(0, Math.min(8, g.length())) + "…)";
        if (a == null && !scene.prefabs.exact()) return new Value(Value.Type.REFERENCE, "Unknown asset" + cut, List.of(Long.toString(id), g));
        if (a == null) return new Value(Value.Type.MISSING_REFERENCE, "Missing" + cut, List.of(Long.toString(id), g));
        return new Value(a.exists() ? Value.Type.REFERENCE : Value.Type.MISSING_REFERENCE, a.name(), List.of(Long.toString(id), g, a.path()));
    }
}
