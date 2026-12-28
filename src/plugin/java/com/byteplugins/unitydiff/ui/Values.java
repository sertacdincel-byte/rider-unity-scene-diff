package com.byteplugins.unitydiff.ui;

import com.byteplugins.unitydiff.core.Value;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.LinearGradientPaint;
import java.awt.Paint;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Paints a value the way the Unity Inspector shows it. */
final class Values {
    private Values() {}

    enum Look {
        PLAIN(Theme.TEXT, Theme.FIELD, Theme.BORDER), QUIET(Theme.MUTED, Theme.FIELD, Theme.BORDER),
        OLD(Theme.DEL, Theme.DEL_BACK, Theme.DEL), NEW(Theme.ADD, Theme.ADD_BACK, Theme.ADD);

        final Color text, back, border;

        Look(Color text, Color back, Color border) {
            this.text = text;
            this.back = back;
            this.border = border;
        }
    }

    static int height(Value a, Value b) {
        return Theme.px(tall(a) || tall(b) ? 52 : 26);
    }

    private static boolean tall(Value v) {
        return v != null && v.type() == Value.Type.CURVE && v.parts().size() >= 8;
    }

    static void ghost(Graphics2D g, int x, int y, int w, int h, String s, Color c) {
        Stroke old = g.getStroke();
        float d = Theme.px(3);
        g.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1, new float[]{d, d}, 0));
        g.setColor(c);
        g.draw(frame(x, y, w, h));
        g.setStroke(old);
        Theme.text(g, s, Theme.plain(), c, x + Theme.px(8), y, Math.min(h, Theme.px(26)), w - Theme.px(16));
    }

    private static Shape frame(int x, int y, int w, int h) {
        int r = Theme.px(8);
        return new RoundRectangle2D.Double(x + .5, y + .5, w - 1, h - 1, r, r);
    }

    private static void box(Graphics2D g, int x, int y, int w, int h, Look l) {
        g.setColor(l.back);
        g.fill(frame(x, y, w, h));
        g.setColor(l.border);
        g.draw(frame(x, y, w, h));
    }

    static void paint(Graphics2D g, int x, int y, int w, int h, Value v, Look l, boolean struck) {
        List<String> vector = vector(v);
        Font f = struck ? Theme.struck(Theme.plain()) : Theme.plain();
        int pad = Theme.px(8);
        if (vector != null) {
            int gap = Theme.px(4), n = vector.size(), each = (w - gap * (n - 1)) / n;
            for (int i = 0; i < n; i++) {
                int bx = x + i * (each + gap);
                box(g, bx, y, each, h, l);
                int t = Theme.text(g, "XYZW".substring(i, i + 1), Theme.plain(), l == Look.PLAIN ? Theme.MUTED : l.text, bx + pad, y, h, each - pad);
                Theme.text(g, vector.get(i), f, l.text, bx + pad + t + Theme.px(5), y, h, each - pad - t - Theme.px(7));
            }
            return;
        }
        box(g, x, y, w, h, l);
        int at = x + pad, right = x + w - pad;
        switch (v.type()) {
            case BOOL -> {
                int s = Theme.px(13), cy = y + (h - s) / 2;
                g.setColor(l.text);
                g.draw(new RoundRectangle2D.Double(at + .5, cy + .5, s - 1, s - 1, Theme.px(4), Theme.px(4)));
                if (v.text().equals("On")) Glyph.CHECK.paint(g, l.text, at + Theme.px(1), cy + Theme.px(1), s - Theme.px(2));
                at += s + Theme.px(6);
            }
            case COLOR -> {
                Color c = color(v);
                if (c != null) {
                    int sw = Theme.px(38), sh = Theme.px(14), cy = y + (h - sh) / 2;
                    g.setColor(c);
                    g.fillRect(at, cy, sw, sh);
                    g.setColor(Theme.BORDER);
                    g.drawRect(at, cy, sw, sh);
                    at += sw + Theme.px(8);
                }
            }
            case REFERENCE, MISSING_REFERENCE -> {
                int s = Theme.px(14);
                Glyph i = v.type() == Value.Type.MISSING_REFERENCE ? Glyph.WARN : v.parts().size() > 2 ? Glyph.ofAsset(v.parts().get(2)) : Glyph.CUBE;
                if (!v.text().equals("None")) {
                    i.paint(g, l.text, at, y + (h - s) / 2.0, s);
                    at += s + Theme.px(6);
                }
            }
            case CURVE -> {
                if (tall(v) && h > Theme.px(30)) {
                    curve(g, v.parts(), l.text, at, y + Theme.px(6), right - at, h - Theme.px(12));
                    return;
                }
            }
            case GRADIENT -> {
                Paint p = gradient(v, at, right);
                if (p != null) {
                    int sh = Theme.px(14), cy = y + (h - sh) / 2;
                    Paint old = g.getPaint();
                    g.setPaint(p);
                    g.fillRect(at, cy, right - at, sh);
                    g.setPaint(old);
                    g.setColor(Theme.BORDER);
                    g.drawRect(at, cy, right - at, sh);
                    return;
                }
            }
            default -> {
            }
        }
        Theme.text(g, Words.text(v), f, l.text, at, y, h, right - at);
    }

    /** Components of a vector, or null when the value has to be shown as text because rounding would hide the difference. */
    static List<String> vector(Value v) {
        if (v.type() != Value.Type.VECTOR || !v.text().startsWith("(") || !v.text().endsWith(")")) return null;
        String[] p = v.text().substring(1, v.text().length() - 1).split(", ");
        return p.length == v.parts().size() && p.length >= 2 && p.length <= 4 ? List.of(p) : null;
    }

    static Color color(Value v) {
        if (v.type() != Value.Type.COLOR || !v.text().matches("#[0-9A-F]{6}.*")) return null;
        return new Color(Integer.parseInt(v.text().substring(1, 7), 16));
    }

    private static void curve(Graphics2D g, List<String> p, Color c, int x, int y, int w, int h) {
        int n = p.size() / 4;
        double[][] k = new double[n][4];
        try {
            for (int i = 0; i < n; i++) for (int j = 0; j < 4; j++) k[i][j] = Double.parseDouble(p.get(i * 4 + j));
        } catch (NumberFormatException e) {
            Theme.text(g, "Eğri", Theme.plain(), c, x, y, h, w);
            return;
        }
        int steps = 80;
        double t0 = k[0][0], t1 = k[n - 1][0], min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        double[] v = new double[steps + 1];
        for (int s = 0, i = 0; s <= steps; s++) {
            double t = t0 + (t1 - t0) * s / steps;
            while (i < n - 2 && t > k[i + 1][0]) i++;
            v[s] = hermite(k[i], k[i + 1], t);
            min = Math.min(min, v[s]);
            max = Math.max(max, v[s]);
        }
        Path2D path = new Path2D.Double();
        for (int s = 0; s <= steps; s++) {
            double px = x + (double) w * s / steps, py = max - min < 1e-9 ? y + h / 2.0 : y + h - (v[s] - min) / (max - min) * h;
            if (s == 0) path.moveTo(px, py);
            else path.lineTo(px, py);
        }
        g.setColor(c);
        Stroke old = g.getStroke();
        g.setStroke(new BasicStroke(Theme.px(2), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(path);
        g.setStroke(old);
    }

    private static double hermite(double[] a, double[] b, double t) {
        double d = b[0] - a[0];
        // Infinite tangents are how Unity stores a stepped key.
        if (d <= 0 || Double.isInfinite(a[3]) || Double.isInfinite(b[2])) return a[1];
        double u = Math.max(0, Math.min(1, (t - a[0]) / d)), u2 = u * u, u3 = u2 * u;
        return (2 * u3 - 3 * u2 + 1) * a[1] + (u3 - 2 * u2 + u) * d * a[3] + (3 * u2 - 2 * u3) * b[1] + (u3 - u2) * d * b[2];
    }

    private static final Pattern KEY = Pattern.compile("\\bkey(\\d): \\{r: ([^,]+), g: ([^,]+), b: ([^,]+), a: ([^}]+)}");

    private static Paint gradient(Value v, int from, int to) {
        String s = v.parts().isEmpty() ? "" : v.parts().get(0);
        Matcher count = Pattern.compile("m_NumColorKeys: (\\d+)").matcher(s);
        if (!count.find() || to <= from || !v.text().contains(" colors")) return null;
        int n = Integer.parseInt(count.group(1));
        TreeMap<Float, Color> stops = new TreeMap<>();
        try {
            Matcher m = KEY.matcher(s);
            while (m.find()) {
                int i = Integer.parseInt(m.group(1));
                if (i >= n) continue;
                Matcher t = Pattern.compile("\\bctime" + i + ": (\\d+)").matcher(s);
                if (!t.find()) return null;
                stops.put(Math.min(1f, Integer.parseInt(t.group(1)) / 65535f), new Color(unit(m.group(2)), unit(m.group(3)), unit(m.group(4))));
            }
        } catch (NumberFormatException e) {
            return null;
        }
        if (stops.isEmpty()) return null;
        if (stops.size() == 1) return stops.firstEntry().getValue();
        List<Color> colors = new ArrayList<>(stops.values());
        float[] at = new float[stops.size()];
        int i = 0;
        for (Float f : stops.keySet()) at[i++] = f;
        return new LinearGradientPaint(from, 0, to, 0, at, colors.toArray(new Color[0]));
    }

    private static float unit(String s) {
        return Math.max(0, Math.min(1, Float.parseFloat(s)));
    }
}
