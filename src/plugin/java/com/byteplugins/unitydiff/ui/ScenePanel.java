package com.byteplugins.unitydiff.ui;

import com.byteplugins.unitydiff.core.Change.Component;
import com.byteplugins.unitydiff.core.Change.Field;
import com.byteplugins.unitydiff.core.Change.Obj;
import com.byteplugins.unitydiff.core.Change.Quiet;
import com.byteplugins.unitydiff.core.Change.Status;
import com.byteplugins.unitydiff.core.SceneDiff;
import com.intellij.ui.OnePixelSplitter;
import com.intellij.ui.components.JBScrollPane;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JToggleButton;
import javax.swing.SwingConstants;

/** The whole viewer below the diff window's own toolbar. Knows nothing about Rider's diff API. */
public final class ScenePanel extends JPanel {
    /** What the panel needs from its surroundings. */
    public interface Host {
        /** Runs {@code work} off the UI thread, then {@code done} on it. */
        void load(Runnable work, Runnable done);

        /** Opens the text diff at a 0-based line; the side that has no line is -1. */
        void openText(int oldLine, int newLine);
    }

    private static final String CHANGES = "changes", HIERARCHY = "hierarchy";
    /** Above this many objects the grouped list is the better first look. */
    private static final int FEW_OBJECTS = 12;

