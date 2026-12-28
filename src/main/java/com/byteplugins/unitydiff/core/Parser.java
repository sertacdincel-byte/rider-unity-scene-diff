package com.byteplugins.unitydiff.core;

/**
 * Reads the YAML subset Unity writes: block maps and lists, flow maps, quoted and folded scalars.
 * It never throws on odd input; a line it cannot place is counted in {@link #malformed} and skipped.
 */
final class Parser {
    private final String[] lines;
    private final int end;
    private int at;
    int malformed;

    Parser(String[] lines, int start, int end) {
        this.lines = lines;
        this.at = start;
        this.end = end;
    }

    Node parse() {
        skipBlank();
        if (at >= end) return Node.scalar("", false, at, at);
        Node n = block(Text.indent(lines[at]), at);
        while (at < end) {
            if (!Text.blank(lines[at])) malformed++;
            at++;
        }
        return n;
    }

    private void skipBlank() {
        while (at < end && Text.blank(lines[at])) at++;
    }

    private static boolean dash(String s, int col) {
        return col < s.length() && s.charAt(col) == '-' && (col + 1 == s.length() || s.charAt(col + 1) == ' ');
    }

    /** Parses the map or list whose first line is the current one, at column {@code col}. */
    private Node block(int col, int start) {
        return dash(lines[at], col) ? seq(col, start) : map(col, start, null);
    }

    private Node seq(int col, int start) {
        Node seq = new Node(Node.Kind.SEQ, false, "", false, start, at);
        while (true) {
            skipBlank();
            if (at >= end || Text.indent(lines[at]) != col || !dash(lines[at], col)) break;
            int line = at;
            int c = col + 1;
            String s = lines[at];
            while (c < s.length() && s.charAt(c) == ' ') c++;
            Node item;
            if (c >= s.length()) {
                at++;
                item = Node.scalar("", false, line, at);
            } else if (dash(s, c)) {
                item = nestedSeq(c, line);
            } else if (keyEnd(s, c) >= 0) {
                item = map(c, line, s);
            } else {
                item = value(s, c, col, line);
            }
            seq.items.add(item);
        }
        seq.end = seq.items.isEmpty() ? at : seq.items.get(seq.items.size() - 1).end;
        return seq;
    }

    /** {@code - - x}: the inner list starts on the dash line of the outer one. */
    private Node nestedSeq(int col, int start) {
        String saved = lines[at];
        lines[at] = " ".repeat(col) + saved.substring(col);
        try {
            return seq(col, start);
        } finally {
            lines[start] = saved;
        }
    }

    /** {@code inline} is set when the first key sits behind a list dash rather than at its own indent. */
    private Node map(int col, int start, String inline) {
        Node map = new Node(Node.Kind.MAP, false, "", false, start, at);
        boolean first = inline != null;
        while (true) {
            if (!first) {
                skipBlank();
                if (at >= end) break;
            }
            String s = lines[at];
            if (!first) {
                int ind = Text.indent(s);
                if (ind < col || ind == col && dash(s, col)) break;
                if (ind > col) {
                    malformed++;
                    at++;
                    continue;
                }
            }
            first = false;
            int k = keyEnd(s, col);
            if (k < 0) {
                malformed++;
                at++;
                continue;
            }
            String key = unquoteKey(s.substring(col, k));
            int line = at;
            int c = k + 1;
            while (c < s.length() && s.charAt(c) == ' ') c++;
            Node v;
            if (c < s.length()) {
                v = value(s, c, col, line);
            } else {
                at++;
                int mark = at;
                skipBlank();
                int ind = at < end ? Text.indent(lines[at]) : -1;
                if (ind > col && (dash(lines[at], ind) || keyEnd(lines[at], ind) >= 0)) v = block(ind, line);
                else if (ind == col && dash(lines[at], ind)) v = seq(ind, line);
                else if (ind > col) v = folded(new StringBuilder(), col, line);
                else {
                    at = mark;
                    v = Node.scalar("", false, line, at);
                }
            }
            map.entries.add(new Node.Entry(key, v));
        }
        map.end = map.entries.isEmpty() ? at : map.entries.get(map.entries.size() - 1).value().end;
        return map;
    }

    /** The colon that ends the key starting at {@code c}, or -1 when this is not a key. */
    private static int keyEnd(String s, int c) {
        if (c >= s.length()) return -1;
        char q = s.charAt(c);
        int i = c;
        if (q == '\'' || q == '"') {
            i = s.indexOf(q, c + 1);
            if (i < 0) return -1;
            i++;
            return i < s.length() && s.charAt(i) == ':' && (i + 1 == s.length() || s.charAt(i + 1) == ' ') ? i : -1;
        }
        if (q == '{' || q == '[') return -1;
        for (; i < s.length(); i++) {
            if (s.charAt(i) == ':' && (i + 1 == s.length() || s.charAt(i + 1) == ' ')) return i > c ? i : -1;
        }
        return -1;
    }

    private static String unquoteKey(String k) {
        return k.length() > 1 && (k.charAt(0) == '\'' || k.charAt(0) == '"') ? k.substring(1, k.length() - 1) : k;
    }

    /** A value that starts at column {@code c} of the current line; {@code parent} is the indent it must stay inside. */
    private Node value(String s, int c, int parent, int start) {
        char q = s.charAt(c);
        if (q == '\'' || q == '"') return quoted(s, c, q, start);
        if (q == '{' || q == '[') {
            Node n = flowValue(s, c, start);
            if (n != null) return n;
        }
        at++;
        return folded(new StringBuilder(s.substring(c).stripTrailing()), parent, start);
    }

