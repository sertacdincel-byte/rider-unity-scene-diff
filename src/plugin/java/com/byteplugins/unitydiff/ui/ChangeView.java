package com.byteplugins.unitydiff.ui;

import com.byteplugins.unitydiff.core.Change.Component;
import com.byteplugins.unitydiff.core.Change.Field;
import com.byteplugins.unitydiff.core.Change.Kind;
import com.byteplugins.unitydiff.core.Change.Obj;
import com.byteplugins.unitydiff.core.Change.Raw;
import com.byteplugins.unitydiff.core.Change.State;
import com.byteplugins.unitydiff.core.Change.Status;
import com.byteplugins.unitydiff.core.SceneDiff;
import com.byteplugins.unitydiff.core.Value;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** "By change": the same edit on many objects is one row. */
final class ChangeView {
    private static final int VALUES_PER_FIELD = 4, RAW_LINES = 12;

    private final SceneDiff.Result result;
    private final boolean minor;
    /** Rows the user unfolded, by key. */
    private final Set<String> open;
    private final Runnable rebuild;
    private final List<Sheet.Row> rows = new ArrayList<>();

    ChangeView(SceneDiff.Result result, boolean minor, Set<String> open, Runnable rebuild) {
        this.result = result;
        this.minor = minor;
        this.open = open;
        this.rebuild = rebuild;
    }

    private static final class Edit {
        final String label, before, after;
        final Field sample;
        final Set<Obj> objects = new LinkedHashSet<>();
        int times;

        Edit(String label, Field f) {
            this.label = label;
            this.sample = f;
            before = Words.text(f.before);
            after = Words.text(f.after);
        }
    }

    /** All edits of one component type. */
    private static final class Type {
        final int classId;
        final String title;
        final Map<String, Edit> edits = new LinkedHashMap<>();
        final Set<Obj> objects = new HashSet<>();
        boolean overrides = true;

        Type(int classId, String title) {
            this.classId = classId;
            this.title = title;
        }
    }

