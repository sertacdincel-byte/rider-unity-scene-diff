package com.byteplugins.unitydiff.ui;

import com.byteplugins.unitydiff.core.Change.Component;
import com.byteplugins.unitydiff.core.Change.Field;
import com.byteplugins.unitydiff.core.Change.Kind;
import com.byteplugins.unitydiff.core.Change.Obj;
import com.byteplugins.unitydiff.core.Change.State;
import com.byteplugins.unitydiff.core.Change.Status;
import com.byteplugins.unitydiff.core.Names;
import com.byteplugins.unitydiff.core.Value;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** The selected objects as Unity's Inspector would show them, with a before and an after column. */
final class InspectorView {
    private static final int MAX_OBJECTS = 200, OPEN_FIELDS = 14;

    private final boolean minor, unchanged;
    /** Component headers whose default folding the user flipped. */
    private final Set<String> flipped;
    private final Runnable rebuild;
    private final List<Sheet.Row> rows = new ArrayList<>();

    InspectorView(boolean minor, boolean unchanged, Set<String> flipped, Runnable rebuild) {
        this.minor = minor;
        this.unchanged = unchanged;
        this.flipped = flipped;
        this.rebuild = rebuild;
    }

    List<Sheet.Row> build(List<Obj> selection, String nothing) {
        Map<String, List<Obj>> groups = new LinkedHashMap<>();
        for (Obj o : selection) groups.computeIfAbsent(Groups.signature(o, minor), k -> new ArrayList<>()).add(o);
        int shown = 0;
        for (List<Obj> l : groups.values()) {
            if (shown++ >= MAX_OBJECTS) {
                rows.add(new ChangeView.Message((groups.size() - MAX_OBJECTS) + " obje daha seçili. Ayrıntı için daha az obje seç."));
                break;
            }
            object(l);
        }
        if (rows.isEmpty()) rows.add(new ChangeView.Message(nothing));
        return rows;
    }

    private void object(List<Obj> l) {
        Obj o = l.get(0);
        Head h = new Head(o.kind == Kind.SCENE_SETTINGS ? Words.SETTINGS : l.size() == 1 ? o.name() : Groups.names(l), o.status);
        h.path = o.kind == Kind.EMBEDDED_ASSET ? Words.EMBEDDED : l.size() > 1 ? "Aynı değişiklik, " + Words.objects(l.size()) : Groups.spaced(Groups.parent(o.path));
        h.right = o.status == Status.ADDED ? "obje eklendi" : o.status == Status.REMOVED ? "obje silindi" : "";
        if (o.source != null) h.right += (h.right.isEmpty() ? "" : ", ") + "prefab: " + Words.text(o.source);
        h.copy = h.name + (h.path.isEmpty() ? "" : "\n" + h.path) + (h.right.isEmpty() ? "" : "\n" + h.right);
        h.objects = l;
        rows.add(h);
        Map<String, List<Component>> same = new LinkedHashMap<>();
        for (Component c : o.components) {
            if (!minor && !c.visible()) continue;
            // Parts of a model have no name to tell them apart, so equal edits on them are one section.
            String k = c.childUnknown && c.status == Status.CHANGED ? c.type + Groups.fields(c, minor) : "#" + same.size();
            same.computeIfAbsent(k, x -> new ArrayList<>()).add(c);
        }
        for (List<Component> c : same.values()) component(o, c.get(0), c.size(), l);
        if (!unchanged || o.status != Status.CHANGED) return;
        for (String t : o.changedInPrefab) quiet(t, Words.IN_PREFAB);
        for (String t : o.untouched) quiet(t, "değişmedi");
        if (o.untouched.isEmpty() && o.changedInPrefab.isEmpty() && o.components.stream().allMatch(c -> c.unchanged().isEmpty())) rows.add(new ChangeView.Message(Words.NO_UNCHANGED));
    }

    private void quiet(String type, String note) {
        Bar b = new Bar(Names.label(type), Glyph.CUBE, Status.CHANGED, note, null);
        b.quiet = true;
        rows.add(b);
    }

    /** Unchanged fields of the component; where the selected objects have different values, that is what the field says. */
    private static List<Field> common(Component c, List<Obj> objects) {
        if (objects.size() < 2) return c.unchanged();
        List<Map<String, Field>> others = new ArrayList<>();
        for (Obj o : objects) {
            Map<String, Field> m = new LinkedHashMap<>();
            for (Component x : o.components) if (x.status == c.status && x.type.equals(c.type) && x.child.equals(c.child)) for (Field f : x.unchanged()) m.putIfAbsent(f.path, f);
            others.add(m);
        }
        List<Field> out = new ArrayList<>();
        for (Field f : c.unchanged()) {
            boolean all = others.stream().allMatch(m -> m.containsKey(f.path));
            if (all) out.add(others.stream().allMatch(m -> Objects.equals(m.get(f.path).before, f.before) && Objects.equals(m.get(f.path).after, f.after)) ? f : f.mixed());
        }
        return out;
    }