    private Node folded(StringBuilder sb, int parent, int start) {
        int blanks = 0;
        int stop = at;
        while (at < end) {
            String s = lines[at];
            if (Text.blank(s)) {
                blanks++;
                at++;
                continue;
            }
            if (Text.indent(s) <= parent) break;
            if (blanks > 0) sb.append("\n".repeat(blanks));
            else if (sb.length() > 0) sb.append(' ');
            blanks = 0;
            sb.append(s.strip());
            at++;
            stop = at;
        }
        at = stop;
        return Node.scalar(sb.toString(), false, start, at);
    }

    private Node quoted(String s, int c, char q, int start) {
        StringBuilder sb = new StringBuilder();
        int i = c + 1;
        int blanks = 0;
        boolean fresh = false;
        while (true) {
            while (i < s.length()) {
                char ch = s.charAt(i);
                if (ch == q) {
                    if (q == '\'' && i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                        sb.append('\'');
                        i += 2;
                        continue;
                    }
                    at++;
                    return Node.scalar(sb.toString(), true, start, at);
                }
                if (q == '"' && ch == '\\') {
                    if (i + 1 >= s.length()) {
                        i++;
                        fresh = true;
                        continue;
                    }
                    i = escape(s, i + 1, sb);
                    continue;
                }
                sb.append(ch);
                i++;
            }
            at++;
            if (at >= end) {
                malformed++;
                return Node.scalar(sb.toString(), true, start, at);
            }
            blanks = 0;
            while (at < end && Text.blank(lines[at])) {
                blanks++;
                at++;
            }
            if (at >= end) return Node.scalar(sb.toString(), true, start, at);
            s = lines[at];
            i = Text.indent(s);
            if (blanks > 0) sb.append("\n".repeat(blanks));
            else if (!fresh) sb.append(' ');
            fresh = false;
        }
    }

    private static int escape(String s, int i, StringBuilder sb) {
        char c = s.charAt(i);
        int hex = c == 'x' ? 2 : c == 'u' ? 4 : c == 'U' ? 8 : 0;
        if (hex > 0 && i + hex < s.length() + 0 && i + 1 + hex <= s.length()) {
            try {
                sb.appendCodePoint(Integer.parseInt(s.substring(i + 1, i + 1 + hex), 16));
                return i + 1 + hex;
            } catch (IllegalArgumentException ignored) {
                // Not a valid code; keep the characters as they are.
            }
        }
        switch (c) {
            case 'n' -> sb.append('\n');
            case 't' -> sb.append('\t');
            case 'r' -> sb.append('\r');
            case '0' -> sb.append('\0');
            case '_' -> sb.append('\u00a0');
            case 'N' -> sb.append('\u0085');
            case 'L' -> sb.append('\u2028');
            case 'P' -> sb.append('\u2029');
            case 'a' -> sb.append('\u0007');
            case 'b' -> sb.append('\b');
            case 'e' -> sb.append('\u001b');
            case 'f' -> sb.append('\f');
            case 'v' -> sb.append('\u000b');
            default -> sb.append(c);
        }
        return i + 1;
    }

    /** Unity wraps long flow maps after a comma, so the text is joined until its brackets balance. */
    private Node flowValue(String s, int c, int start) {
        StringBuilder sb = new StringBuilder(s.substring(c));
        int line = at + 1;
        while (!balanced(sb)) {
            if (line >= end || line - at > 200) return null;
            sb.append(' ').append(lines[line++].strip());
        }
        int[] pos = {0};
        String text = sb.toString();
        Node n = flow(text, pos, start, line);
        if (n == null || !text.substring(pos[0]).isBlank()) return null;
        at = line;
        return n;
    }

    private static boolean balanced(CharSequence s) {
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (quote == '"' && c == '\\') i++;
                else if (c == quote) quote = 0;
            } else if (c == '\'' || c == '"') quote = c;
            else if (c == '{' || c == '[') depth++;
            else if ((c == '}' || c == ']') && --depth == 0) return true;
        }
        return false;
    }

    private static Node flow(String s, int[] p, int start, int end) {
        ws(s, p);
        if (p[0] >= s.length()) return null;
        char c = s.charAt(p[0]);
        if (c == '{' || c == '[') {
            boolean map = c == '{';
            char close = map ? '}' : ']';
            Node n = new Node(map ? Node.Kind.MAP : Node.Kind.SEQ, true, "", false, start, end);
            p[0]++;
            while (true) {
                ws(s, p);
                if (p[0] >= s.length()) return null;
                if (s.charAt(p[0]) == close) {
                    p[0]++;
                    return n;
                }
                if (s.charAt(p[0]) == ',') {
                    p[0]++;
                    continue;
                }
                if (map) {
                    int k = s.indexOf(':', p[0]);
                    if (k < 0) return null;
                    String key = s.substring(p[0], k).strip();
                    p[0] = k + 1;
                    Node v = flow(s, p, start, end);
                    if (v == null) return null;
                    n.entries.add(new Node.Entry(key, v));
                } else {
                    Node v = flow(s, p, start, end);
                    if (v == null) return null;
                    n.items.add(v);
                }
            }
        }
        if (c == '\'' || c == '"') {
            int e = s.indexOf(c, p[0] + 1);
            if (e < 0) return null;
            Node n = Node.scalar(s.substring(p[0] + 1, e), true, start, end);
            p[0] = e + 1;
            return n;
        }
        int e = p[0];
        while (e < s.length() && ",}]".indexOf(s.charAt(e)) < 0) e++;
        Node n = Node.scalar(s.substring(p[0], e).strip(), false, start, end);
        p[0] = e;
        return n;
    }

    private static void ws(String s, int[] p) {
        while (p[0] < s.length() && Character.isWhitespace(s.charAt(p[0]))) p[0]++;
    }
}
