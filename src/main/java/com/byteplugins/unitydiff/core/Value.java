package com.byteplugins.unitydiff.core;

import java.util.List;

/** A displayable value. {@code text} always stands on its own; {@code parts} carries what a widget needs. */
public record Value(Type type, String text, List<String> parts) {
    public enum Type { TEXT, NUMBER, BOOL, ENUM, VECTOR, COLOR, REFERENCE, MISSING_REFERENCE, CURVE, GRADIENT, LIST, GROUP, PREFAB }

    /** Stands for a prefab value that could not be read, so nothing may be concluded from it. */
    public static final Value UNKNOWN_PREFAB = new Value(Type.PREFAB, "prefab", List.of());

    /** Several objects are shown as one and their values differ. */
    public static final Value MIXED = new Value(Type.TEXT, "—", List.of());

    static Value text(String s) {
        return new Value(Num.parse(s) != null ? Type.NUMBER : Type.TEXT, Num.show(s), List.of(s));
    }

    @Override
    public String toString() {
        return text;
    }
}
