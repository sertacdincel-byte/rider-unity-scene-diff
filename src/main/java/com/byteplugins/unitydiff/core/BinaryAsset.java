package com.byteplugins.unitydiff.core;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads a scene or prefab saved in Unity's binary format and writes it as the text Unity would have saved.
 * Editor files carry a description of every type they contain, so this needs neither Unity nor its version.
 */
public final class BinaryAsset {
    /** The file is binary, but it cannot be turned into text; the message says why. */
    public static final class Unreadable extends Exception {
        private static final long serialVersionUID = 1;
        /** The file was saved without type descriptions, as in a player build. */
        public final boolean noTypes;

        Unreadable(String message, boolean noTypes) {
            super(message);
            this.noTypes = noTypes;
        }
    }

    private static final int OLDEST = 13, NEWEST = 22;
    private static final int FLUSH = 1 << 16;
    private static final int ALIGN = 0x4000, FLOW = 0x200000;

    /** Unity's shared type and field names; a type description refers to them by their offset in this list. */
    private static final String COMMON = ("AABB AnimationClip AnimationCurve AnimationState Array Base BitField bitset bool char ColorRGBA Component "
            + "data deque double dynamic_array FastPropertyName first float Font GameObject Generic~Mono GradientNEW GUID "
            + "GUIStyle int list long~long map Matrix4x4f MdFour MonoBehaviour MonoScript m_ByteSize m_Curve "
            + "m_EditorClassIdentifier m_EditorHideFlags m_Enabled m_ExtensionPtr m_GameObject m_Index m_IsArray m_IsStatic "
            + "m_MetaFlag m_Name m_ObjectHideFlags m_PrefabInternal m_PrefabParentObject m_Script m_StaticEditorFlags m_Type "
            + "m_Version Object pair PPtr<Component> PPtr<GameObject> PPtr<Material> PPtr<MonoBehaviour> PPtr<MonoScript> "
            + "PPtr<Object> PPtr<Prefab> PPtr<Sprite> PPtr<TextAsset> PPtr<Texture> PPtr<Texture2D> PPtr<Transform> Prefab "
            + "Quaternionf Rectf RectInt RectOffset second set short size SInt16 SInt32 SInt64 SInt8 staticvector string "
            + "TextAsset TextMesh Texture Texture2D Transform TypelessData UInt16 UInt32 UInt64 UInt8 unsigned~int "
            + "unsigned~long~long unsigned~short vector Vector2f Vector3f Vector4f m_ScriptingClassIdentifier Gradient Type* "
            + "int2_storage int3_storage BoundsInt m_CorrespondingSourceObject m_PrefabInstance m_PrefabAsset FileSize "
            + "Hash128 RenderingLayerMask fixed_array EntityId").replace(' ', '\0').replace('~', ' ') + '\0';

    private static final class Type {
        String type, name;
        int size, version, flags;
        boolean array;
        final List<Type> children = new ArrayList<>();

        boolean list() {
            return children.size() == 1 && children.get(0).array;
        }
    }

    private static final class Saved {
        int classId;
        boolean stripped;
        Type root;
    }

    private record External(String guid, int type) {}

    private record Entry(long id, long start, int size, Saved type, boolean stripped) {}

    private final byte[] bytes;
    private final ByteBuffer in;
    private final int format;
    private final List<Entry> entries = new ArrayList<>();
    private final List<External> externals = new ArrayList<>();
    /** Types of {@code [SerializeReference]} values by "class|namespace|assembly". */
    private final Map<String, Type> references = new HashMap<>();
    private final Lines shared;
    private final List<String> lines = new ArrayList<>();
    /** Text that has not been split into {@link #lines} yet. */
    private final StringBuilder out = new StringBuilder();
    /** The start of the next line has been written already, by a list dash. */
    private boolean open;
    /** Objects whose bytes did not match their type description. */
    int damaged;