    private void component(Obj o, Component c, int times, List<Obj> objects) {
        List<Field> all = new ArrayList<>(), gone = new ArrayList<>(), folded = new ArrayList<>();
        for (Field f : c.fields()) (f.quiet != null ? folded : f.state == State.SCRIPT_REMOVED ? gone : all).add(f);
        if (unchanged && c.status == Status.CHANGED) all.addAll(common(c, objects));
        Comparator<Field> inspector = Comparator.<Field>comparingInt(f -> f.order < 0 ? Integer.MAX_VALUE : f.order).thenComparingInt(f -> f.newStart >= 0 ? f.newStart : f.oldStart >= 0 ? f.oldStart : Integer.MAX_VALUE);
        if (c.status == Status.CHANGED) all.sort(inspector);
        boolean open = o.status == Status.CHANGED || all.size() <= OPEN_FIELDS;
        String key = o.key + "/" + c.type + "/" + c.child + "/" + o.components.indexOf(c);
        if (flipped.contains(key)) open = !open;
        boolean any = !all.isEmpty() || !gone.isEmpty() || minor && !folded.isEmpty();
        Bar b = new Bar(Words.title(c, times), Glyph.of(c.classId), c.status, note(o, c, any ? all.size() : 0), any ? open ? Glyph.DOWN : Glyph.RIGHT : null);
        b.quiet = !c.visible();
        b.objects = objects;
        if (!c.fields().isEmpty()) b.place = Sheet.Place.of(c.fields().get(0));
        if (any) {
            b.click = () -> {
                if (!flipped.remove(key)) flipped.add(key);
                rebuild.run();
            };
        }
        rows.add(b);
        if (!open || !any) return;
        Color back = c.status == Status.REMOVED ? Theme.DEL_BACK : null;
        rows.add(new Columns(back));
        String header = null;
        for (Field f : all) {
            if (f.header != null && !f.header.equals(header)) rows.add(new Title(header = f.header, back));
            rows.add(new Line(f, c, back));
        }
        if (!gone.isEmpty()) {
            rows.add(new Title("Script’ten silinen alanlar", back));
            for (Field f : gone) rows.add(new Line(f, c, back));
        }
        if (minor && !folded.isEmpty()) {
            rows.add(new Title(Words.MINOR, back));
            for (Field f : folded) rows.add(new Line(f, c, back));
        }
        rows.add(new Gap(back));
    }

    private static String note(Obj o, Component c, int fields) {
        if (c.status == Status.CHANGED) return Words.note(c);
        String n = fields == 0 ? "" : fields + " alan";
        // Every component of a new object is new; saying so on each one is noise.
        if (o.status != Status.CHANGED) return n;
        return Words.note(c) + (n.isEmpty() ? "" : ", " + n);
    }

    private static final class Head extends Sheet.Row {
        private final String name;
        private final Status status;
        String path = "", right = "";

        Head(String name, Status status) {
            this.name = name;
            this.status = status;
            height = Theme.px(54);
        }

        @Override
        void paint(Graphics2D g, int y, int w) {
            g.setColor(Theme.PANEL);
            g.fillRect(0, y, w, height);
            g.setColor(Theme.LINE);
            g.fillRect(0, y, w, 1);
            Color c = status == Status.ADDED ? Theme.ADD : status == Status.REMOVED ? Theme.DEL : Theme.TEXT;
            Glyph.CUBE.paint(g, c, Theme.px(14), y + (height - Theme.px(18)) / 2.0, Theme.px(18));
            int r = Theme.textRight(g, right, Theme.small(), Theme.MUTED, w - Theme.px(14), y, height, w * 2 / 5), room = w - r - Theme.px(66);
            Font f = Theme.font(Font.BOLD, 2);
            if (status == Status.REMOVED) f = Theme.struck(f);
            int one = Theme.px(24);
            if (path.isEmpty()) {
                Theme.text(g, name, f, c, Theme.px(40), y, height, room);
            } else {
                Theme.text(g, name, f, c, Theme.px(40), y + Theme.px(6), one, room);
                Theme.text(g, path, Theme.small(), Theme.MUTED, Theme.px(40), y + Theme.px(28), Theme.px(18), room);
            }
        }
    }

