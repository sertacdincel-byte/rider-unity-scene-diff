package com.byteplugins.unitydiff.core.git;

import com.byteplugins.unitydiff.core.BinaryAsset;
import com.byteplugins.unitydiff.core.Source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The project as it is on disk, including files that are not committed yet. */
public final class WorkingSource implements Source {
    private final Path repo;
    private final GuidIndex index;
    private final Map<String, String> uncommitted = new HashMap<>();
    private final Map<String, Optional<Asset>> assets = new HashMap<>();
    private final Map<String, Optional<String>> texts = new HashMap<>();

    public WorkingSource(Path repo, GuidIndex index) throws IOException {
        this.repo = repo;
        this.index = index;
        List<String> metas = new ArrayList<>(GitBatch.run(repo, "ls-files", "--others", "--exclude-standard", "--", "*.meta"));
        metas.addAll(GitBatch.run(repo, "diff", "--name-only", "--no-renames", "--diff-filter=AM", "--", "*.meta"));
        metas.addAll(GitBatch.run(repo, "diff", "--cached", "--name-only", "--no-renames", "--diff-filter=AM", "--", "*.meta"));
        for (String m : metas) {
            String g = GuidIndex.guidOf(read(m));
            if (g != null) uncommitted.put(g, m.substring(0, m.length() - 5));
        }
    }

    @Override
    public Asset asset(String guid) {
        return assets.computeIfAbsent(guid, g -> {
            String own = uncommitted.get(g);
            if (own != null) return Optional.of(new Asset(own, true));
            List<String> candidates = index.paths(g);
            for (String p : candidates) if (g.equals(GuidIndex.guidOf(read(p + ".meta")))) return Optional.of(new Asset(p, true));
            return candidates.isEmpty() ? Optional.empty() : Optional.of(new Asset(candidates.get(0), false));
        }).orElse(null);
    }

    @Override
    public String text(String path) {
        return texts.computeIfAbsent(path, p -> Optional.ofNullable(read(p))).orElse(null);
    }

    private String read(String path) {
        try {
            Path f = repo.resolve(path);
            return Files.isRegularFile(f) ? BinaryAsset.decode(Files.readAllBytes(f)) : null;
        } catch (IOException | InvalidPathException e) {
            return null;
        }
    }

    @Override
    public List<String> named(String fileName) {
        List<String> out = new ArrayList<>();
        for (String p : index.scripts(fileName)) if (text(p) != null) out.add(p);
        for (String p : uncommitted.values()) if (p.endsWith("/" + fileName) && !out.contains(p) && text(p) != null) out.add(p);
        return out;
    }
}
