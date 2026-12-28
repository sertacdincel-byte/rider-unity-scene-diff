package com.byteplugins.unitydiff.core;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

final class Num {
    private Num() {}

    static Double parse(String s) {
        if (s == null || s.isEmpty() || s.length() > 40) return null;
        char c = s.charAt(0);
        if (c != '-' && c != '+' && c != '.' && !Character.isDigit(c)) return null;
        char last = s.charAt(s.length() - 1);
        if (!Character.isDigit(last) && last != '.') return null;
        try {
            return Double.valueOf(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean fractional(String s) {
        return s.indexOf('.') >= 0 || s.indexOf('e') >= 0 || s.indexOf('E') >= 0;
    }

    static boolean equal(String a, String b) {
        if (a.equals(b)) return true;
        Double x = parse(a), y = parse(b);
        return x != null && y != null && x.doubleValue() == y.doubleValue();
    }

    /** Different text for what is the same float in practice. Two integers are never noise: they may be ids or masks. */
    static boolean noise(String a, String b) {
        if (a.equals(b)) return true;
        Double x = parse(a), y = parse(b);
        if (x == null || y == null) return false;
        if (x.doubleValue() == y.doubleValue()) return true;
        if (!fractional(a) && !fractional(b)) return false;
        return Math.abs(x - y) <= 2e-6 * Math.max(1, Math.max(Math.abs(x), Math.abs(y)));
    }

    /** Short form for display: four decimals, or three significant digits for small values. */
    static String show(String s) {
        Double d = parse(s);
        if (d == null || !fractional(s) || d.isInfinite()) return s;
        if (d == 0) return "0";
        BigDecimal v = new BigDecimal(s);
        v = Math.abs(d) < 0.001 ? v.round(new MathContext(3)) : v.setScale(4, RoundingMode.HALF_UP);
        v = v.stripTrailingZeros();
        return Math.abs(d) < 1e-6 ? v.toString() : v.toPlainString();
    }

    static String show(double d) {
        return show(Double.toString(d).contains(".") || Double.toString(d).contains("E") ? Double.toString(d) : d + ".0");
    }

    /** Unity's Z-X-Y Euler angles of a quaternion, in degrees, 0..360 folded to -180..180 where that reads shorter. */
    static double[] euler(double x, double y, double z, double w) {
        double n = Math.sqrt(x * x + y * y + z * z + w * w);
        if (n < 1e-9) return new double[]{0, 0, 0};
        x /= n;
        y /= n;
        z /= n;
        w /= n;
        double sx = 2 * (w * x - y * z);
        double ex, ey, ez;
        if (Math.abs(sx) > 0.999999) {
            ex = Math.copySign(90, sx);
            ey = Math.toDegrees(2 * Math.atan2(y, w));
            ez = 0;
        } else {
            ex = Math.toDegrees(Math.asin(sx));
            ey = Math.toDegrees(Math.atan2(2 * (w * y + x * z), 1 - 2 * (x * x + y * y)));
            ez = Math.toDegrees(Math.atan2(2 * (w * z + x * y), 1 - 2 * (x * x + z * z)));
        }
        return new double[]{tidy(ex), tidy(ey), tidy(ez)};
    }

    private static double tidy(double a) {
        while (a > 180) a -= 360;
        while (a <= -180) a += 360;
        double r = Math.rint(a * 1000) / 1000;
        return r == 0 ? 0 : r;
    }
}
