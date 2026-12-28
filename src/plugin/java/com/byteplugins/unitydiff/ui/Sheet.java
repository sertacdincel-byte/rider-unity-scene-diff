package com.byteplugins.unitydiff.ui;

import com.byteplugins.unitydiff.core.Change.Field;
import com.byteplugins.unitydiff.core.Change.Obj;

import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.Consumer;
import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleRole;
import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.Scrollable;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;

/** A scrollable column of painted rows. Only visible rows are drawn, so tens of thousands of fields stay cheap. */
final class Sheet extends JComponent implements Scrollable {
    /** Where a row comes from in the two files; 0-based, -1 when the side has no line. */
    record Place(int oldLine, int newLine) {
        static Place of(Field f) {
            return f.oldStart < 0 && f.newStart < 0 ? null : new Place(f.oldStart, f.newStart);
        }
    }

    abstract static class Row {
        int height = Theme.px(34);
        Place place;
        /** What the row says as plain text, for copying and for screen readers. */
        String copy = "";
        /** Objects the row is about; they can be shown in the hierarchy. */
        List<Obj> objects = List.of();
        /** Runs on a single click, for headers that fold and rows that expand. */
        Runnable click;

        abstract void paint(Graphics2D g, int y, int w);

        /** Whether {@code x} is on the part that leads to {@link #objects}. */
        boolean link(int x, int w) {
            return false;
        }

        String tip(int x, int w) {
            return copy;
        }
    }

    private List<Row> rows = List.of();
    private int[] top = {0};
    private int selected = -1;
    private Consumer<Row> open = r -> {}, popup = r -> {}, follow = r -> {};

    Sheet() {
        setOpaque(true);
        setFocusable(true);
        ToolTipManager.sharedInstance().registerComponent(this);
        MouseAdapter m = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                requestFocusInWindow();
                int i = at(e.getY());
                if (i < 0) return;
                select(i, false);
                if (e.isPopupTrigger()) menu(e);
                else if (SwingUtilities.isLeftMouseButton(e) && rows.get(i).link(e.getX(), getWidth())) follow.accept(rows.get(i));
                else if (SwingUtilities.isLeftMouseButton(e) && rows.get(i).click != null) rows.get(i).click.run();
                else if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 2) open.accept(rows.get(i));
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                int i = at(e.getY());
                setCursor(Cursor.getPredefinedCursor(i >= 0 && rows.get(i).link(e.getX(), getWidth()) ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger() && at(e.getY()) >= 0) menu(e);
            }
        };
        addMouseListener(m);
        addMouseMotionListener(m);
        key("UP", () -> select(Math.max(0, selected - 1), true));
        key("DOWN", () -> select(Math.min(rows.size() - 1, selected + 1), true));
        key("HOME", () -> select(0, true));
        key("END", () -> select(rows.size() - 1, true));
        key("PAGE_UP", () -> select(Math.max(0, at(y(selected) - getVisibleRect().height)), true));
        key("PAGE_DOWN", () -> {
            int i = at(y(selected) + getVisibleRect().height);
            select(i < 0 ? rows.size() - 1 : i, true);
        });
        key("ENTER", () -> act(true));
        key("SPACE", () -> act(false));
        key("ctrl C", () -> {
            if (selected >= 0) copy(rows.get(selected));
        });
    }

    static void copy(Row r) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(r.copy), null);
    }

    /** {@code open} jumps to the text; {@code popup} runs with the right-clicked row selected. */
    void onOpen(Consumer<Row> open) {
        this.open = open;
    }

    /** {@code follow} shows the objects of a row whose count was clicked. */
    void onFollow(Consumer<Row> follow) {
        this.follow = follow;
    }

    private MouseEvent popupEvent;

    void onPopup(Consumer<Row> popup) {
        this.popup = popup;
    }

    MouseEvent popupEvent() {
        return popupEvent;
    }

    private void menu(MouseEvent e) {
        popupEvent = e;
        popup.accept(rows.get(at(e.getY())));
    }

    private void act(boolean openFirst) {
        if (selected < 0) return;
        Row r = rows.get(selected);
        if (r.click != null) r.click.run();
        else if (openFirst) open.accept(r);
    }

    private void key(String stroke, Runnable r) {
        getInputMap().put(KeyStroke.getKeyStroke(stroke), stroke);
        getActionMap().put(stroke, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (!rows.isEmpty()) r.run();
            }
        });
    }

    void rows(List<Row> r) {
        rows = r;
        top = new int[r.size() + 1];
        for (int i = 0; i < r.size(); i++) top[i + 1] = top[i] + r.get(i).height;
        selected = Math.min(selected, r.size() - 1);
        revalidate();
        repaint();
    }

    List<Row> rows() {
        return rows;
    }

    void clearSelection() {
        selected = -1;
    }

    private int y(int i) {
        return i < 0 ? 0 : top[i];
    }

    private int at(int y) {
        if (y < 0 || y >= top[rows.size()]) return -1;
        int i = java.util.Arrays.binarySearch(top, y);
        return i >= 0 ? i : -i - 2;
    }

    private void select(int i, boolean scroll) {
        selected = i;
        if (scroll && i >= 0) scrollRectToVisible(new Rectangle(0, top[i], 1, rows.get(i).height));
        repaint();
        if (accessibleContext != null && i >= 0) accessibleContext.setAccessibleDescription(rows.get(i).copy);
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        Theme.prepare(g);
        Rectangle clip = g.getClipBounds();
        if (clip == null) clip = new Rectangle(0, 0, getWidth(), getHeight());
        g.setColor(Theme.BACK);
        g.fill(clip);
        for (int i = Math.max(0, at(Math.max(0, clip.y))); i < rows.size() && top[i] < clip.y + clip.height; i++) {
            Row r = rows.get(i);
            Graphics2D q = (Graphics2D) g.create(0, top[i], getWidth(), r.height);
            q.translate(0, -top[i]);
            r.paint(q, top[i], getWidth());
            if (i == selected) {
                q.setColor(Theme.CHANGE);
                q.fillRect(0, top[i], Theme.px(2), r.height);
            }
            q.dispose();
        }
        g.dispose();
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        int i = at(e.getY());
        String t = i < 0 ? null : rows.get(i).tip(e.getX(), getWidth());
        if (t == null || t.isEmpty()) return null;
        String s = t.length() > 1500 ? t.substring(0, 1500) + "…" : t;
        return "<html>" + s.replace("&", "&amp;").replace("<", "&lt;").replace("\n", "<br>") + "</html>";
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(Theme.px(480), top[rows.size()] + Theme.px(8));
    }

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
        return Theme.px(34);
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
        return Math.max(Theme.px(34), visible.height - Theme.px(34));
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return getParent() == null || getParent().getWidth() >= Theme.px(480);
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return getParent() != null && getParent().getHeight() > getPreferredSize().height;
    }

    @Override
    public AccessibleContext getAccessibleContext() {
        if (accessibleContext == null) {
            accessibleContext = new AccessibleJComponent() {
                @Override
                public AccessibleRole getAccessibleRole() {
                    return AccessibleRole.LIST;
                }
            };
        }
        return accessibleContext;
    }
}