    List<Sheet.Row> build() {
        objects();
        Map<String, Type> types = new LinkedHashMap<>(), settings = new LinkedHashMap<>(), embedded = new LinkedHashMap<>();
        Map<String, List<Obj>> components = new LinkedHashMap<>();
        Map<String, Component> sample = new LinkedHashMap<>();
        Map<String, Edit> script = new LinkedHashMap<>();
        Map<String, Set<String>> scriptFields = new LinkedHashMap<>();
        for (Obj o : result.objects) {
            for (Component c : o.components) {
                if (c.status != Status.CHANGED) {
                    if (o.status != Status.CHANGED) continue;
                    String k = c.status + "|" + c.classId + "|" + c.type;
                    components.computeIfAbsent(k, x -> new ArrayList<>()).add(o);
                    sample.putIfAbsent(k, c);
                    continue;
                }
                Map<String, Type> into = o.kind == Kind.SCENE_SETTINGS ? settings : o.kind == Kind.EMBEDDED_ASSET ? embedded : types;
                String title = Words.type(c.classId, c.type);
                for (Field f : c.fields()) {
                    if (f.quiet != null && !minor) continue;
                    if (f.quiet == null && (f.state == State.SCRIPT_ADDED || f.state == State.SCRIPT_REMOVED) && !f.path.contains("/")) {
                        String k = f.state + "|" + title;
                        Edit e = script.computeIfAbsent(k, x -> new Edit(title, f));
                        e.objects.add(o);
                        e.times++;
                        scriptFields.computeIfAbsent(k, x -> new LinkedHashSet<>()).add(f.label);
                        continue;
                    }
                    if (f.quiet == null && f.state == State.SCRIPT_RENAMED && f.formerLabel != null) {
                        Edit e = script.computeIfAbsent(f.state + "|" + title + "|" + f.path + "|" + Groups.exact(f.before) + "|" + Groups.exact(f.after), x -> new Edit(title, f));
                        e.objects.add(o);
                        e.times++;
                        continue;
                    }
                    Type t = into.computeIfAbsent(title, x -> new Type(c.classId, title));
                    String label = f.label.isEmpty() ? title : f.label.replaceAll("Element \\d+ / ", "");
                    Edit e = t.edits.computeIfAbsent(f.state + "|" + f.quiet + "|" + label + "|" + Groups.exact(f.before) + "|" + Groups.exact(f.after), x -> new Edit(label, f));
                    e.objects.add(o);
                    e.times++;
                    t.objects.add(o);
                    t.overrides &= f.state == State.OVERRIDE_ADDED || f.state == State.OVERRIDE_CHANGED || f.state == State.OVERRIDE_REMOVED;
                }
            }
        }
        if (!components.isEmpty()) {
            section(Glyph.CUBE, "Component’ler", components.values().stream().mapToInt(List::size).sum() + "");
            components.forEach((k, l) -> {
                Component c = sample.get(k);
                boolean add = c.status == Status.ADDED;
                Item r = new Item(add ? "+" : "−", Words.type(c.classId, c.type), Groups.names(l));
                r.color = add ? Theme.ADD : Theme.DEL;
                r.tint = true;
                r.struck = !add;
                r.right = l.size() + (add ? " yeni" : " silinen");
                r.objects = l;
                r.place = first(c);
                add(r);
            });
        }
        if (!script.isEmpty()) {
            section(Glyph.CODE, "Script kaynaklı", Words.objects((int) script.values().stream().flatMap(e -> e.objects.stream()).distinct().count()));
            script.forEach((k, e) -> {
                if (e.sample.state == State.SCRIPT_RENAMED) {
                    Item r = new Item("~", e.label, Groups.names(List.copyOf(e.objects)));
                    r.text = e.sample.formerLabel + " → " + e.sample.label + (e.before.equals(e.after) ? "" : ", değeri " + e.before + " → " + e.after);
                    r.right = "adı değişti, " + Words.objects(e.objects.size());
                    r.objects = List.copyOf(e.objects);
                    r.place = Sheet.Place.of(e.sample);
                    add(r);
                    return;
                }
                boolean add = e.sample.state == State.SCRIPT_ADDED;
                Set<String> names = scriptFields.get(k);
                Item r = new Item(add ? "+" : "−", e.label, Groups.names(List.copyOf(e.objects)));
                r.color = add ? Theme.ADD : Theme.DEL;
                r.tint = true;
                r.struck = !add;
                r.text = String.join(", ", names);
                r.right = names.size() + (add ? " yeni alan" : " silinen alan");
                r.objects = List.copyOf(e.objects);
                r.place = Sheet.Place.of(e.sample);
                add(r);
            });
        }
        types.values().stream().sorted(Comparator.comparingInt((Type t) -> -t.objects.size())).forEach(t -> {
            section(Glyph.of(t.classId), t.title, Words.objects(t.objects.size()) + (t.overrides ? ", prefab override" : ""));
            edits(t, false);
        });
        block(settings, Glyph.GEAR, Words.SETTINGS);
        block(embedded, Glyph.ASSET, Words.EMBEDDED);
        raw();
        if (rows.isEmpty()) rows.add(new Message(Words.nothing(result)));
        return rows;
    }

    private void block(Map<String, Type> types, Glyph g, String title) {
        if (types.isEmpty()) return;
        section(g, title, types.values().stream().mapToInt(t -> t.edits.size()).sum() + "");
        types.values().forEach(t -> edits(t, true));
    }

