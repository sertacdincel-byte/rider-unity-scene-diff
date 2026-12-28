package com.byteplugins.unitydiff.core;

import java.util.ArrayList;
import java.util.List;

/**
 * One value of a Unity YAML document. Lines are absolute 0-based file lines, {@code end} exclusive;
 * {@code start} is the line of the key (or of the list dash) that introduces the value.
 */
public final class Node {
    public enum Kind { SCALAR, MAP, SEQ }

    public record Entry(String key, Node value) {}

    public final Kind kind;
    /** True for {@code {a: 1}} and {@code []}: the whole value is one unit on screen. */
    public final boolean flow;
    /** Scalar text with quotes removed and folded lines joined; empty for containers. */
    public final String text;
    public final boolean quoted;
    public final List<Entry> entries = new ArrayList<>();
    public final List<Node> items = new ArrayList<>();
    public final int start;
    public int end;

    Node(Kind kind, boolean flow, String text, boolean quoted, int start, int end) {
        this.kind = kind;
        this.flow = flow;
        this.text = text;
        this.quoted = quoted;
        this.start = start;
        this.end = end;
    }

    static Node scalar(String text, boolean quoted, int start, int end) {
        return new Node(Kind.SCALAR, false, text, quoted, start, end);
    }

    public Node get(String key) {
        for (Entry e : entries) if (e.key.equals(key)) return e.value;
        return null;
    }

    public String str(String key) {
        Node n = get(key);
        return n == null || n.kind != Kind.SCALAR ? null : n.text;
    }

    public boolean isScalar() {
        return kind == Kind.SCALAR;
    }

    public boolean isEmptySeq() {
        return kind == Kind.SEQ && items.isEmpty();
    }

    /** The fileID of a {@code {fileID: …}} reference, or 0. */
    public long fileId() {
        return Text.parseLong(str("fileID"));
    }

    public String guid() {
        return str("guid");
    }

    public boolean isRef() {
        return kind == Kind.MAP && flow && get("fileID") != null;
    }

    /** Value equality that ignores layout: quoting style, line wrapping and indentation. */
    public boolean sameAs(Node o) {
        if (o == null || kind != o.kind) return false;
        switch (kind) {
            case SCALAR:
                return text.equals(o.text);
            case MAP:
                if (entries.size() != o.entries.size()) return false;
                for (int i = 0; i < entries.size(); i++) {
                    Entry a = entries.get(i), b = o.entries.get(i);
                    if (!a.key.equals(b.key) || !a.value.sameAs(b.value)) return false;
                }
                return true;
            default:
                if (items.size() != o.items.size()) return false;
                for (int i = 0; i < items.size(); i++) if (!items.get(i).sameAs(o.items.get(i))) return false;
                return true;
        }
    }

    /** Compact one-line form, used for matching list elements and as a display fallback. */
    public String compact() {
        StringBuilder sb = new StringBuilder();
        compact(sb);
        return sb.toString();
    }

    private void compact(StringBuilder sb) {
        switch (kind) {
            case SCALAR -> sb.append(text);
            case MAP -> {
                sb.append('{');
                for (int i = 0; i < entries.size(); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(entries.get(i).key).append(": ");
                    entries.get(i).value.compact(sb);
                }
                sb.append('}');
            }
            case SEQ -> {
                sb.append('[');
                for (int i = 0; i < items.size(); i++) {
                    if (i > 0) sb.append(", ");
                    items.get(i).compact(sb);
                }
                sb.append(']');
            }
        }
    }
}
