package com.byteplugins.unitydiff.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Stroke;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.util.Locale;
import javax.swing.Icon;

/** Line icons on a 16x16 grid. Syntax: SVG's absolute M, L, C and Z, plus {@code O cx cy r} for a circle. */
enum Glyph {
    CUBE("M8 1.8 L13.4 4.8 L13.4 11.2 L8 14.2 L2.6 11.2 L2.6 4.8 Z M2.6 4.8 L8 7.9 L13.4 4.8 M8 7.9 L8 14.2"),
    CODE("M5.5 4 L2 8 L5.5 12 M10.5 4 L14 8 L10.5 12"),
    LIGHT("O 8 6.5 4 M6.5 13 L9.5 13 M8 10.5 L8 13"),
    GEAR("O 8 8 2.5 M8 1.5 L8 3.5 M8 12.5 L8 14.5 M1.5 8 L3.5 8 M12.5 8 L14.5 8 M3.4 3.4 L4.8 4.8 M11.2 11.2 L12.6 12.6 M12.6 3.4 L11.2 4.8 M4.8 11.2 L3.4 12.6"),
    MESH("M2 13 L8 2.5 L14 13 Z M5 7.8 L11 7.8 M8 13 L5 7.8 M8 13 L11 7.8"),
    PARTICLE("M8 2 L8 5 M8 11 L8 14 M2 8 L5 8 M11 8 L14 8 M4 4 L5.5 5.5 M10.5 10.5 L12 12 M12 4 L10.5 5.5 M4 12 L5.5 10.5"),
    ASSET("O 8 8 6 M4 11.5 C7 11 11 8 12 4"),
    WARN("M8 2 L14.5 13.5 L1.5 13.5 Z M8 6.5 L8 9.7 M8 11.6 L8 11.7"),
    CHECK("M3 8.5 L6.3 11.8 L13 4.8"),
    BACK("M6 4 L2.5 7.5 L6 11 M2.5 7.5 L10 7.5 C14.6 7.5 14.6 14 10 14 L8 14"),
    DOWN("M4 6 L8 10 L12 6"),
    RIGHT("M6 4 L10 8 L6 12");

    private final Path2D path = new Path2D.Double();

    Glyph(String d) {
        String[] t = d.split(" (?=[MLCZO])|(?<=[MLCO])(?=[\\d. -])");
        for (int i = 0; i < t.length; i++) {
            char op = t[i].strip().charAt(0);
            if (op == 'Z') {
                path.closePath();
                continue;
            }
            String[] n = t[++i].strip().split(" ");
            double[] v = new double[n.length];
            for (int k = 0; k < n.length; k++) v[k] = Double.parseDouble(n[k]);
            switch (op) {
                case 'M' -> path.moveTo(v[0], v[1]);
                case 'L' -> path.lineTo(v[0], v[1]);
                case 'C' -> path.curveTo(v[0], v[1], v[2], v[3], v[4], v[5]);
                default -> path.append(new Ellipse2D.Double(v[0] - v[2], v[1] - v[2], 2 * v[2], 2 * v[2]), false);
            }
        }
    }

    void paint(Graphics2D g, Color c, double x, double y, double size) {
        Stroke old = g.getStroke();
        AffineTransform at = AffineTransform.getTranslateInstance(x, y);
        at.scale(size / 16, size / 16);
        g.setColor(c);
        g.setStroke(new BasicStroke((float) (1.4 * size / 16), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(at.createTransformedShape(path));
        g.setStroke(old);
    }

    Icon icon(Color c) {
        return new Icon() {
            @Override
            public void paintIcon(Component on, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                Theme.prepare(g2);
                Glyph.this.paint(g2, c, x, y, getIconWidth());
                g2.dispose();
            }

            @Override
            public int getIconWidth() {
                return Theme.px(14);
            }

            @Override
            public int getIconHeight() {
                return Theme.px(14);
            }
        };
    }

    static Glyph of(int classId) {
        return switch (classId) {
            case 114 -> CODE;
            case 108 -> LIGHT;
            case 198 -> PARTICLE;
            case 21, 28, 82 -> ASSET;
            case 23, 33, 43, 64, 65, 96, 120, 135, 136, 137, 199, 205, 212 -> MESH;
            case 29, 104, 157, 196 -> GEAR;
            default -> CUBE;
        };
    }

    /** By the asset's file type. */
    static Glyph ofAsset(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".cs")) return CODE;
        if (p.endsWith(".prefab") || p.endsWith(".unity")) return CUBE;
        return p.endsWith(".fbx") || p.endsWith(".mesh") || p.endsWith(".obj") ? MESH : ASSET;
    }
}