    private void edits(Type t, boolean named) {
        Map<String, List<Edit>> byLabel = new LinkedHashMap<>();
        for (Edit e : t.edits.values()) byLabel.computeIfAbsent(e.label, k -> new ArrayList<>()).add(e);
        byLabel.forEach((label, l) -> {
            l.sort(Comparator.comparingInt(e -> -e.times));
            String key = t.title + "/" + label;
            boolean all = open.contains(key) || l.size() <= VALUES_PER_FIELD + 1;
            for (Edit e : all ? l : l.subList(0, VALUES_PER_FIELD)) add(edit(e, named && t.classId != 21 ? t.title : null));
            if (l.size() <= VALUES_PER_FIELD + 1) return;
            Item r = new Item("", label, all ? "" : (l.size() - VALUES_PER_FIELD) + " farklı değer daha");
            r.color = Theme.MUTED;
            r.right = all ? "daralt" : l.subList(VALUES_PER_FIELD, l.size()).stream().mapToInt(e -> e.times).sum() + " kez";
            r.arrow = all ? Glyph.DOWN : Glyph.RIGHT;
            r.click = () -> {
                if (!open.remove(key)) open.add(key);
                rebuild.run();
            };
            add(r);
        });
    }

    private Item edit(Edit e, String type) {
        Field f = e.sample;
        List<Obj> l = List.copyOf(e.objects);
        String who = l.get(0).kind == Kind.SCENE_SETTINGS ? "" : Groups.names(l);
        String sub = type == null ? who : who.isEmpty() ? type : type + ", " + who;
        boolean add = f.before == null && f.after != null && f.state != State.ORDER, del = f.after == null && f.before != null;
        Item r = new Item(f.quiet != null ? "" : add ? "+" : del ? "−" : "~", e.label, f.quiet == null ? sub : Words.quietName(f.quiet) + (sub.isEmpty() ? "" : ", " + sub));
        r.color = f.quiet != null ? Theme.MUTED : add ? Theme.ADD : del ? Theme.DEL : Theme.CHANGE;
        r.struck = del && f.quiet == null;
        r.tint = add || del;
        r.quiet = f.quiet != null;
        r.before = f.before;
        r.after = f.after;
        if (f.state == State.ORDER) {
            r.after = null;
            r.text = "Sıra değişti" + (e.after.isEmpty() ? "" : ": " + e.after);
        }
        r.right = l.get(0).kind == Kind.SCENE_SETTINGS && e.times == 1 ? "" : e.times == l.size() ? Words.objects(l.size()) : e.times + " kez, " + Words.objects(l.size());
        r.objects = l;
        r.place = Sheet.Place.of(f);
        return r;
    }

    private static Sheet.Place first(Component c) {
        List<Field> f = c.fields();
        return f.isEmpty() ? null : Sheet.Place.of(f.get(0));
    }

    private void objects() {
        Map<String, List<Obj>> groups = new LinkedHashMap<>();
        Set<String> whole = new HashSet<>();
        for (Obj o : result.objects) if (o.status != Status.CHANGED && scene(o)) whole.add(o.status + o.path);
        Map<String, Integer> inside = new LinkedHashMap<>();
        int total = 0;
        for (Obj o : result.objects) {
            if (o.status == Status.CHANGED) continue;
            total++;
            // Children of an added object are part of it, not news of their own.
            String root = null;
            if (scene(o)) for (String p = Groups.parent(o.path); !p.isEmpty(); p = Groups.parent(p)) if (whole.contains(o.status + p)) root = p;
            if (root != null) inside.merge(o.status + "|" + Groups.parent(root), 1, Integer::sum);
            else groups.computeIfAbsent(o.status + "|" + (scene(o) ? Groups.parent(o.path) : "\0" + o.kind), k -> new ArrayList<>()).add(o);
        }
        if (total == 0) return;
        section(Glyph.CUBE, "Objeler", total + "");
        groups.forEach((k, l) -> {
            Obj o = l.get(0);
            boolean add = o.status == Status.ADDED;
            Item r = new Item(add ? "+" : "−", Groups.names(l), l.size() == 1 && o.source != null ? "prefab: " + Words.text(o.source) : "");
            r.color = add ? Theme.ADD : Theme.DEL;
            r.tint = true;
            r.struck = !add;
            r.text = o.kind == Kind.SCENE_SETTINGS ? Words.SETTINGS : o.kind == Kind.EMBEDDED_ASSET ? Words.EMBEDDED : Groups.parent(o.path).isEmpty() ? "en üst düzey" : Groups.spaced(Groups.parent(o.path));
            int deep = inside.getOrDefault(k, 0);
            r.right = l.size() + (add ? " yeni" : " silinen") + (deep == 0 ? " obje" : ", altında " + deep);
            r.objects = List.copyOf(l);
            r.place = o.components.isEmpty() ? null : first(o.components.get(0));
            add(r);
        });
    }

