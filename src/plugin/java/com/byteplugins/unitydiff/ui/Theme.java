package com.byteplugins.unitydiff.ui;

import com.intellij.ui.JBColor;
import com.intellij.ui.scale.JBUIScale;
import com.intellij.util.ui.GraphicsUtil;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.TextAttribute;
import java.util.HashMap;
import java.util.Map;

/** Colours and fonts of the approved design, for light and dark themes. */
final class Theme {
    private Theme() {}

    static final Color BACK = c(0xFFFFFF, 0x1E1F22), PANEL = c(0xF7F8FA, 0x2B2D30), HEAD = c(0xECEEF2, 0x33363B), LINE = c(0xD3D5DB, 0x43454A);
    static final Color TEXT = c(0x1E1F22, 0xDFE1E5), MUTED = c(0x5F636D, 0xA9AEB8), SELECTED = c(0xD4E2FF, 0x2E436E);
    static final Color FIELD = c(0xFFFFFF, 0x1A1B1D), BORDER = c(0xB4B8C2, 0x55585F);
    static final Color ADD = c(0x1C6B33, 0x86D090), ADD_BACK = c(0xDFF3E3, 0x21362A);
    static final Color DEL = c(0xB3261E, 0xFF9A90), DEL_BACK = c(0xFCE4E2, 0x472827);
    static final Color CHANGE = c(0x2459B8, 0x8DB4FF), CHANGE_BACK = c(0xE4EDFF, 0x25324D), WARN = c(0x7A5300, 0xE8BE66);

    private static Color c(int light, int dark) {
        return new JBColor(new Color(light), new Color(dark));
    }

    static int px(int v) {
        return JBUI.scale(v);
    }

    private static final Map<String, Font> FONTS = new HashMap<>();

    /** Asset names can be Korean or Chinese, so every font needs its fallbacks. */
    static Font font(int style, float delta) {
        Font base = UIUtil.getLabelFont();
        return FONTS.computeIfAbsent(base.getName() + base.getSize2D() + "/" + style + "/" + delta,
                k -> UIUtil.getFontWithFallback(base.deriveFont(style, base.getSize2D() + JBUIScale.scale(delta))));
    }

    static Font plain() {
        return font(Font.PLAIN, 0);
    }

    static Font bold() {
        return font(Font.BOLD, 0);
    }

    static Font small() {
        return font(Font.PLAIN, -1);
    }

    static Font struck(Font f) {
        return f.deriveFont(Map.of(TextAttribute.STRIKETHROUGH, TextAttribute.STRIKETHROUGH_ON));
    }

    static void prepare(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        GraphicsUtil.setupAntialiasing(g);
        g.setStroke(new BasicStroke(Math.max(1f, JBUIScale.scale(1f))));
    }

    /** Draws {@code s} vertically centred in a line box, shortened to {@code w}; returns the width used. */
    static int text(Graphics2D g, String s, Font f, Color c, int x, int y, int h, int w) {
        FontMetrics m = g.getFontMetrics(f);
        String t = fit(m, s, w);
        if (t.isEmpty()) return 0;
        g.setFont(f);
        g.setColor(c);
        g.drawString(t, x, y + (h - m.getHeight()) / 2 + m.getAscent());
        return m.stringWidth(t);
    }

    static int textRight(Graphics2D g, String s, Font f, Color c, int right, int y, int h, int w) {
        FontMetrics m = g.getFontMetrics(f);
        String t = fit(m, s, w);
        return text(g, t, f, c, right - m.stringWidth(t), y, h, w);
    }

    static String fit(FontMetrics m, String s, int w) {
        if (s == null || w <= 0) return "";
        String t = s.length() > 600 ? s.substring(0, 600) : s;
        if (m.stringWidth(t) <= w) return t;
        int lo = 0, hi = t.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (m.stringWidth(t.substring(0, mid) + "…") <= w) lo = mid;
            else hi = mid - 1;
        }
        return lo == 0 ? "" : t.substring(0, lo).stripTrailing() + "…";
    }
}
