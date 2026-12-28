package com.byteplugins.unitydiff.core.git;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveAction;
import java.util.stream.Stream;

/**
 * Every path a guid ever had, newest first, collected from the {@code .meta} files of the whole git history
 * and of the package cache; or, from {@link #disk}, the paths guids have on disk now. Git objects never change, so the result is kept on disk and only extended.
 */
public final class GuidIndex {
    private final Map<String, List<String>> paths = new HashMap<>();
    private final Map<String, List<String>> scripts = new HashMap<>();

    private GuidIndex() {}

    public List<String> paths(String guid) {
        return paths.getOrDefault(guid, List.of());
    }

    public List<String> scripts(String fileName) {
        return scripts.getOrDefault(fileName, List.of());
    }

    public int size() {
        return paths.size();
    }

    private void add(String guid, String path) {
        List<String> l = paths.computeIfAbsent(guid, k -> new ArrayList<>(1));
        if (l.contains(path)) return;
        l.add(path);
        if (path.endsWith(".cs")) scripts.computeIfAbsent(path.substring(path.lastIndexOf('/') + 1), k -> new ArrayList<>(1)).add(path);
    }

    public static GuidIndex load(Path repo, Path cacheDir) throws IOException {
        Files.createDirectories(cacheDir);
        GuidIndex ix = new GuidIndex();
        for (String[] r : history(repo, cacheDir.resolve("metas.tsv"))) ix.add(r[0], r[1]);
        for (String[] r : packages(repo, cacheDir.resolve("packages.tsv"))) ix.add(r[0], r[1]);
        return ix;
    }

    /** The project's files as they are now, for a project without git. Only {@code .meta} files that changed since the last call are read. */
    public static GuidIndex disk(Path project, Path cacheDir) throws IOException {
        Files.createDirectories(cacheDir);
        Path cache = cacheDir.resolve("disk.tsv");
        Map<String, String[]> known = new HashMap<>();
        if (Files.exists(cache)) {
            try (BufferedReader r = Files.newBufferedReader(cache)) {
                for (String l; (l = r.readLine()) != null; ) {
                    String[] f = l.split("\t", 3);
                    if (f.length == 3) known.put(f[2], f);
                }
            }
        }
        Map<String, String[]> now = new ConcurrentHashMap<>();
        // Few threads: a big project has far more files than a disk should be asked for at once.
        try (ForkJoinPool pool = new ForkJoinPool(4)) {
            for (String d : new String[]{"Assets", "Packages"}) {
                if (Files.isDirectory(project.resolve(d))) pool.invoke(new Folder(project, project.resolve(d), known, now));
            }
        }
        List<String[]> rows = new ArrayList<>(now.values());
        // Assets before Packages, and always the same one first if two files share a guid.
        rows.sort(Comparator.comparing(r -> r[2]));
        boolean same = known.size() == rows.size();
        for (String[] r : rows) same = same && known.get(r[2]) == r;
        if (!same) write(cache, rows.stream().map(r -> String.join("\t", r)));
        GuidIndex ix = new GuidIndex();
        for (String[] r : rows) if (!r[1].isEmpty()) ix.add(r[1], r[2]);
        for (String[] r : packages(project, cacheDir.resolve("packages.tsv"))) ix.add(r[0], r[1]);
        return ix;
    }

    /** Reads the {@code .meta} files below one folder into rows of size and time, guid, and asset path. */
    private static final class Folder extends RecursiveAction {
        private static final long serialVersionUID = 1;
        private final transient Path project, dir;
        private final transient Map<String, String[]> known, out;

        Folder(Path project, Path dir, Map<String, String[]> known, Map<String, String[]> out) {
            this.project = project;
            this.dir = dir;
            this.known = known;
            this.out = out;
        }