    private static boolean scene(Obj o) {
        return o.kind == Kind.GAME_OBJECT || o.kind == Kind.PREFAB_INSTANCE;
    }

    private void raw() {
        if (result.raw.isEmpty()) return;
        section(Glyph.WARN, "Diğer ham değişiklikler", result.raw.size() + "");
        rows.add(new Message(result.conflictMarkers ? "Bu dosyaya git conflict işaretleri (<<<<<<<, >>>>>>>) commit’lenmiş. Farklar dosyadaki halleriyle gösteriliyor."
                : "Bu farkları yorumlayamıyoruz, dosyadaki halleriyle gösteriyoruz."));
        for (Raw w : result.raw) {
            String key = "raw" + w.oldLine() + "/" + w.newLine();
            int n = w.removed().size() + w.added().size();
            Item head = new Item("~", w.path().isEmpty() ? "Dosya başlığı" : w.path().substring(w.path().lastIndexOf('/') + 1), w.type());
            head.right = n + " satır";
            head.place = new Sheet.Place(w.oldLine(), w.newLine());
            add(head);
            List<Sheet.Row> l = new ArrayList<>();
            for (int i = 0; i < w.removed().size(); i++) l.add(new Line("− ", w.removed().get(i), Theme.DEL, new Sheet.Place(w.oldLine() + i, -1)));
            for (int i = 0; i < w.added().size(); i++) l.add(new Line("+ ", w.added().get(i), Theme.ADD, new Sheet.Place(-1, w.newLine() + i)));
            boolean all = n <= RAW_LINES || open.contains(key);
            rows.addAll(all ? l : l.subList(0, RAW_LINES));
            if (n > RAW_LINES) {
                Item more = new Item("", all ? "Daralt" : (n - RAW_LINES) + " satır daha", "");
                more.color = Theme.MUTED;
                more.arrow = all ? Glyph.DOWN : Glyph.RIGHT;
                more.click = () -> {
                    if (!open.remove(key)) open.add(key);
                    rebuild.run();
                };
                add(more);
            }
        }
    }

    private void section(Glyph g, String title, String right) {
        rows.add(new Section(g, title, right));
    }

    private void add(Item r) {
        r.copy = (r.sign + " " + r.label + (r.sub.isEmpty() ? "" : "  (" + r.sub + ")")
                + (r.before == null && r.after == null ? r.text.isEmpty() ? "" : ": " + r.text : ": " + Words.text(r.before) + " → " + Words.text(r.after)) + (r.right.isEmpty() ? "" : "  [" + r.right + "]")).strip();
        rows.add(r);
    }

    static final class Section extends Sheet.Row {
        private final Glyph glyph;
        private final String title, right;

        Section(Glyph glyph, String title, String right) {
            this.glyph = glyph;
            this.title = title;
            this.right = right;
            copy = title + "  [" + right + "]";
            height = Theme.px(38);
        }

        @Override
        void paint(Graphics2D g, int y, int w) {
            g.setColor(Theme.HEAD);
            g.fillRect(0, y, w, height);
            g.setColor(Theme.LINE);
            g.fillRect(0, y, w, 1);
            int s = Theme.px(16);
            glyph.paint(g, Theme.TEXT, Theme.px(14), y + (height - s) / 2.0, s);
            int r = Theme.textRight(g, right, Theme.small(), Theme.MUTED, w - Theme.px(14), y, height, w / 2);
            Theme.text(g, title, Theme.font(Font.BOLD, 1), Theme.TEXT, Theme.px(38), y, height, w - r - Theme.px(66));
        }
    }

