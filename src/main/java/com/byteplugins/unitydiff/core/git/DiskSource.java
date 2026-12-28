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

/** The project as it is on disk, for a project whose history cannot be read. */
public final class DiskSource implements Source {
    private final Path project;
    private final GuidIndex index;
    private final boolean exact;
    private final Map<String, Optional<String>> texts = new HashMap<>();

    /** {@code index} comes from {@link GuidIndex#disk}; {@code exact} is false when this stands in for an older revision. */
    public DiskSource(Path project, GuidIndex index, boolean exact) {
        this.project = project;
        this.index = index;
        this.exact = exact;
    }

    @Override
    public Asset asset(String guid) {
        List<String> p = index.paths(guid);
        return p.isEmpty() ? null : new Asset(p.get(0), true);
    }

    @Override
    public String text(String path) {
        return texts.computeIfAbsent(path, p -> {
            try {
                Path f = project.resolve(p);
                return Files.isRegularFile(f) ? Optional.of(BinaryAsset.decode(Files.readAllBytes(f))) : Optional.empty();
            } catch (IOException | InvalidPathException e) {
                return Optional.empty();
            }
        }).orElse(null);
    }

    @Override
    public List<String> named(String fileName) {
        List<String> out = new ArrayList<>();
        for (String p : index.scripts(fileName)) if (text(p) != null) out.add(p);
        return out;
    }

    @Override
    public boolean exact() {
        return exact;
    }
}
