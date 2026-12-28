package com.byteplugins.unitydiff.core.git;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The file changes of a commit range, as pairs of blobs. */
public final class History {
    /** Blob ids are null on the side where the file does not exist. */
    public record Change(String commit, String parent, String oldBlob, String newBlob, String oldPath, String path) {
        public String label() {
            return commit.substring(0, 9) + ":" + path;
        }
    }

    private History() {}

    public static List<Change> of(Path repo, List<String> logArgs) throws IOException {
        List<String> args = new ArrayList<>(List.of("log", "--no-merges", "--raw", "--no-abbrev", "-M", "--format=@%H %P"));
        args.addAll(logArgs);
        List<Change> out = new ArrayList<>();
        String commit = "", parent = "";
        for (String l : GitBatch.run(repo, args.toArray(String[]::new))) {
            if (l.startsWith("@")) {
                String[] h = l.substring(1).split(" ");
                commit = h[0];
                parent = h.length > 1 ? h[1] : "";
            } else if (l.startsWith(":")) {
                String[] t = l.split("\t");
                String[] f = t[0].split(" ");
                String path = t[t.length - 1];
                if (!path.endsWith(".unity") && !path.endsWith(".prefab")) continue;
                out.add(new Change(commit, parent, blob(f[2]), blob(f[3]), t[1], path));
            }
        }
        return out;
    }

    private static String blob(String id) {
        return id.startsWith("0000000000") ? null : id;
    }
}