    private BinaryAsset(byte[] bytes, Lines shared) throws Unreadable {
        this.bytes = bytes;
        this.shared = shared;
        in = ByteBuffer.wrap(bytes);
        format = in.getInt(8);
        if (format < OLDEST || format > NEWEST) throw new Unreadable("format " + format, false);
        long data = format >= 22 ? in.getLong(32) : in.getInt(12) & 0xffffffffL;
        in.position(format >= 22 ? 48 : 20);
        in.order(bytes[16] == 0 ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        metadata(data);
    }

    /** Whether these bytes are a Unity binary asset; text assets, Git LFS pointers and other files are not. */
    public static boolean is(byte[] b) {
        if (b.length < 48) return false;
        ByteBuffer h = ByteBuffer.wrap(b);
        int v = h.getInt(8);
        if (v < 9 || v > 99 || b[16] < 0 || b[16] > 1) return false;
        long size = v >= 22 ? h.getLong(24) : h.getInt(4) & 0xffffffffL;
        long data = v >= 22 ? h.getLong(32) : h.getInt(12) & 0xffffffffL;
        return size == b.length && data > 0 && data <= size;
    }

    public static String toText(byte[] b) throws Unreadable {
        return String.join("\n", toLines(b, new Lines())) + "\n";
    }

    static String[] toLines(byte[] b, Lines shared) throws Unreadable {
        try {
            BinaryAsset a = new BinaryAsset(b, shared);
            a.write();
            a.flush();
            return a.lines.toArray(String[]::new);
        } catch (RuntimeException e) {
            throw new Unreadable("damaged file: " + e, false);
        }
    }

    /** Text of an asset in either format. A binary file that cannot be read gives text that is not Unity YAML. */
    public static String decode(byte[] b) {
        if (is(b)) {
            try {
                return toText(b);
            } catch (Unreadable e) {
                return "unreadable binary asset, " + e.getMessage();
            }
        }
        return new String(b, StandardCharsets.UTF_8);
    }

    // ---- type descriptions and tables

    private void metadata(long data) throws Unreadable {
        cString();
        in.getInt();
        boolean described = in.get() != 0;
        List<Saved> types = new ArrayList<>();
        for (int n = count(); n > 0; n--) types.add(type(described, false));
        for (int n = count(); n > 0; n--) {
            if (format >= 14) align(0);
            long id = format >= 14 ? in.getLong() : in.getInt();
            long start = data + (format >= 22 ? in.getLong() : in.getInt() & 0xffffffffL);
            int size = in.getInt();
            int t = in.getInt();
            boolean stripped = false;
            Saved type = null;
            if (format >= 16) {
                type = types.get(t);
                stripped = type.stripped;
                if (format == 16) stripped = in.getShort() < 0 | in.get() != 0;
            } else {
                in.getInt();
                for (Saved s : types) if (s.classId == t) type = s;
                if (format == 15) stripped = in.get() != 0;
            }
            entries.add(new Entry(id, start, size, type, stripped));
        }
        for (int n = count(); n > 0; n--) {
            in.getInt();
            if (format >= 14) {
                align(0);
                in.getLong();
            } else {
                in.getInt();
            }
        }
        for (int n = count(); n > 0; n--) {
            cString();
            String guid = guid(16);
            externals.add(new External(guid, in.getInt()));
            cString();
        }
        if (format >= 20) for (int n = count(); n > 0; n--) type(described, true);
        if (!described && !entries.isEmpty()) throw new Unreadable("no type descriptions", true);
    }

    private int count() {
        int n = in.getInt();
        if (n < 0 || n > bytes.length) throw new IllegalStateException("count " + n);
        return n;
    }

    private Saved type(boolean described, boolean reference) {
        Saved t = new Saved();
        t.classId = in.getInt();
        if (format >= 16) t.stripped = in.get() != 0;
        int script = format >= 17 ? in.getShort() : -1;
        // Before format 16 a script's type was stored under a negative class id.
        if (format < 16 ? t.classId < 0 : reference ? script >= 0 : t.classId == 114) skip(16);
        skip(16);
        if (!described) return t;
        t.root = tree();
        if (format >= 21) {
            if (reference) {
                String cls = cString(), space = cString(), assembly = cString();
                references.put(cls + "|" + space + "|" + assembly, t.root);
            } else {
                skip(4 * count());
            }
        }
        return t;
    }

    private Type tree() {
        int nodes = count(), strings = count();
        int at = in.position(), wide = format >= 19 ? 32 : 24, text = at + nodes * wide;
        List<Type> path = new ArrayList<>();
        for (int i = 0; i < nodes; i++) {
            in.position(at + i * wide);
            Type t = new Type();
            t.version = in.getShort() & 0xffff;
            int level = in.get() & 0xff;
            t.array = (in.get() & 1) != 0;
            t.type = name(text, in.getInt());
            t.name = name(text, in.getInt());
            t.size = in.getInt();
            in.getInt();
            t.flags = in.getInt();
            while (path.size() > level) path.remove(path.size() - 1);
            if (level > 0) path.get(level - 1).children.add(t);
            path.add(t);
        }
        in.position(text + strings);
        return path.isEmpty() ? new Type() : path.get(0);
    }

    private String name(int text, int offset) {
        if (offset < 0) {
            int o = offset & 0x7fffffff;
            return o < COMMON.length() ? COMMON.substring(o, COMMON.indexOf('\0', o)) : "unknown" + o;
        }
        int s = text + offset, e = s;
        while (bytes[e] != 0) e++;
        return new String(bytes, s, e - s, StandardCharsets.UTF_8);
    }

    private String cString() {
        int s = in.position(), e = s;
        while (bytes[e] != 0) e++;
        in.position(e + 1);
        return new String(bytes, s, e - s, StandardCharsets.UTF_8);
    }

    private void skip(int n) {
        in.position(in.position() + n);
    }

    private void align(int base) {
        in.position(base + (in.position() - base + 3 & ~3));
    }

    // ---- objects

    /** Moves complete lines out of the buffer. */
    private void flush() {
        int from = 0;
        for (int n; (n = out.indexOf("\n", from)) >= 0; from = n + 1) lines.add(shared.share(out, from, n));
        out.delete(0, from);
    }

    private int start;

    private void write() {
        out.append("%YAML 1.1\n%TAG !u! tag:unity3d.com,2011:\n");
        for (Entry e : entries) {
            int cls = e.type.classId < 0 ? 114 : e.type.classId;
            out.append("--- !u!").append(cls).append(" &").append(e.id).append(e.stripped ? " stripped\n" : "\n");
            String name = e.type.root.type;
            out.append(e.stripped || name == null || name.isEmpty() ? Names.className(cls) : name).append(":\n");
            flush();
            int mark = lines.size();
            start = Math.toIntExact(e.start);
            in.position(start);
            open = false;
            boolean whole;
            try {
                managed = "";
                inReference = false;
                root(e.type.root, cls != 224);
                whole = in.position() == start + e.size;
            } catch (RuntimeException x) {
                whole = false;
            }
            if (!whole) {
                damaged++;
                out.setLength(0);
                lines.subList(mark, lines.size()).clear();
                out.append("  unreadableBinaryData: ");
                hex(start, e.size);
                out.append('\n');
            }
        }
    }

    private static final Set<String> HEAD = Set.of("m_ObjectHideFlags", "m_CorrespondingSourceObject", "m_PrefabInstance",
            "m_PrefabAsset", "m_PrefabParentObject", "m_PrefabInternal", "m_GameObject", "m_Name");

    /** Particle modules whose version Unity writes after their first field. */
    private static final Set<String> VERSION_SECOND = Set.of("CollisionModule", "EmissionModule", "TriggerModule");

    /** Unity never writes the version of a RectTransform. */
    private void root(Type t, boolean versioned) {
        boolean version = t.version < 2 || !versioned;
        for (Type c : t.children) {
            if (!version && !HEAD.contains(c.name)) {
                version(t, 2);
                version = true;
            }
            field(c, 2);
        }
        if (!version) version(t, 2);
    }

    private void version(Type t, int indent) {
        line(indent);
        out.append("serializedVersion: ").append(t.version).append('\n');
    }

    private void line(int indent) {
        if (!open) out.repeat(' ', indent);
        open = false;
    }

    private void field(Type t, int indent) {
        if (t.type.equals("ReferencedObjectData")) {
            referenced(indent);
            return;
        }
        if (t.type.equals("ManagedReferencesRegistry")) {
            // A referenced type describes a registry of its own, but its references are stored in the object's.
            if (inReference) return;
            registry(t, indent);
            return;
        }
        line(indent);
        out.append(t.name).append(':');
        value(t, indent, false);
    }

    /** The value after a "name:" or a list dash; lists stay at the name's column, as Unity writes them. */
    private void value(Type t, int indent, boolean item) {
        if (t.type.equals("TypelessData")) {
            int n = length();
            out.append(' ').append(n).append('\n');
            line(indent);
            out.append("_typelessdata: ");
            bytes(n);
            out.append('\n');
            end(t);
        } else if (inline(t)) {
            out.append(' ');
            scalar(t, false);
            out.append('\n');
        } else if (t.list()) {
            Type array = t.children.get(0), e = array.children.get(1);
            int n = length();
            if (integer(e)) {
                out.append(' ');
                if (in.order() == ByteOrder.LITTLE_ENDIAN || e.size == 1) bytes(Math.multiplyExact(n, e.size));
                else for (int i = 0; i < n * e.size; i++) hex(in.position() + (i / e.size * 2 + 1) * e.size - 1 - i, 1);
                if (in.order() == ByteOrder.BIG_ENDIAN && e.size > 1) skip(n * e.size);
                out.append('\n');
            } else if (n == 0) {
                out.append(t.name.equals("stringTagMap") ? " {}\n" : " []\n");
            } else if (t.name.equals("stringTagMap") && keyed(e)) {
                nest(item);
                for (int i = 0; i < n; i++) pair(e, indent + 2);
            } else {
                int at = item ? indent + 2 : indent;
                nest(item);
                for (int i = 0; i < n; i++) {
                    line(at);
                    if (out.length() > FLUSH) flush();
                    out.append('-');
                    if (keyed(e)) {
                        nest(true);
                        pair(e, at + 2);
                    } else {
                        value(e, at, true);
                    }
                }
            }
            end(array);
            end(t);
        } else if (t.type.equals("Hash128")) {
            nest(item);
            line(indent + 2);
            out.append("serializedVersion: 2\n");
            line(indent + 2);
            out.append("Hash: ");
            bytes(t.size);
            out.append('\n');
            end(t);
        } else {
            if (t.children.isEmpty()) {
                if (t.size > 0) throw new IllegalStateException("unknown type " + t.type);
                out.append(" {}\n");
                return;
            }
            nest(item);
            boolean module = VERSION_SECOND.contains(t.type);
            if (t.version > 1 && !module) version(t, indent + 2);
            for (Type c : t.children) {
                field(c, indent + 2);
                if (module && t.version > 1) version(t, indent + 2);
                module = false;
            }
            end(t);
        }
    }

    /** Block values start on the next line, or right behind the dash of their list item. */
    private void nest(boolean item) {
        out.append(item ? ' ' : '\n');
        open = item;
    }

    private static boolean keyed(Type e) {
        return e.type.equals("pair") && e.children.size() == 2 && e.children.get(0).type.equals("string");
    }

    private void pair(Type e, int indent) {
        line(indent);
        scalar(e.children.get(0), true);
        out.append(':');
        value(e.children.get(1), indent, false);
        end(e);
    }

    private static boolean integer(Type t) {
        return switch (t.type) {
            case "SInt8", "UInt8", "char", "bool", "SInt16", "short", "UInt16", "unsigned short", "SInt32", "int", "UInt32",
                    "unsigned int", "Type*", "SInt64", "long long", "UInt64", "unsigned long long", "FileSize" -> t.children.isEmpty();
            default -> false;
        };
    }

    private static boolean reference(Type t) {
        return t.type.startsWith("PPtr<") && t.children.size() == 2;
    }

    private static boolean inline(Type t) {
        return integer(t) || t.type.equals("float") || t.type.equals("double") || t.type.equals("string") || t.type.equals("GUID") || reference(t)
                || (t.flags & FLOW) != 0 && !t.children.isEmpty() && !t.list();
    }

    private void scalar(Type t, boolean flow) {
        switch (t.type) {
            case "float" -> out.append(number(in.getFloat()));
            case "double" -> out.append(number(in.getDouble()));
            case "string" -> {
                int n = length(), at = in.position();
                skip(n);
                quote(new String(bytes, at, n, StandardCharsets.UTF_8), flow);
                end(t.children.get(0));
            }
            case "GUID" -> out.append(guid(t.size));
            default -> {
                if (integer(t)) out.append(integer(t.size, t.type.startsWith("U") || t.type.startsWith("u") || t.size == 1 && !t.type.equals("SInt8")));
                else if (reference(t)) pointer(t);
                else flow(t);
            }
        }
        end(t);
    }

    private void flow(Type t) {
        out.append('{');
        String[] text = new String[3];
        for (int i = 0; i < t.children.size(); i++) {
            Type c = t.children.get(i);
            if (i > 0) out.append(", ");
            out.append(c.name).append(": ");
            int at = in.position();
            if (!inline(c)) throw new IllegalStateException("flow " + c.type);
            scalar(c, true);
            if (i < 3 && c.type.equals("string")) text[i] = new String(bytes, at + 4, in.getInt(at), StandardCharsets.UTF_8);
        }
        out.append('}');
        if (t.type.equals("ReferencedManagedType")) managed = text[0].isEmpty() ? "" : text[0] + "|" + text[1] + "|" + text[2];
    }

    private void pointer(Type t) {
        int file = (int) read(t.children.get(0));
        long id = read(t.children.get(1));
        out.append("{fileID: ").append(id);
        if (file > 0 && id != 0) {
            External x = externals.get(file - 1);
            out.append(", guid: ").append(x.guid).append(", type: ").append(x.type);
        }
        out.append('}');
    }

    private long read(Type t) {
        return Long.parseLong(integer(t.size, false));
    }

    private String integer(int size, boolean unsigned) {
        return switch (size) {
            case 1 -> Integer.toString(unsigned ? in.get() & 0xff : in.get());
            case 2 -> Integer.toString(unsigned ? in.getShort() & 0xffff : in.getShort());
            case 4 -> unsigned ? Integer.toUnsignedString(in.getInt()) : Integer.toString(in.getInt());
            case 8 -> unsigned ? Long.toUnsignedString(in.getLong()) : Long.toString(in.getLong());
            default -> throw new IllegalStateException("integer of " + size);
        };
    }

    // ---- [SerializeReference]

    /** The type named by the last {@code type: {class: , ns: , asm: }}; empty for null. */
    private String managed = "";
    private boolean inReference;

    private void referenced(int indent) {
        if (managed.isEmpty()) return;
        Type t = references.get(managed);
        if (t == null) throw new IllegalStateException("no description of " + managed);
        line(indent);
        out.append("data:");
        inReference = true;
        if (t.children.stream().allMatch(c -> c.type.equals("ManagedReferencesRegistry"))) out.append(" \n");
        else value(t, indent, false);
        inReference = false;
    }

    private void registry(Type t, int indent) {
        line(indent);
        out.append(t.name).append(":\n");
        Type version = t.children.get(0);
        int v = in.getInt(in.position());
        field(version, indent + 2);
        if (v > 1) {
            for (Type c : t.children.subList(1, t.children.size())) field(c, indent + 2);
            end(t);
            return;
        }
        // Version 1 has no count: entries follow each other up to one of a reserved type.
        Type entry = t.children.get(1);
        for (int i = 0; ; i++) {
            int mark = out.length();
            line(indent + 2);
            out.append(String.format("%08x:\n", i));
            for (Type c : entry.children) {
                if (managed.startsWith("Terminus|UnityEngine.DMAT|")) break;
                field(c, indent + 4);
            }
            if (!managed.startsWith("Terminus|UnityEngine.DMAT|")) continue;
            out.setLength(mark);
            managed = "";
            end(t);
            return;
        }
    }

    // ---- values

    private int length() {
        int n = in.getInt();
        if (n < 0 || n > in.remaining()) throw new IllegalStateException("length " + n);
        return n;
    }

    private void end(Type t) {
        if ((t.flags & ALIGN) != 0) align(start);
    }

    private void bytes(int n) {
        hex(in.position(), n);
        skip(n);
    }

    private void hex(int at, int n) {
        for (int i = at; i < at + n; i++) out.append(Character.forDigit(bytes[i] >> 4 & 15, 16)).append(Character.forDigit(bytes[i] & 15, 16));
    }

    /** Asset ids are stored with the two digits of each byte swapped. */
    private String guid(int n) {
        StringBuilder s = new StringBuilder(2 * n);
        for (int i = 0; i < n; i++) {
            int b = in.get();
            s.append(Character.forDigit(b & 15, 16)).append(Character.forDigit(b >> 4 & 15, 16));
        }
        return s.toString();
    }

    private static String number(float f) {
        if (Float.isNaN(f) || Float.isInfinite(f)) return Float.toString(f);
        return number(new BigDecimal(Float.toString(f)), f == 0 && 1 / f < 0, 10);
    }

    private static String number(double d) {
        if (Double.isNaN(d) || Double.isInfinite(d)) return Double.toString(d);
        return number(new BigDecimal(Double.toString(d)), d == 0 && 1 / d < 0, 15);
    }

    private static String number(BigDecimal v, boolean minusZero, int large) {
        if (v.signum() == 0) return minusZero ? "-0" : "0";
        v = v.stripTrailingZeros();
        int exponent = v.precision() - v.scale() - 1;
        if (exponent >= -8 && exponent < large) return v.toPlainString();
        String digits = v.unscaledValue().abs().toString();
        return (v.signum() < 0 ? "-" : "") + digits.charAt(0) + (digits.length() > 1 ? "." + digits.substring(1) : "") + (exponent < 0 ? "e" : "e+") + exponent;
    }

    private void quote(String s, boolean flow) {
        if (plain(s, flow)) {
            out.append(s);
            return;
        }
        if (s.chars().allMatch(c -> c >= ' ' && c <= '~')) {
            out.append('\'').append(s.replace("'", "''")).append('\'');
            return;
        }
        out.append('"');
        s.codePoints().forEach(c -> {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case 0xa0 -> out.append("\\_");
                default -> {
                    if (c >= ' ' && c <= '~') out.append((char) c);
                    else out.append(String.format(c < 0x100 ? "\\x%02X" : c < 0x10000 ? "\\u%04X" : "\\U%08X", c));
                }
            }
        });
        out.append('"');
    }

    private static boolean plain(String s, boolean flow) {
        if (s.isEmpty()) return true;
        if (s.charAt(0) == ' ' || s.charAt(s.length() - 1) == ' ' || s.charAt(s.length() - 1) == ':') return false;
        if ("'\"{}[]@%!&*|>`#,?".indexOf(s.charAt(0)) >= 0 || s.equals("-") || s.startsWith("- ") || s.startsWith(": ")) return false;
        if (s.contains(": ") || s.contains(" #")) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < ' ' || c > '~' || flow && ",{}[]:".indexOf(c) >= 0) return false;
        }
        return true;
    }
}
