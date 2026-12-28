package com.byteplugins.unitydiff;

import com.byteplugins.unitydiff.core.git.GitBatch;
import com.byteplugins.unitydiff.core.git.GuidIndex;
import com.intellij.openapi.application.PathManager;

import java.io.IOException;
import java.lang.ref.SoftReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** A git repository and its guid index, shared by every open diff window. */
final class Repo {
    private static final ConcurrentHashMap<Path, Repo> ALL = new ConcurrentHashMap<>();

    final Path root;
    private final Path cache;
    private List<String> refs;
    private SoftReference<GuidIndex> index = new SoftReference<>(null);

    private Repo(Path root) {
        this.root = root;
        cache = cache(root);
    }

    /** The repository that holds {@code file}, or null. */
    static Repo of(Path file) {
        for (Path p = file.toAbsolutePath().normalize().getParent(); p != null; p = p.getParent()) {
            // A worktree has a .git file instead of a folder.
            if (Files.exists(p.resolve(".git"))) return ALL.computeIfAbsent(p, Repo::new);
        }
        return null;
    }

    /** The Unity project that holds {@code file}, with or without git, or null. */
    static Path project(Path file) {
        for (Path p = file.toAbsolutePath().normalize().getParent(); p != null; p = p.getParent()) {
            if (Files.isDirectory(p.resolve("Assets")) && Files.isDirectory(p.resolve("ProjectSettings"))) return p;
        }
        return null;
    }

    static boolean firstTime(Path project) {
        return !Files.exists(cache(project).resolve("disk.tsv"));
    }

    /** The project's names on disk now. One at a time: a second window waits and then finds the names cached. */
    static GuidIndex disk(Path project) throws IOException {
        synchronized (ALL) {
            return GuidIndex.disk(project, cache(project));
        }
    }

    private static Path cache(Path root) {
        String id = UUID.nameUUIDFromBytes(root.toString().getBytes(StandardCharsets.UTF_8)).toString();
        return PathManager.getSystemDir().resolve("unity-scene-diff").resolve(id);
    }

    boolean firstTime() {
        return !Files.exists(cache.resolve("metas.tsv"));
    }

    synchronized GuidIndex index() throws IOException {
        List<String> now = GitBatch.run(root, "for-each-ref", "--format=%(objectname) %(refname)");
        GuidIndex ix = index.get();
        if (ix == null || !now.equals(refs)) {
            ix = GuidIndex.load(root, cache);
            index = new SoftReference<>(ix);
            refs = now;
        }
        return ix;
    }
}
