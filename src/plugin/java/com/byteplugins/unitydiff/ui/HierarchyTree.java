package com.byteplugins.unitydiff.ui;

import com.byteplugins.unitydiff.core.Change.Kind;
import com.byteplugins.unitydiff.core.Change.Obj;
import com.byteplugins.unitydiff.core.Change.Status;
import com.intellij.ui.ColoredTreeCellRenderer;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.treeStructure.Tree;

import java.awt.Color;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;

/** The changed objects at their place in the scene, with unchanged parents for context. */
final class HierarchyTree extends Tree {
    private static final int RUN = 6, HEAD = 3, EXPAND_LIMIT = 3000;

    /** {@code obj} is null for an unchanged parent and for the "n more" node. */
    private static final class Item {
        final String name;
        final boolean more;
        Obj obj;

        Item(String name, Obj obj, boolean more) {
            this.name = name;
            this.obj = obj;
            this.more = more;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private final Map<Obj, DefaultMutableTreeNode> nodes = new IdentityHashMap<>();
    private boolean silent;

    HierarchyTree(Consumer<List<Obj>> selected) {
        super(new DefaultTreeModel(new DefaultMutableTreeNode()));
        getEmptyText().clear();
        setRootVisible(false);
        setShowsRootHandles(true);
        setBackground(Theme.PANEL);
        getSelectionModel().setSelectionMode(TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION);
        getAccessibleContext().setAccessibleName(Words.BY_HIERARCHY);
        setCellRenderer(new Renderer());
        addTreeSelectionListener(e -> {
            if (!silent) selected.accept(selection());
        });
    }

    void show(List<Obj> objects, boolean minor) {
        nodes.clear();
        DefaultMutableTreeNode root = new DefaultMutableTreeNode();
        DefaultMutableTreeNode settings = new DefaultMutableTreeNode(new Item(Words.SETTINGS, null, false)), embedded = new DefaultMutableTreeNode(new Item(Words.EMBEDDED, null, false));
        Map<String, DefaultMutableTreeNode> byPath = new HashMap<>();
        for (Obj o : objects) {
            DefaultMutableTreeNode n;
            if (o.kind == Kind.SCENE_SETTINGS || o.kind == Kind.EMBEDDED_ASSET) {
                String name = o.kind == Kind.EMBEDDED_ASSET ? o.name() : o.components.isEmpty() ? Words.SETTINGS : Words.type(o.components.get(0).classId, o.components.get(0).type);
                n = new DefaultMutableTreeNode(new Item(name, o, false));
                (o.kind == Kind.SCENE_SETTINGS ? settings : embedded).add(n);
            } else {
                n = byPath.get(o.path);
                if (n != null && ((Item) n.getUserObject()).obj == null) {
                    ((Item) n.getUserObject()).obj = o;
                } else {
                    n = new DefaultMutableTreeNode(new Item(o.name(), o, false));
                    parent(root, byPath, o.path).add(n);
                    byPath.putIfAbsent(o.path, n);
                }
            }
            nodes.put(o, n);
        }
        sort(root);
        sort(embedded);
        if (embedded.getChildCount() > 0) root.insert(embedded, 0);
        if (settings.getChildCount() > 0) root.insert(settings, 0);
        fold(root, minor);
        silent = true;
        setModel(new DefaultTreeModel(root));
        for (int i = 0; i < getRowCount() && getRowCount() < EXPAND_LIMIT; i++) {
            if (!((Item) ((DefaultMutableTreeNode) getPathForRow(i).getLastPathComponent()).getUserObject()).more) expandRow(i);
        }
        silent = false;
    }

    private static DefaultMutableTreeNode parent(DefaultMutableTreeNode root, Map<String, DefaultMutableTreeNode> byPath, String path) {
        String p = Groups.parent(path);
        if (p.isEmpty()) return root;
        DefaultMutableTreeNode n = byPath.get(p);
        if (n == null) {
            n = new DefaultMutableTreeNode(new Item(p.substring(p.lastIndexOf('/') + 1), null, false));
            byPath.put(p, n);
            parent(root, byPath, p).add(n);
        }
        return n;
    }

    private static List<DefaultMutableTreeNode> children(DefaultMutableTreeNode n) {
        List<DefaultMutableTreeNode> l = new ArrayList<>();
        for (int i = 0; i < n.getChildCount(); i++) l.add((DefaultMutableTreeNode) n.getChildAt(i));
        return l;
    }

    private static void sort(DefaultMutableTreeNode n) {
        List<DefaultMutableTreeNode> l = children(n);
        l.sort((a, b) -> Groups.NATURAL.compare(a.toString(), b.toString()));
        n.removeAllChildren();
        for (DefaultMutableTreeNode c : l) {
            n.add(c);
            sort(c);
        }
    }

    /** Neighbours with the same edit collapse after the first few; the rest sit under one node. */
    private static void fold(DefaultMutableTreeNode n, boolean minor) {
        List<DefaultMutableTreeNode> l = children(n);
        l.forEach(c -> fold(c, minor));
        n.removeAllChildren();
        for (int i = 0; i < l.size(); ) {
            String k = key(l.get(i), minor);
            int j = i + 1;
            while (k != null && j < l.size() && k.equals(key(l.get(j), minor))) j++;
            if (j - i <= RUN) {
                for (; i < j; i++) n.add(l.get(i));
                continue;
            }
            for (int e = i + HEAD; i < e; i++) n.add(l.get(i));
            DefaultMutableTreeNode more = new DefaultMutableTreeNode(new Item("… " + (j - i) + " obje daha", ((Item) l.get(i).getUserObject()).obj, true));
            for (; i < j; i++) more.add(l.get(i));
            n.add(more);
        }
    }

    private static String key(DefaultMutableTreeNode n, boolean minor) {
        Obj o = ((Item) n.getUserObject()).obj;
        if (o == null || n.getChildCount() > 0) return null;
        return o.status == Status.CHANGED ? Groups.signature(o, minor) : o.status.toString();
    }

    List<Obj> selection() {
        TreePath[] p = getSelectionPaths();
        if (p == null) return List.of();
        Set<Obj> out = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Obj> ordered = new ArrayList<>();
        for (TreePath t : p) collect((DefaultMutableTreeNode) t.getLastPathComponent(), out, ordered, true);
        return ordered;
    }

    /** Selecting an unchanged parent shows what changed below it. */
    private static void collect(DefaultMutableTreeNode n, Set<Obj> seen, List<Obj> out, boolean top) {
        if (!(n.getUserObject() instanceof Item i)) return;
        if (i.obj != null && !i.more) {
            if (seen.add(i.obj)) out.add(i.obj);
            if (top) return;
        }
        for (DefaultMutableTreeNode c : children(n)) collect(c, seen, out, false);
    }

    void select(Collection<Obj> objects) {
        Set<TreePath> paths = new LinkedHashSet<>();
        for (Obj o : objects) {
            DefaultMutableTreeNode n = nodes.get(o);
            if (n != null) paths.add(new TreePath(n.getPath()));
        }
        if (paths.isEmpty()) return;
        setSelectionPaths(paths.toArray(new TreePath[0]));
        Rectangle at = getPathBounds(paths.iterator().next());
        if (at != null) scrollRectToVisible(new Rectangle(0, at.y, 1, at.height));
    }

    /** The object with this key, so a selection survives a reload. */
    List<Obj> find(Set<String> keys) {
        return nodes.keySet().stream().filter(o -> keys.contains(o.key)).toList();
    }

    private static final class Renderer extends ColoredTreeCellRenderer {
        @Override
        public void customizeCellRenderer(JTree tree, Object value, boolean selected, boolean expanded, boolean leaf, int row, boolean focus) {
            if (!(((DefaultMutableTreeNode) value).getUserObject() instanceof Item i)) return;
            Status s = i.obj == null ? null : i.obj.status;
            boolean minor = i.obj != null && !i.obj.visible();
            Color c = i.obj == null ? Theme.TEXT : minor ? Theme.MUTED : s == Status.ADDED ? Theme.ADD : s == Status.REMOVED ? Theme.DEL : Theme.CHANGE;
            setFont(Theme.plain());
            if (i.obj != null && !minor) append((s == Status.ADDED ? "+" : s == Status.REMOVED ? "−" : "~") + " ", new SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, c), false);
            setIcon((i.obj == null || i.obj.components.isEmpty() || i.obj.kind == Kind.GAME_OBJECT || i.obj.kind == Kind.PREFAB_INSTANCE ? Glyph.CUBE : Glyph.of(i.obj.components.get(0).classId)).icon(c));
            append(i.name, new SimpleTextAttributes(s == Status.REMOVED && !i.more ? SimpleTextAttributes.STYLE_STRIKEOUT : SimpleTextAttributes.STYLE_PLAIN, c), true);
            String b = i.obj == null || i.more || i.obj.kind == Kind.SCENE_SETTINGS ? "" : Words.badge(i.obj);
            if (!b.isEmpty()) append("  " + b, new SimpleTextAttributes(SimpleTextAttributes.STYLE_SMALLER, Theme.MUTED), false);
        }
    }
}