    static final class Message extends Sheet.Row {
        Message(String s) {
            copy = s;
            height = Theme.px(38);
        }

        @Override
        void paint(Graphics2D g, int y, int w) {
            Theme.text(g, copy, Theme.plain(), Theme.MUTED, Theme.px(38), y, height, w - Theme.px(52));
        }
    }

    private static final class Line extends Sheet.Row {
        private final String text;
        private final Color color;

        Line(String sign, String s, Color color, Sheet.Place place) {
            this.color = color;
            this.place = place;
            text = sign + s;
            copy = text;
            height = Theme.px(20);
        }

        @Override
        void paint(Graphics2D g, int y, int w) {
            Theme.text(g, text, Theme.small(), color, Theme.px(38), y, height, w - Theme.px(52));
        }
    }

    static final class Item extends Sheet.Row {
        final String sign, label, sub;
        String text = "", right = "";
        Value before, after;
        Color color = Theme.CHANGE;
        boolean tint, struck, quiet;
        Glyph arrow;

        Item(String sign, String label, String sub) {
            this.sign = sign;
            this.label = label;
            this.sub = sub;
        }

        @Override
        void paint(Graphics2D g, int y, int w) {
            g.setColor(Theme.LINE);
            g.fillRect(0, y, w, 1);
            int left = Theme.px(38), side = Theme.px(130), gap = Theme.px(12), body = w - left - side - Theme.px(14) - gap;
            int first = body * 54 / 100 - gap, second = body - first - gap;
            if (arrow != null) arrow.paint(g, Theme.MUTED, Theme.px(12), y + (height - Theme.px(14)) / 2.0, Theme.px(14));
            else Theme.text(g, sign, Theme.font(Font.BOLD, 2), color, Theme.px(14), y, height, Theme.px(18));
            Color c = tint ? color : quiet || arrow != null ? Theme.MUTED : Theme.TEXT;
            Font f = struck ? Theme.struck(Theme.plain()) : Theme.plain();
            int t = Theme.text(g, label, f, c, left, y, height, first);
            if (!sub.isEmpty()) Theme.text(g, sub, Theme.small(), Theme.MUTED, left + t + Theme.px(7), y, height, first - t - Theme.px(7));
            int x = left + first + gap;
            if (before == null && after == null) {
                Theme.text(g, text, Theme.small(), Theme.MUTED, x, y, height, second);
            } else {
                int used = before == null ? 0 : value(g, before, quiet ? Theme.MUTED : Theme.DEL, x, y, after == null ? second : second * 46 / 100);
                if (before != null && after != null) used += Theme.text(g, "  →  ", Theme.small(), Theme.MUTED, x + used, y, height, second);
                if (after != null) value(g, after, quiet ? Theme.MUTED : Theme.ADD, x + used, y, second - used);
            }
            Theme.textRight(g, right, Theme.small(), counts() ? Theme.CHANGE : Theme.MUTED, w - Theme.px(14), y, height, side);
        }

        private boolean counts() {
            return !objects.isEmpty() && !right.isEmpty() && click == null;
        }

        @Override
        boolean link(int x, int w) {
            return counts() && x >= w - Theme.px(144);
        }

        private int value(Graphics2D g, Value v, Color c, int x, int y, int w) {
            if (v.type() == Value.Type.PREFAB) return Theme.text(g, "prefab", Theme.small(), Theme.MUTED, x, y, height, w);
            Color swatch = Values.color(v);
            int used = 0;
            if (swatch != null) {
                int sw = Theme.px(26), sh = Theme.px(12), cy = y + (height - sh) / 2;
                g.setColor(swatch);
                g.fillRect(x, cy, sw, sh);
                g.setColor(Theme.BORDER);
                g.drawRect(x, cy, sw, sh);
                used = sw + Theme.px(6);
            }
            return used + Theme.text(g, Words.text(v), Theme.plain(), c, x + used, y, height, w - used);
        }
    }
}