        @Override
        protected void compute() {
            List<Folder> inner = new ArrayList<>();
            try {
                Files.walkFileTree(dir, Set.of(), 1, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path f, BasicFileAttributes at) {
                        String n = f.getFileName().toString();
                        if (at.isDirectory()) {
                            // Unity does not import these folders.
                            if (!n.startsWith(".") && !n.endsWith("~")) inner.add(new Folder(project, f, known, out));
                        } else if (n.endsWith(".meta")) {
                            meta(f, at.size() + ":" + at.lastModifiedTime().toMillis());
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path f, IOException e) {
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException ignored) {
                // An unreadable folder only costs its names in the diff.
            }
            invokeAll(inner);
        }

        private void meta(Path f, String stamp) {
            String p = project.relativize(f).toString().replace('\\', '/');
            p = p.substring(0, p.length() - 5);
            String[] row = known.get(p);
            if (row == null || !row[0].equals(stamp)) {
                try {
                    row = new String[]{stamp, Objects.requireNonNullElse(guid(f), ""), p};
                } catch (IOException e) {
                    return;
                }
            }
            out.put(p, row);
        }

        /** Unity writes the guid at the top; import settings below it can be long. */
        private static String guid(Path f) throws IOException {
            try (InputStream in = Files.newInputStream(f)) {
                byte[] top = in.readNBytes(128);
                String g = guidOf(new String(top, StandardCharsets.ISO_8859_1));
                return g != null || top.length < 128 ? g : guidOf(new String(top, StandardCharsets.ISO_8859_1) + new String(in.readAllBytes(), StandardCharsets.ISO_8859_1));
            }
        }
    }

    /** Rows of blob, guid and path; only blobs that are not cached yet are read. */
    private static List<String[]> history(Path repo, Path cache) throws IOException {
        Map<String, String> known = new HashMap<>();
        if (Files.exists(cache)) {
            try (BufferedReader r = Files.newBufferedReader(cache)) {
                for (String l; (l = r.readLine()) != null; ) known.put(l.substring(0, 40), l.substring(41));
            }
        }
        Set<String> seen = new HashSet<>();
        List<String[]> order = new ArrayList<>();
        for (String l : GitBatch.run(repo, "log", "--all", "--raw", "--no-abbrev", "--no-renames", "--diff-filter=AM", "--format=", "--", "*.meta")) {
            int tab = l.indexOf('\t');
            if (tab < 0) continue;
            String blob = l.substring(56, 96), path = l.substring(tab + 1);
            if (seen.add(blob + path)) order.add(new String[]{blob, path.substring(0, path.length() - 5)});
        }
        List<String> missing = new ArrayList<>(new HashSet<>(order.stream().map(r -> r[0]).filter(b -> !known.containsKey(b)).toList()));
        if (!missing.isEmpty()) {
            Map<String, String> found = new ConcurrentHashMap<>();
            int workers = 4;
            List<Thread> ts = new ArrayList<>();
            List<IOException> errors = java.util.Collections.synchronizedList(new ArrayList<>());
            for (int w = 0; w < workers; w++) {
                int from = w;
                Thread t = new Thread(() -> {
                    try (GitBatch g = new GitBatch(repo)) {
                        for (int i = from; i < missing.size(); i += workers) {
                            String guid = guidOf(g.text(missing.get(i)));
                            found.put(missing.get(i), guid == null ? "" : guid);
                        }
                    } catch (IOException e) {
                        errors.add(e);
                    }
                }, "guid-index-" + w);
                ts.add(t);
                t.start();
            }
            try {
                for (Thread t : ts) t.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
            if (!errors.isEmpty()) throw errors.get(0);
            known.putAll(found);
            write(cache, known.entrySet().stream().map(e -> e.getKey() + "\t" + e.getValue()));
        }
        List<String[]> out = new ArrayList<>();
        for (String[] r : order) {
            String g = known.get(r[0]);
            if (g != null && !g.isEmpty()) out.add(new String[]{g, r[1]});
        }
        return out;
    }

    /** Package folders carry their version in the name, so each one is read once. */
    private static List<String[]> packages(Path repo, Path cache) throws IOException {
        Path root = repo.resolve("Library/PackageCache");
        if (!Files.isDirectory(root)) return List.of();
        Map<String, List<String[]>> known = new LinkedHashMap<>();
        if (Files.exists(cache)) {
            try (BufferedReader r = Files.newBufferedReader(cache)) {
                for (String l; (l = r.readLine()) != null; ) {
                    String[] f = l.split("\t");
                    List<String[]> rows = known.computeIfAbsent(f[0], k -> new ArrayList<>());
                    if (f.length == 3) rows.add(new String[]{f[1], f[2]});
                }
            }
        }
        List<Path> dirs;
        try (Stream<Path> s = Files.list(root)) {
            dirs = s.filter(Files::isDirectory).toList();
        }
        List<Path> fresh = dirs.stream().filter(d -> !known.containsKey(d.getFileName().toString())).toList();
        if (!fresh.isEmpty()) {
            Map<String, List<String[]>> read = new ConcurrentHashMap<>();
            fresh.parallelStream().forEach(d -> read.put(d.getFileName().toString(), scan(repo, d)));
            known.putAll(read);
            write(cache, known.entrySet().stream().flatMap(e -> e.getValue().isEmpty() ? Stream.of(e.getKey())
                    : e.getValue().stream().map(r -> e.getKey() + "\t" + r[0] + "\t" + r[1])));
        }
        List<String[]> out = new ArrayList<>();
        for (Path d : dirs) out.addAll(known.getOrDefault(d.getFileName().toString(), List.of()));
        return out;
    }

    private static List<String[]> scan(Path repo, Path dir) {
        List<String[]> out = new ArrayList<>();
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path f, BasicFileAttributes at) {
                    String n = f.toString();
                    if (!n.endsWith(".meta")) return FileVisitResult.CONTINUE;
                    try {
                        String g = guidOf(Files.readString(f, StandardCharsets.ISO_8859_1));
                        String rel = repo.relativize(f).toString().replace('\\', '/');
                        if (g != null) out.add(new String[]{g, rel.substring(0, rel.length() - 5)});
                    } catch (IOException ignored) {
                        // An unreadable package file only costs its name in the diff.
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path f, IOException e) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
            // Same: whatever was read so far is still useful.
        }
        return out;
    }

    private static void write(Path file, Stream<String> lines) throws IOException {
        Path tmp = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
        try {
            Files.write(tmp, (Iterable<String>) lines::iterator);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // Another process may be reading the cache. Without it the next load only takes longer.
            Files.deleteIfExists(tmp);
        }
    }

    static String guidOf(String meta) {
        if (meta == null) return null;
        int i = meta.startsWith("guid: ") ? 0 : meta.indexOf("\nguid: ") + 1;
        if (i == 0 && !meta.startsWith("guid: ") || meta.length() < i + 38) return null;
        String g = meta.substring(i + 6, i + 38);
        return g.chars().allMatch(c -> Character.digit(c, 16) >= 0) ? g : null;
    }
}