    private final Host host;
    private final JLabel file = new JLabel(), revision = new JLabel();
    private final JPanel counts = row(FlowLayout.RIGHT, 12);
    private final Pill byChange = new Pill(Words.BY_CHANGE), byHierarchy = new Pill(Words.BY_HIERARCHY), unchanged = new Pill(Words.UNCHANGED), minor = new Pill(Words.MINOR);
    private final Sheet changes = new Sheet(), inspector = new Sheet();
    private final HierarchyTree tree = new HierarchyTree(this::inspect);
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards), content = new JPanel(new BorderLayout()), tools = new JPanel(new BorderLayout());
    private final JLabel status = new JLabel();
    private final JScrollPane inspectorScroll;
    private final Set<String> openChanges = new HashSet<>(), flipped = new HashSet<>();
    private SceneDiff.Result result;
    private String note = "";
    private int request;

    public ScenePanel(Host host) {
        super(new BorderLayout());
        this.host = host;
        setBackground(Theme.BACK);
        file.setFont(Theme.bold());
        file.setForeground(Theme.TEXT);
        revision.setFont(Theme.small());
        revision.setForeground(Theme.MUTED);
        JPanel name = row(FlowLayout.LEFT, 10);
        name.add(file);
        name.add(revision);
        JPanel title = bar();
        title.add(name, BorderLayout.CENTER);
        title.add(counts, BorderLayout.EAST);
        JPanel left = row(FlowLayout.LEFT, 10), right = row(FlowLayout.RIGHT, 10);
        left.add(byChange);
        left.add(byHierarchy);
        right.add(unchanged);
        right.add(minor);
        edge(tools);
        tools.add(left, BorderLayout.WEST);
        tools.add(right, BorderLayout.EAST);
        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.add(title);
        north.add(tools);

        ButtonGroup g = new ButtonGroup();
        g.add(byChange);
        g.add(byHierarchy);
        byChange.addActionListener(e -> view(false));
        byHierarchy.addActionListener(e -> view(true));
        minor.addActionListener(e -> refresh());
        unchanged.addActionListener(e -> inspect(tree.selection()));

        inspectorScroll = scroll(inspector);
        OnePixelSplitter split = new OnePixelSplitter(false, 0.28f);
        split.setFirstComponent(scroll(tree));
        split.setSecondComponent(inspectorScroll);
        body.add(scroll(changes), CHANGES);
        body.add(split, HIERARCHY);

        JPanel foot = new JPanel(new BorderLayout());
        foot.setBackground(Theme.PANEL);
        foot.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.LINE), BorderFactory.createEmptyBorder(Theme.px(6), Theme.px(14), Theme.px(6), Theme.px(14))));
        status.setFont(Theme.small());
        status.setIconTextGap(Theme.px(7));
        JLabel hint = new JLabel(Words.HINT);
        hint.setFont(Theme.small());
        hint.setForeground(Theme.MUTED);
        foot.add(status, BorderLayout.CENTER);
        foot.add(hint, BorderLayout.EAST);
        content.add(north, BorderLayout.NORTH);
        content.add(body, BorderLayout.CENTER);
        content.add(foot, BorderLayout.SOUTH);

        for (Sheet s : new Sheet[]{changes, inspector}) {
            s.onOpen(this::open);
            s.onPopup(r -> menu(s, r));
        }
        changes.onFollow(r -> reveal(r.objects));
        changes.getAccessibleContext().setAccessibleName(Words.BY_CHANGE);
        inspector.getAccessibleContext().setAccessibleName("Inspector");
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() != 2 || tree.getPathForLocation(e.getX(), e.getY()) == null) return;
                List<Sheet.Row> r = inspector.rows();
                r.stream().filter(x -> x.place != null).findFirst().ifPresent(ScenePanel.this::open);
            }
        });
    }

    private static JScrollPane scroll(JComponent c) {
        JScrollPane s = new JBScrollPane(c);
        s.setBorder(BorderFactory.createEmptyBorder());
        s.getViewport().setBackground(c.getBackground());
        return s;
    }

    private static JPanel row(int align, int gap) {
        JPanel p = new JPanel(new FlowLayout(align, Theme.px(gap), 0));
        p.setOpaque(false);
        return p;
    }

    private static JPanel bar() {
        JPanel p = new JPanel(new BorderLayout());
        edge(p);
        return p;
    }

    private static void edge(JPanel p) {
        p.setBackground(Theme.PANEL);
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.LINE), BorderFactory.createEmptyBorder(Theme.px(7), Theme.px(4), Theme.px(7), Theme.px(4))));
    }

    /** Replaces the content with a centred notice; {@code action} may be null. */
    public void message(String title, String text, String action, Runnable run) {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBackground(Theme.BACK);
        JLabel t = new JLabel(title, SwingConstants.CENTER);
        t.setFont(Theme.font(Font.BOLD, 4));
        t.setForeground(Theme.TEXT);
        JLabel d = new JLabel("<html><div style='text-align:center;width:" + Theme.px(420) + "px'>" + text.replace("&", "&amp;").replace("<", "&lt;").replace("\n", "<br>") + "</div></html>", SwingConstants.CENTER);
        d.setFont(Theme.plain());
        d.setForeground(Theme.MUTED);
        p.add(Box.createVerticalGlue());
        for (JComponent c : new JComponent[]{t, d}) {
            c.setAlignmentX(CENTER_ALIGNMENT);
            p.add(c);
            p.add(Box.createVerticalStrut(Theme.px(10)));
        }
        if (action != null) {
            JButton b = new JButton(action);
            b.setAlignmentX(CENTER_ALIGNMENT);
            b.addActionListener(e -> run.run());
            p.add(b);
        }
        p.add(Box.createVerticalGlue());
        swap(p);
    }

    private void swap(JComponent c) {
        if (getComponentCount() == 1 && getComponent(0) == c) return;
        removeAll();
        add(c, BorderLayout.CENTER);
        revalidate();
        repaint();
    }

    /** Replaces the status line until the next comparison. */
    public void notice(String s) {
        status.setText(s);
        status.setToolTipText(s);
    }

    /** Shows a comparison. A second call for the same file keeps the view and the selection. */
    public void show(SceneDiff.Result r, String fileName, String revisions, String note) {
        boolean first = result == null;
        Set<String> keys = tree.selection().stream().map(o -> o.key).collect(Collectors.toSet());
        result = r;
        this.note = note;
        file.setText(fileName);
        revision.setText(revisions);
        counts();
        footer();
        fillTree();
        refreshChanges();
        if (first) {
            long n = r.objects.stream().filter(Obj::visible).count();
            boolean h = n > 0 && n <= FEW_OBJECTS && r.raw.isEmpty();
            (h ? byHierarchy : byChange).setSelected(true);
            cards.show(body, h ? HIERARCHY : CHANGES);
            unchanged.setVisible(h);
        }
        swap(content);
        List<Obj> again = tree.find(keys);
        if (again.isEmpty()) selectFirst();
        else tree.select(again);
    }

    private void selectFirst() {
        for (int i = 0; i < tree.getRowCount(); i++) {
            tree.setSelectionRow(i);
            List<Obj> s = tree.selection();
            if (s.size() == 1) return;
        }
        if (tree.getRowCount() == 0) inspect(List.of());
        else tree.setSelectionRow(0);
    }

    private void counts() {
        int add = 0, del = 0, change = 0, folded = 0;
        Map<Quiet, Integer> why = new EnumMap<>(Quiet.class);
        for (Obj o : result.objects) {
            if (o.status == Status.ADDED) add++;
            else if (o.status == Status.REMOVED) del++;
            else if (o.visible()) change++;
            for (Component c : o.components) {
                if (c.status != Status.CHANGED) continue;
                for (Field f : c.fields()) {
                    if (f.quiet == null) continue;
                    folded++;
                    why.merge(f.quiet, 1, Integer::sum);
                }
            }
        }
        counts.removeAll();
        if (add > 0) count("+" + add + " obje", Theme.ADD);
        if (del > 0) count("−" + del + " obje", Theme.DEL);
        if (change > 0) count(change + " obje değişti", Theme.CHANGE);
        counts.revalidate();
        counts.repaint();
        minor.setVisible(folded > 0);
        minor.setText(Words.MINOR + " (" + folded + ")");
        minor.setToolTipText("<html>" + why.entrySet().stream().map(e -> Words.quietName(e.getKey()) + ": " + e.getValue()).collect(Collectors.joining("<br>")) + "</html>");
    }

    private void count(String s, Color c) {
        JLabel l = new JLabel(s);
        l.setFont(Theme.bold());
        l.setForeground(c);
        counts.add(l);
    }

    private void footer() {
        int n = result.raw.size();
        boolean ok = n == 0;
        String s = ok ? Words.ALL_EXPLAINED : n + " değişiklik ham gösteriliyor";
        if (ok && result.layoutLines > 0) s += ", " + result.layoutLines + " satırın yalnızca yazılışı farklı";
        if (ok && result.reordered) s += ", kayıtların dosyadaki sırası değişmiş";
        status.setText(note.isEmpty() ? s : s + "  ·  " + note);
        status.setToolTipText(status.getText());
        status.setIcon((ok ? Glyph.CHECK : Glyph.WARN).icon(ok ? Theme.ADD : Theme.WARN));
        status.setForeground(ok ? Theme.MUTED : Theme.WARN);
    }

    private void fillTree() {
        tree.show(result.objects.stream().filter(o -> minor.isSelected() || o.visible()).toList(), minor.isSelected());
    }

    private void refresh() {
        Set<String> keys = tree.selection().stream().map(o -> o.key).collect(Collectors.toSet());
        fillTree();
        refreshChanges();
        List<Obj> again = tree.find(keys);
        if (again.isEmpty()) selectFirst();
        else tree.select(again);
    }

    private void refreshChanges() {
        SceneDiff.Result r = result;
        boolean m = minor.isSelected();
        // The first field of an added component is read lazily, which may ask git for an asset name.
        Set<String> open = Set.copyOf(openChanges);
        load(() -> new ChangeView(r, m, open, () -> {}).build(), () -> {
            if (r == result) changes.rows(new ChangeView(r, m, openChanges, this::refreshChanges).build());
        });
    }

    private void load(Runnable work, Runnable done) {
        host.load(work, done);
    }

    private void view(boolean hierarchy) {
        (hierarchy ? byHierarchy : byChange).setSelected(true);
        cards.show(body, hierarchy ? HIERARCHY : CHANGES);
        unchanged.setVisible(hierarchy);
        (hierarchy ? tree : changes).requestFocusInWindow();
    }

    private void inspect(List<Obj> selection) {
        int id = ++request;
        boolean any = selection.isEmpty() || selection.stream().anyMatch(o -> o.status == Status.CHANGED);
        unchanged.setEnabled(any);
        unchanged.setToolTipText(any ? "Değişen component’lerin diğer alanlarını da göster" : "Eklenen ve silinen objelerin değişmeyen alanı olmaz");
        boolean m = minor.isSelected(), u = unchanged.isSelected();
        load(() -> {
            for (Obj o : selection.size() > 400 ? selection.subList(0, 400) : selection) {
                for (Component c : o.components) {
                    c.fields();
                    if (u) c.unchanged();
                }
            }
        }, () -> {
            if (id != request) return;
            boolean same = fill(selection, m, u);
            if (!same) {
                inspector.clearSelection();
                inspectorScroll.getVerticalScrollBar().setValue(0);
            }
        });
    }

    private List<Obj> inspected = List.of();

    private boolean fill(List<Obj> selection, boolean m, boolean u) {
        boolean same = inspected.equals(selection);
        inspected = selection;
        List<Obj> l = selection.size() > 400 ? selection.subList(0, 400) : selection;
        inspector.rows(new InspectorView(m, u, flipped, () -> fill(selection, m, u)).build(l, tree.getRowCount() == 0 ? Words.nothing(result) : "Soldan bir obje seç."));
        return same;
    }

    private void open(Sheet.Row r) {
        if (r.place != null) host.openText(r.place.oldLine(), r.place.newLine());
    }

    private void menu(Sheet from, Sheet.Row r) {
        JPopupMenu m = new JPopupMenu();
        if (r.place != null) item(m, "Metin diff’inde satıra git", () -> open(r));
        if (from == changes && !r.objects.isEmpty()) item(m, "Hiyerarşide göster", () -> reveal(r.objects));
        if (!r.copy.isEmpty()) item(m, "Kopyala", () -> Sheet.copy(r));
        MouseEvent e = from.popupEvent();
        if (m.getComponentCount() > 0) m.show(from, e.getX(), e.getY());
    }

    private static void item(JPopupMenu m, String s, Runnable r) {
        JMenuItem i = new JMenuItem(s);
        i.addActionListener(e -> r.run());
        m.add(i);
    }

    void reveal(List<Obj> objects) {
        view(true);
        tree.select(objects);
    }

    public JComponent focus() {
        return byHierarchy.isSelected() ? tree : changes;
    }

    /** For checks that drive the panel without a window. */
    public void press(String what) {
        switch (what) {
            case "changes" -> byChange.doClick();
            case "hierarchy" -> byHierarchy.doClick();
            case "minor" -> minor.doClick();
            case "unchanged" -> unchanged.doClick();
            default -> reveal(result.objects.stream().filter(o -> o.path.endsWith(what)).toList());
        }
    }

    /** A flat toggle as in the design; Rider's segmented button cannot carry counts. */
    private static final class Pill extends JToggleButton {
        Pill(String s) {
            super(s);
            setFont(Theme.plain());
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setBorder(BorderFactory.createEmptyBorder(Theme.px(4), Theme.px(12), Theme.px(4), Theme.px(12)));
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(getFontMetrics(getFont()).stringWidth(getText()) + Theme.px(24), Theme.px(28));
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            Theme.prepare(g);
            boolean on = isSelected() && isEnabled();
            Color c = !isEnabled() ? Theme.MUTED : on ? Theme.CHANGE : Theme.TEXT;
            int r = Theme.px(8);
            if (on || isEnabled() && getModel().isRollover()) {
                g.setColor(on ? Theme.CHANGE_BACK : Theme.HEAD);
                g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, r, r);
            }
            g.setColor(on || isFocusOwner() ? Theme.CHANGE : Theme.BORDER);
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, r, r);
            Theme.text(g, getText(), getFont(), c, Theme.px(12), 0, getHeight(), getWidth());
            g.dispose();
        }
    }
}