    private static final class Bar extends Sheet.Row {
        private final String title, right;
        private final Glyph icon, arrow;
        private final Status status;
        boolean quiet;

        Bar(String title, Glyph icon, Status status, String right, Glyph arrow) {
            this.title = title;
            this.icon = icon;
            this.status = status;
            this.right = right;
            this.arrow = arrow;
            height = Theme.px(37);
            copy = title + "  [" + right + "]";
        }

        @Override
        void paint(Graphics2D g, int y, int w) {
            boolean add = status == Status.ADDED, del = status == Status.REMOVED;
            g.setColor(add ? Theme.ADD_BACK : del ? Theme.DEL_BACK : Theme.HEAD);
            g.fillRect(0, y, w, height);
            g.setColor(Theme.LINE);
            g.fillRect(0, y, w, 1);
            Color c = add ? Theme.ADD : del ? Theme.DEL : quiet ? Theme.MUTED : Theme.TEXT;
            if (!quiet) Theme.text(g, add ? "+" : del ? "−" : "~", Theme.font(Font.BOLD, 2), add || del ? c : Theme.CHANGE, Theme.px(14), y, height, Theme.px(18));
            int s = Theme.px(14);
            if (arrow != null) arrow.paint(g, c, Theme.px(36), y + (height - s) / 2.0, s);
            icon.paint(g, c, Theme.px(58), y + (height - Theme.px(16)) / 2.0, Theme.px(16));
            int r = Theme.textRight(g, right, Theme.small(), add || del ? c : Theme.MUTED, w - Theme.px(14), y, height, w / 2);
            Font f = Theme.font(Font.BOLD, 1);
            Theme.text(g, title, del ? Theme.struck(f) : f, c, Theme.px(82), y, height, w - r - Theme.px(108));
        }
    }

    /** Column positions shared by the header and the field rows. */
    private record Grid(int label, int labelWidth, int before, int after, int width) {
        static Grid of(int w) {
            int left = Theme.px(38), gap = Theme.px(10), right = Theme.px(14), body = w - left - right - 2 * gap;
            int label = Math.min(Theme.px(230), body * 32 / 100), each = (body - label) / 2;
            return new Grid(left, label, left + label + gap, left + label + 2 * gap + each, each);
        }
    }

    private abstract static class Backed extends Sheet.Row {
        private final Color back;

        Backed(Color back, int h) {
            this.back = back;
            height = Theme.px(h);
        }

        void back(Graphics2D g, int y, int w) {
            if (back == null) return;
            g.setColor(back);
            g.fillRect(0, y, w, height);
        }
    }

    private static final class Columns extends Backed {
        Columns(Color back) {
            super(back, 26);
            copy = Words.BEFORE + " / " + Words.AFTER;
        }

        @Override
        void paint(Graphics2D g, int y, int w) {
            back(g, y, w);
            Grid c = Grid.of(w);
            Theme.text(g, Words.BEFORE, Theme.small(), Theme.MUTED, c.before, y + Theme.px(4), height - Theme.px(4), c.width);
            Theme.text(g, Words.AFTER, Theme.small(), Theme.MUTED, c.after, y + Theme.px(4), height - Theme.px(4), c.width);
        }
    }

    private static final class Title extends Backed {
        Title(String s, Color back) {
            super(back, 32);
            copy = s;
        }

        @Override
        void paint(Graphics2D g, int y, int w) {
            back(g, y, w);
            Theme.text(g, copy, Theme.bold(), Theme.TEXT, Theme.px(38), y + Theme.px(6), height - Theme.px(6), w - Theme.px(52));
        }
    }

    private static final class Gap extends Backed {
        Gap(Color back) {
            super(back, 10);
        }

        @Override
        void paint(Graphics2D g, int y, int w) {
            back(g, y, w);
        }
    }

    private static final class Line extends Backed {
        private final Field f;
        private final int box;
        private final boolean added, removed, override, reverted;
        private String note = "";
        private Glyph noteIcon;

