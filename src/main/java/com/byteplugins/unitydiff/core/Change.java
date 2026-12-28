package com.byteplugins.unitydiff.core;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** The result model. Everything here is language-neutral; the viewer turns the enums into words. */
public final class Change {
    private Change() {}

    public enum Status { ADDED, REMOVED, CHANGED }

    public enum State {
        CHANGED, ADDED, REMOVED,
        /** The script gained this field; compare {@link Field#scriptDefault}. */
        SCRIPT_ADDED,
        /** Proven gone: the script and all its base classes were read and none of them serializes the field. */
        SCRIPT_REMOVED,
        SCRIPT_RENAMED,
        OVERRIDE_ADDED, OVERRIDE_CHANGED, OVERRIDE_REMOVED,
        ORDER,
        /** Not changed by this file: only in {@link Component#unchanged()}. The two values differ when the source prefab changed. */
        SAME
    }

    /** Why a change is folded away by default. Folded changes are always counted, never dropped. */
    public enum Quiet { DERIVED, PRECISION, SAME_AS_PREFAB, ORDER, BOOKKEEPING, UNITY_UPGRADE, FORMATTING }

    public enum Kind { GAME_OBJECT, PREFAB_INSTANCE, SCENE_SETTINGS, EMBEDDED_ASSET }

    public static final class Field {
        public final State state;
        public final String path;
        public final String label;
        public final Value before;
        public final Value after;
        public final Quiet quiet;
        /** Header the field sits under in the script, and its tooltip; null when unknown. */
        public String header;
        public String tooltip;
        /** Position in the script, for Inspector order; -1 when unknown. */
        public int order = -1;
        public String scriptDefault;
        public boolean equalsDefault;
        /** Label the field had before {@link State#SCRIPT_RENAMED}. */
        public String formerLabel;
        /** 0-based lines, exclusive end; -1 when the side has none. */
        public int oldStart = -1, oldEnd = -1, newStart = -1, newEnd = -1;

        Field(State state, String path, String label, Value before, Value after, Quiet quiet) {
            this.state = state;
            this.path = path;
            this.label = label;
            this.before = before;
            this.after = after;
            this.quiet = quiet;
        }

        /** This field when several objects are shown together and do not agree on its value. */
        public Field mixed() {
            Field f = new Field(state, path, label, Value.MIXED, Value.MIXED, quiet);
            f.header = header;
            f.tooltip = tooltip;
            f.order = order;
            return f;
        }
    }

    public static final class Component {
        public final Status status;
        public final int classId;
        /** Script name for a MonoBehaviour, Unity's type name otherwise. */
        public final String type;
        /** Object inside the prefab this component belongs to; empty for the object itself. */
        public final String child;
        /** True when {@link #child} could not be named, as for children of a model file. */
        public boolean childUnknown;
        final List<Field> fields = new ArrayList<>();
        private Supplier<List<Field>> lazy, context;
        private List<Field> unchanged;

        Component(Status status, int classId, String type, String child) {
            this.status = status;
            this.classId = classId;
            this.type = type;
            this.child = child;
        }

        void lazy(Supplier<List<Field>> s) {
            lazy = s;
        }

        public List<Field> fields() {
            if (lazy != null) {
                fields.addAll(lazy.get());
                lazy = null;
            }
            return fields;
        }

        void context(Supplier<List<Field>> s) {
            context = s;
        }

        /** The other fields of a changed component, as they are after the change. */
        public List<Field> unchanged() {
            if (unchanged == null) unchanged = context == null ? List.of() : context.get();
            return unchanged;
        }

        public boolean visible() {
            return status != Status.CHANGED || fields.stream().anyMatch(f -> f.quiet == null);
        }
    }

    public static final class Obj {
        public final String key;
        public final Kind kind;
        public final Status status;
        public final String path;
        /** Source prefab or model of an instance, else null. */
        public final Value source;
        public final List<Component> components = new ArrayList<>();

        /** Names of the components that did not change. */
        public List<String> untouched = List.of();
        /** Names of the components that only changed in the source prefab. */
        public List<String> changedInPrefab = List.of();

        Obj(String key, Kind kind, Status status, String path, Value source) {
            this.key = key;
            this.kind = kind;
            this.status = status;
            this.path = path;
            this.source = source;
        }

        public String name() {
            return path.substring(path.lastIndexOf('/') + 1);
        }

        public boolean visible() {
            return status != Status.CHANGED || components.stream().anyMatch(Component::visible);
        }
    }

    /** Lines no rule explained, shown as they are. */
    public record Raw(String path, String type, int oldLine, int newLine, List<String> removed, List<String> added) {}
}
