package com.byteplugins.unitydiff.core.git;

import com.byteplugins.unitydiff.core.BinaryAsset;
import com.byteplugins.unitydiff.core.Source;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The project at one commit. Package files are not in git and come from the working copy. */
public final class GitSource implements Source {
    private static final String PACKAGES = "Library/PackageCache/";

    private final Path repo;
    private final GitBatch git;
    private final GuidIndex index;
    private final String rev;
    private final Map<String, Optional<Asset>> assets = new HashMap<>();
    private final Map<String, Optional<String>> texts = new HashMap<>();

    public GitSource(Path repo, GitBatch git, GuidIndex index, String rev) {
        this.repo = repo;
        this.git = git;
        this.index = index;
        this.rev = rev;
    }

    @Override
    public Asset asset(String guid) {
        return assets.computeIfAbsent(guid, g -> {
            List<String> candidates = index.paths(g);
            for (String p : candidates) {
                if (p.startsWith(PACKAGES)) return Optional.of(new Asset(p, true));
                if (g.equals(GuidIndex.guidOf(blob(p + ".meta")))) return Optional.of(new Asset(p, true));
            }
            return candidates.isEmpty() ? Optional.empty() : Optional.of(new Asset(candidates.get(0), false));
        }).orElse(null);
    }

    @Override
    public String text(String path) {
        return texts.computeIfAbsent(path, p -> Optional.ofNullable(blob(p))).orElse(null);
    }

    private String blob(String path) {
        try {
            if (path.startsWith(PACKAGES)) {
                Path f = repo.resolve(path);
                return Files.isRegularFile(f) ? BinaryAsset.decode(Files.readAllBytes(f)) : null;
            }
            return git.text(rev + ":" + path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public List<String> named(String fileName) {
        List<String> out = new ArrayList<>();
        for (String p : index.scripts(fileName)) if (text(p) != null) out.add(p);
        return out;
    }
}