        Line(Field f, Component c, Color back) {
            super(f.state == State.SCRIPT_REMOVED ? Theme.DEL_BACK : back, 0);
            this.f = f;
            boolean single = f.before == null || f.after == null;
            boolean plain = f.quiet == null && f.state != State.SAME;
            added = plain && single && f.before == null && f.state != State.ORDER;
            removed = plain && single && f.after == null && f.before != null;
            override = f.state == State.OVERRIDE_ADDED || f.state == State.OVERRIDE_CHANGED;
            reverted = f.state == State.OVERRIDE_REMOVED && !single;
            if (f.quiet != null) note = Words.quiet(f.quiet) + ".";
            else if (f.state == State.SAME) {
                if (!Objects.equals(f.before, f.after) && !unknown(f.before) && !unknown(f.after)) {
                    note = Words.capital(Words.IN_PREFAB);
                    noteIcon = Glyph.CUBE;
                }
            } else if (f.state == State.SCRIPT_RENAMED) note = "Script’te adı değişti, eskisi: " + f.formerLabel;
            else if (added && f.equalsDefault) note = "Script varsayılanı";
            else if (added && f.scriptDefault != null) note = "Script varsayılanı: " + f.scriptDefault;
            else if (reverted) {
                note = "Prefab değerine döndü";
                noteIcon = Glyph.BACK;
            }
            box = f.state == State.ORDER ? Theme.px(26) : Values.height(f.before, f.after);
            height = box + Theme.px(note.isEmpty() ? 8 : 27);
            place = Sheet.Place.of(f);
            String before = f.before == null ? Words.ABSENT : Words.text(f.before), after = f.after == null ? Words.DELETED : Words.text(f.after);
            copy = f.label + (f.state == State.ORDER ? ": sıra değişti" + (f.after == null ? "" : ", " + Words.text(f.after)) : f.state == State.SAME && Objects.equals(f.before, f.after) ? ": " + after : ": " + before + " → " + after)
                    + (note.isEmpty() ? "" : "\n" + note) + (f.tooltip == null ? "" : "\n" + f.tooltip);
        }

        private static boolean unknown(Value v) {
            return v != null && v.type() == Value.Type.PREFAB;
        }

        @Override
        String tip(int x, int w) {
            Grid c = Grid.of(w);
            Value v = x >= c.after ? f.after : x >= c.before ? f.before : null;
            // References are easier to tell apart by their full path.
            return v != null && v.parts().size() > 2 && (v.type() == Value.Type.REFERENCE || v.type() == Value.Type.MISSING_REFERENCE) ? v.parts().get(2) : copy;
        }

        @Override
        void paint(Graphics2D g, int y, int w) {
            back(g, y, w);
            Grid c = Grid.of(w);
            int top = y + Theme.px(4), line = Theme.px(26);
            boolean quiet = f.quiet != null || f.state == State.SAME;
            Color ink = removed ? Theme.DEL : quiet ? Theme.MUTED : Theme.TEXT;
            if (!quiet) Theme.text(g, added ? "+" : removed ? "−" : "~", Theme.font(Font.BOLD, 2), added ? Theme.ADD : removed ? Theme.DEL : Theme.CHANGE, Theme.px(14), top, line, Theme.px(18));
            Font font = removed ? Theme.struck(Theme.plain()) : override ? Theme.bold() : Theme.plain();
            Theme.text(g, f.label.isEmpty() ? "Kayıt" : f.label, font, ink, c.label, top, line, c.labelWidth);
            if (f.state == State.ORDER) {
                String s = f.quiet != null ? "Sıra farklı" : "Sıra değişti" + (f.after == null || f.after.text().isEmpty() ? "" : ": " + Words.text(f.after));
                Theme.text(g, s, Theme.plain(), ink, c.before, top, line, 2 * c.width);
            } else {
                if (f.before == null) Values.ghost(g, c.before, top, c.width, box, Words.ABSENT, Theme.MUTED);
                else Values.paint(g, c.before, top, c.width, box, f.before, quiet ? Values.Look.QUIET : Values.Look.OLD, removed || reverted);
                if (f.after == null) Values.ghost(g, c.after, top, c.width, box, quiet ? "Yok" : Words.DELETED, quiet ? Theme.MUTED : Theme.DEL);
                else Values.paint(g, c.after, top, c.width, box, f.after, quiet ? Values.Look.QUIET : reverted || added && f.equalsDefault ? Values.Look.PLAIN : Values.Look.NEW, false);
            }
            if (note.isEmpty()) return;
            int x = c.after, s = Theme.px(12);
            if (noteIcon != null) {
                noteIcon.paint(g, Theme.CHANGE, x, top + box + Theme.px(4), s);
                x += s + Theme.px(5);
            }
            Theme.text(g, note, Theme.small(), noteIcon != null ? Theme.CHANGE : Theme.MUTED, x, top + box + Theme.px(1), Theme.px(18), w - x - Theme.px(8));
        }
    }
}
