package com.byteplugins.unitydiff.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A type declared in a C# file, reduced to what Unity serializes. */
final class ScriptInfo {
    record Field(String name, String type, String init, String header, String tooltip, List<String> formerNames, int order) {}

    final String name;
    final String kind;
    final boolean partial;
    /** First entry of the base list without type arguments, or null. */
    final String base;
    final ScriptInfo outer;
    final Map<String, Field> fields = new LinkedHashMap<>();
    final Map<String, String> constants = new LinkedHashMap<>();
    final Map<String, Long> enumValues = new LinkedHashMap<>();
    final Map<String, ScriptInfo> nested = new LinkedHashMap<>();

    ScriptInfo(String name, String kind, boolean partial, String base, ScriptInfo outer) {
        this.name = name;
        this.kind = kind;
        this.partial = partial;
        this.base = base;
        this.outer = outer;
    }

    /** All top-level types of a file. */
    static List<ScriptInfo> parse(String source) {
        ScriptInfo root = new ScriptInfo("", "file", false, null, null);
        new Reader(clean(source.startsWith("\uFEFF") ? source.substring(1) : source)).body(0, root);
        return new ArrayList<>(root.nested.values());
    }

    /** Blanks comments and preprocessor lines, so every {@code #if} branch counts as present. */
    private static String clean(String s) {
        StringBuilder b = new StringBuilder(s.length());
        boolean lineStart = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            char n = i + 1 < s.length() ? s.charAt(i + 1) : 0;
            if (c == '/' && n == '/' || c == '#' && lineStart) {
                while (i < s.length() && s.charAt(i) != '\n') i++;
                b.append('\n');
                lineStart = true;
                continue;
            }
            if (c == '/' && n == '*') {
                int e = s.indexOf("*/", i + 2);
                i = e < 0 ? s.length() : e + 1;
                b.append(' ');
                continue;
            }
            if (c == '"' || c == '\'') {
                int e = Reader.skipLiteral(s, i);
                b.append(s, i, e);
                i = e - 1;
                lineStart = false;
                continue;
            }
            b.append(c);
            if (c == '\n') lineStart = true;
            else if (!Character.isWhitespace(c)) lineStart = false;
        }
        return b.toString();
    }

    private static final class Reader {
        private final String s;

        Reader(String s) {
            this.s = s;
        }

        /** Index after the string or char literal that starts at {@code i}. */
        static int skipLiteral(String s, int i) {
            char q = s.charAt(i);
            boolean verbatim = q == '"' && i > 0 && (s.charAt(i - 1) == '@' || i > 1 && s.charAt(i - 1) == '$' && s.charAt(i - 2) == '@');
            for (int j = i + 1; j < s.length(); j++) {
                char c = s.charAt(j);
                if (c == '\\' && !verbatim) j++;
                else if (c == q) {
                    if (verbatim && j + 1 < s.length() && s.charAt(j + 1) == '"') j++;
                    else return j + 1;
                } else if (c == '\n' && !verbatim) return j;
            }
            return s.length();
        }

        private int close(int i, char open, char shut) {
            int depth = 0;
            for (; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '"' || c == '\'') i = skipLiteral(s, i) - 1;
                else if (c == open) depth++;
                else if (c == shut && --depth == 0) return i + 1;
            }
            return s.length();
        }

        /** Reads members until the closing brace; returns the index after it. */
        int body(int i, ScriptInfo owner) {
            int start = i;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '"' || c == '\'') i = skipLiteral(s, i);
                else if (c == '(') i = close(i, '(', ')');
                else if (c == '[' && s.substring(start, i).isBlank()) i = close(i, '[', ']');
                else if (c == ';') {
                    member(s.substring(start, i), owner, null);
                    start = ++i;
                } else if (c == '}') {
                    return i + 1;
                } else if (c == '{') {
                    String head = s.substring(start, i);
                    ScriptInfo t = type(head, owner);
                    if (t != null) {
                        if (t.kind.equals("namespace")) {
                            i = body(i + 1, owner);
                        } else if (t.kind.equals("enum")) {
                            int e = close(i, '{', '}');
                            enumBody(s.substring(i + 1, Math.max(i + 1, e - 1)), t);
                            i = e;
                        } else {
                            i = body(i + 1, t);
                        }
                        if (!t.kind.equals("namespace")) owner.nested.putIfAbsent(t.name, t);
                        start = i;
                    } else if (topLevelAssign(head)) {
                        i = close(i, '{', '}');
                    } else {
                        int e = close(i, '{', '}');
                        int k = e;
                        while (k < s.length() && Character.isWhitespace(s.charAt(k))) k++;
                        String init = null;
                        if (k < s.length() && s.charAt(k) == '=' && !head.contains("(")) {
                            int semi = k;
                            while (semi < s.length() && s.charAt(semi) != ';') {
                                char d = s.charAt(semi);
                                if (d == '"' || d == '\'') semi = skipLiteral(s, semi);
                                else if (d == '{') semi = close(semi, '{', '}');
                                else semi++;
                            }
                            init = s.substring(k + 1, Math.min(semi, s.length())).strip();
                            e = Math.min(s.length(), semi + 1);
                        }
                        if (head.contains("field:")) member(head, owner, init == null ? "" : init);
                        i = e;
                        start = i;
                    }
                } else {
                    i++;
                }
            }
            return i;
        }

        private static boolean topLevelAssign(String h) {
            int depth = 0;
            for (int i = 0; i < h.length(); i++) {
                char c = h.charAt(i);
                if (c == '"' || c == '\'') i = skipLiteral(h, i) - 1;
                else if (c == '(' || c == '[' || c == '<') depth++;
                else if (c == ')' || c == ']' || c == '>') depth--;
                else if (c == '=' && depth <= 0) return true;
            }
            return false;
        }

        private static final java.util.regex.Pattern TYPE = java.util.regex.Pattern.compile(
                "(?:^|\\s)(partial\\s+)?(class|struct|interface|enum|record|namespace)\\s+([\\w.]+)\\s*(?:<[^{]*?>)?\\s*(?::\\s*([\\w.:]+))?");

        private static ScriptInfo type(String head, ScriptInfo owner) {
            String h = stripAttributes(head, null).strip();
            if (h.contains("(") && !h.contains("where")) return null;
            java.util.regex.Matcher m = TYPE.matcher(h);
            if (!m.find()) return null;
            String kind = m.group(2);
            String base = m.group(4);
            if (base != null) base = base.substring(base.lastIndexOf('.') + 1);
            return new ScriptInfo(m.group(3), kind, m.group(1) != null || h.contains("partial "), base, owner);
        }

        private static void enumBody(String b, ScriptInfo t) {
            long next = 0;
            for (String e : splitTop(b)) {
                String x = stripAttributes(e, null).strip();
                if (x.isEmpty()) continue;
                int eq = x.indexOf('=');
                String n = (eq < 0 ? x : x.substring(0, eq)).strip();
                if (eq >= 0) {
                    Long v = integer(x.substring(eq + 1).strip(), t);
                    if (v == null) return;
                    next = v;
                }
                t.enumValues.put(n, next++);
            }
        }

        private static Long integer(String x, ScriptInfo t) {
            try {
                int sh = x.indexOf("<<");
                if (sh > 0) return Long.parseLong(x.substring(0, sh).strip()) << Long.parseLong(x.substring(sh + 2).strip());
                if (x.startsWith("0x") || x.startsWith("0X")) return Long.parseLong(x.substring(2).replace("_", ""), 16);
                if (t.enumValues.containsKey(x)) return t.enumValues.get(x);
                return Long.parseLong(x.replace("_", ""));
            } catch (NumberFormatException e) {
                return null;
            }
        }

        private static List<String> splitTop(String b) {
            List<String> out = new ArrayList<>();
            int depth = 0, from = 0;
            for (int i = 0; i < b.length(); i++) {
                char c = b.charAt(i);
                if (c == '"' || c == '\'') i = skipLiteral(b, i) - 1;
                else if ("([{<".indexOf(c) >= 0) depth++;
                else if (")]}>".indexOf(c) >= 0) depth--;
                else if (c == ',' && depth <= 0) {
                    out.add(b.substring(from, i));
                    from = i + 1;
                }
            }
            out.add(b.substring(from));
            return out;
        }

        /** Removes leading {@code [..]} groups, appending each one's content to {@code into}. */
        private static String stripAttributes(String h, List<String> into) {
            String x = h.stripLeading();
            while (x.startsWith("[")) {
                int e = new Reader(x).close(0, '[', ']');
                if (into != null) into.add(x.substring(1, Math.max(1, e - 1)));
                x = x.substring(Math.min(e, x.length())).stripLeading();
            }
            return x;
        }

        private static final java.util.Set<String> MODIFIERS = java.util.Set.of("public", "private", "protected", "internal",
                "static", "const", "readonly", "volatile", "new", "unsafe", "required", "virtual", "override", "sealed", "abstract", "extern", "partial", "event");

        private static void member(String text, ScriptInfo owner, String propertyInit) {
            List<String> attrs = new ArrayList<>();
            String x = stripAttributes(text, attrs);
            java.util.Set<String> mods = new java.util.HashSet<>();
            while (true) {
                int e = 0;
                while (e < x.length() && Character.isLetter(x.charAt(e))) e++;
                if (e == 0 || e >= x.length() || !Character.isWhitespace(x.charAt(e)) || !MODIFIERS.contains(x.substring(0, e))) break;
                mods.add(x.substring(0, e));
                x = x.substring(e).stripLeading();
            }
            if (mods.contains("event") || x.startsWith("using ") || x.startsWith("return ") || x.startsWith("delegate ")) return;
            int t = typeEnd(x);
            if (t <= 0) return;
            String type = x.substring(0, t).replaceAll("\\s+", "");
            String rest = x.substring(t).strip();
            String all = String.join(", ", attrs);
            boolean backing = propertyInit != null;
            boolean serialized = (mods.contains("public") && !backing || all.matches("(?s).*\\bSerialize(Field|Reference)\\b.*"))
                    && !all.matches("(?s).*\\bNonSerialized\\b.*")
                    && !mods.contains("static") && !mods.contains("const") && !mods.contains("readonly");
            for (String part : backing ? List.of(rest) : splitTop(rest)) {
                int eq = part.indexOf('=');
                if (eq >= 0 && part.startsWith("=>", eq)) return;
                String n = (eq < 0 ? part : part.substring(0, eq)).strip();
                if (!n.matches("@?\\w+")) return;
                if (n.startsWith("@")) n = n.substring(1);
                String init = backing ? propertyInit : eq < 0 ? "" : part.substring(eq + 1).strip();
                if (mods.contains("const") || mods.contains("static") && mods.contains("readonly")) owner.constants.put(n, init);
                if (!serialized) continue;
                if (backing) n = "<" + n + ">k__BackingField";
                owner.fields.put(n, new Field(n, type, init, argument(all, "Header"), argument(all, "Tooltip"), former(all), owner.fields.size()));
            }
        }

        /** End of the type at the start of a declaration, generics and array ranks included. */
        private static int typeEnd(String x) {
            int i = 0;
            while (i < x.length() && (Character.isLetterOrDigit(x.charAt(i)) || x.charAt(i) == '_' || x.charAt(i) == '.' || x.charAt(i) == ':')) i++;
            if (i == 0) return 0;
            while (i < x.length()) {
                char c = x.charAt(i);
                if (c == '<') i = new Reader(x).close(i, '<', '>');
                else if (c == '[') i = new Reader(x).close(i, '[', ']');
                else if (c == '?' || c == '*') i++;
                else if (Character.isWhitespace(c)) {
                    int k = i;
                    while (k < x.length() && Character.isWhitespace(x.charAt(k))) k++;
                    if (k < x.length() && (x.charAt(k) == '<' || x.charAt(k) == '[')) i = k;
                    else return i;
                } else return i;
            }
            return i;
        }

        private static String argument(String attrs, String name) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b" + name + "\\s*\\(\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(attrs);
            return m.find() ? m.group(1).replace("\\\"", "\"").replace("\\n", "\n") : null;
        }

        private static List<String> former(String attrs) {
            List<String> out = new ArrayList<>();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\bFormerlySerializedAs\\s*\\(\\s*\"([^\"]*)\"").matcher(attrs);
            while (m.find()) out.add(m.group(1));
            return out;
        }
    }
}
