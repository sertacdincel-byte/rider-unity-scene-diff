package com.byteplugins.unitydiff.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One revision of a Unity text asset, split into its {@code --- !u!<class> &<fileID>} documents. */
public final class UnityFile {
    /** A document; its body is parsed on first use, since most documents of a scene never change. */
    public final class Doc {
        public final String key;
        public final int classId;
        public final long fileId;
        public final boolean stripped;
        /** Header line, and the line after the last one. */
        public final int start;
        public int end;
        private Node body;
        private String type;
        private int malformed;

        Doc(String key, int classId, long fileId, boolean stripped, int start) {
            this.key = key;
            this.classId = classId;
            this.fileId = fileId;
            this.stripped = stripped;
            this.start = start;
        }

        /** The mapping under the type name; never null. */
        public Node body() {
            if (body == null) {
                Parser p = new Parser(lines, start + 1, end);
                Node root = p.parse();
                malformed = p.malformed;
                if (root.kind == Node.Kind.MAP && !root.entries.isEmpty()) {
                    type = root.entries.get(0).key();
                    body = root.entries.get(0).value();
                    if (body.kind != Node.Kind.MAP) body = new Node(Node.Kind.MAP, true, "", false, start + 1, end);
                } else {
                    type = "";
                    body = new Node(Node.Kind.MAP, true, "", false, start + 1, end);
                }
            }
            return body;
        }

        /** Unity's type name as written in the file, e.g. {@code MeshRenderer}. */
        public String type() {
            body();
            return type;
        }

        /** Lines the parser could not place in the tree; they still take part in the completeness check. */
        public int malformed() {
            body();
            return malformed;
        }

        public boolean sameText(Doc o, UnityFile other) {
            if (end - start != o.end - o.start) return false;
            for (int i = 0; i < end - start; i++) if (!lines[start + i].equals(other.lines[o.start + i])) return false;
            return true;
        }
    }

    public final String[] lines;
    /** Documents in file order, keyed by fileID; a repeated anchor gets a {@code #n} suffix. */
    public final Map<String, Doc> docs = new LinkedHashMap<>();
    /** Lines before the first document. */
    public final int preamble;

    private UnityFile(String[] lines) {
        this.lines = lines;
        Doc open = null;
        int first = lines.length;
        Map<String, Integer> seen = new HashMap<>();
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].startsWith("--- !u!")) continue;
            Doc d = header(lines[i], i, seen);
            if (d == null) continue;
            if (open != null) open.end = i;
            else first = i;
            open = d;
            docs.put(d.key, d);
        }
        if (open != null) open.end = lines.length;
        preamble = first;
    }

    private Doc header(String s, int line, Map<String, Integer> seen) {
        int amp = s.indexOf(" &", 7);
        if (amp < 0) return null;
        String rest = s.substring(amp + 2).trim();
        boolean stripped = rest.endsWith(" stripped");
        if (stripped) rest = rest.substring(0, rest.length() - 9).trim();
        try {
            int cls = Integer.parseInt(s.substring(7, amp).trim());
            long id = Long.parseLong(rest);
            int n = seen.merge(rest, 1, Integer::sum);
            return new Doc(n == 1 ? rest : rest + "#" + n, cls, id, stripped, line);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static UnityFile parse(String text) {
        return new UnityFile(Text.lines(text));
    }

    public static UnityFile parse(String text, Lines shared) {
        return new UnityFile(Text.lines(text, shared));
    }

    /** Reads a binary asset without building its whole text. */
    public static UnityFile parse(byte[] binary, Lines shared) throws BinaryAsset.Unreadable {
        return new UnityFile(BinaryAsset.toLines(binary, shared));
    }

    public static UnityFile empty() {
        return new UnityFile(new String[0]);
    }

    /** False for scenes saved in Unity's binary format, Git LFS pointers and anything else that is not text YAML. */
    public static boolean isUnityYaml(String text) {
        return text.startsWith("%YAML", !text.isEmpty() && text.charAt(0) == '\uFEFF' ? 1 : 0);
    }

    public Doc doc(long fileId) {
        return fileId == 0 ? null : docs.get(Long.toString(fileId));
    }

    public List<Doc> ofClass(int classId) {
        List<Doc> out = new ArrayList<>();
        for (Doc d : docs.values()) if (d.classId == classId) out.add(d);
        return out;
    }
}
