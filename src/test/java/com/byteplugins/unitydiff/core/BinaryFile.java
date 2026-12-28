package com.byteplugins.unitydiff.core;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Writes small invented files in Unity's binary format, in any of its versions, for the tests. */
final class BinaryFile {
    static final int ALIGN = 0x4000, FLOW = 0x200000;

    record Node(int level, String type, String name, int version, int flags, boolean array) {}

    private record Saved(int classId, boolean stripped, List<Node> nodes) {}

    private record Item(long id, int type, byte[] data) {}

    /** The values of one object, in the byte order of the file. */
    static final class Data {
        private final ByteBuffer b;

        Data(boolean big) {
            b = order(big);
        }

        Data i(int v) {
            b.putInt(v);
            return this;
        }

        Data l(long v) {
            b.putLong(v);
            return this;
        }

        Data f(float v) {
            b.putFloat(v);
            return this;
        }

        Data bool(boolean v) {
            b.put((byte) (v ? 1 : 0));
            return pad();
        }

        Data s(String v) {
            byte[] t = v.getBytes(StandardCharsets.UTF_8);
            b.putInt(t.length).put(t);
            return pad();
        }

        private Data pad() {
            while (b.position() % 4 != 0) b.put((byte) 0);
            return this;
        }

        byte[] done() {
            return bytes(b);
        }
    }

    private final int format;
    private final boolean big, described;
    private final List<Saved> types = new ArrayList<>();
    private final List<Item> items = new ArrayList<>();
    private final List<String> guids = new ArrayList<>();

    BinaryFile(int format, boolean big, boolean described) {
        this.format = format;
        this.big = big;
        this.described = described;
    }

    static Node node(int level, String type, String name) {
        return new Node(level, type, name, 1, 0, false);
    }

    static List<Node> string(int level, String name) {
        return List.of(node(level, "string", name), new Node(level + 1, "Array", "Array", 1, ALIGN, true), node(level + 2, "int", "size"), node(level + 2, "char", "data"));
    }

    static List<Node> reference(int level, String type, String name) {
        return List.of(new Node(level, type, name, 1, FLOW, false), node(level + 1, "int", "m_FileID"), node(level + 1, "SInt64", "m_PathID"));
    }

    BinaryFile type(int classId, boolean stripped, List<Node> nodes) {
        types.add(new Saved(classId, stripped, nodes));
        return this;
    }

    BinaryFile object(long id, int type, byte[] data) {
        items.add(new Item(id, type, data));
        return this;
    }

    BinaryFile external(String guid) {
        guids.add(guid);
        return this;
    }

    Data data() {
        return new Data(big);
    }

    byte[] write() {
        ByteBuffer body = order(big);
        List<Integer> at = new ArrayList<>();
        for (Item o : items) {
            while (body.position() % 8 != 0) body.put((byte) 0);
            at.add(body.position());
            body.put(o.data);
        }
        ByteBuffer m = order(big);
        text(m, "2099.1.0f1");
        m.putInt(19).put((byte) (described ? 1 : 0)).putInt(types.size());
        for (Saved t : types) type(m, t);
        m.putInt(items.size());
        for (int i = 0; i < items.size(); i++) {
            Item o = items.get(i);
            Saved t = types.get(o.type);
            if (format >= 14) {
                align(m);
                m.putLong(o.id);
            } else {
                m.putInt((int) o.id);
            }
            if (format >= 22) m.putLong(at.get(i));
            else m.putInt(at.get(i));
            m.putInt(o.data.length);
            m.putInt(format >= 16 ? o.type : t.classId);
            if (format < 16) m.putInt(t.classId);
            if (format == 16) m.putShort((short) 0);
            if (format == 15 || format == 16) m.put((byte) (t.stripped ? 1 : 0));
        }
        m.putInt(0).putInt(guids.size());
        for (String g : guids) {
            text(m, "");
            // Unity stores the two digits of each byte swapped.
            for (int i = 0; i < 32; i += 2) m.put((byte) Integer.parseInt("" + g.charAt(i + 1) + g.charAt(i), 16));
            m.putInt(3);
            text(m, "");
        }
        if (format >= 20) m.putInt(0);
        text(m, "");
        byte[] meta = bytes(m), data = bytes(body);
        int head = format >= 22 ? 48 : 20, start = head + meta.length + 15 & ~15, size = start + data.length;
        ByteBuffer f = ByteBuffer.allocate(size);
        if (format >= 22) f.putLong(0).putInt(format).putInt(0).put((byte) (big ? 1 : 0)).position(20).putInt(meta.length).putLong(size).putLong(start);
        else f.putInt(meta.length).putInt(size).putInt(format).putInt(start).put((byte) (big ? 1 : 0));
        f.position(head).put(meta).position(start).put(data);
        return f.array();
    }

    private void type(ByteBuffer m, Saved t) {
        m.putInt(t.classId);
        if (format >= 16) m.put((byte) (t.stripped ? 1 : 0));
        if (format >= 17) m.putShort((short) (t.classId == 114 ? 0 : -1));
        if (format < 16 ? t.classId < 0 : t.classId == 114) m.put(new byte[16]);
        m.put(new byte[16]);
        if (!described) return;
        ByteBuffer names = order(big);
        m.putInt(t.nodes.size());
        int length = m.position();
        m.putInt(0);
        for (int i = 0; i < t.nodes.size(); i++) {
            Node n = t.nodes.get(i);
            m.putShort((short) n.version).put((byte) n.level).put((byte) (n.array ? 1 : 0));
            m.putInt(names.position());
            text(names, n.type);
            m.putInt(names.position());
            text(names, n.name);
            m.putInt(size(n.type)).putInt(i).putInt(n.flags);
            if (format >= 19) m.putLong(0);
        }
        m.putInt(length, names.position()).put(bytes(names));
        if (format >= 21) m.putInt(0);
    }

    private static int size(String type) {
        return switch (type) {
            case "bool", "char" -> 1;
            case "int", "float" -> 4;
            case "SInt64" -> 8;
            default -> -1;
        };
    }

    private static ByteBuffer order(boolean big) {
        return ByteBuffer.allocate(1 << 16).order(big ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
    }

    private static void align(ByteBuffer b) {
        while (b.position() % 4 != 0) b.put((byte) 0);
    }

    private static void text(ByteBuffer b, String s) {
        b.put(s.getBytes(StandardCharsets.UTF_8)).put((byte) 0);
    }

    private static byte[] bytes(ByteBuffer b) {
        return java.util.Arrays.copyOf(b.array(), b.position());
    }
}
