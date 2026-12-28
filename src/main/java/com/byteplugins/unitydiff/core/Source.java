package com.byteplugins.unitydiff.core;

import java.util.List;

/** The project as it was on one side of the diff; asset names, prefabs and scripts are read through it. */
public interface Source {
    /** {@code exists} is false when the guid is known but its asset is gone on this side. */
    record Asset(String path, boolean exists) {
        public String name() {
            String n = path.substring(path.lastIndexOf('/') + 1);
            int dot = n.lastIndexOf('.');
            return dot > 0 ? n.substring(0, dot) : n;
        }

        public String extension() {
            int dot = path.lastIndexOf('.');
            return dot < 0 ? "" : path.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** Null when no revision of the project knows the guid. */
    Asset asset(String guid);

    /** Text of a project file on this side, or null. */
    String text(String path);

    /** Paths on this side whose file name is {@code fileName}. */
    List<String> named(String fileName);

    /**
     * False when this is the project at another time than the side it stands for. Names found in it are still
     * worth showing, but its contents prove nothing: not that a value equals the prefab's, nor that a script lost a field.
     */
    default boolean exact() {
        return true;
    }

    Source NONE = new Source() {
        @Override
        public Asset asset(String guid) {
            return null;
        }

        @Override
        public String text(String path) {
            return null;
        }

        @Override
        public List<String> named(String fileName) {
            return List.of();
        }

        @Override
        public boolean exact() {
            return false;
        }
    };
}
