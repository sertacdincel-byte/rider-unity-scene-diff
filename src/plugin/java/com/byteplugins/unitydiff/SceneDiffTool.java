package com.byteplugins.unitydiff;

import com.intellij.diff.DiffContext;
import com.intellij.diff.FrameDiffTool;
import com.intellij.diff.contents.DiffContent;
import com.intellij.diff.requests.ContentDiffRequest;
import com.intellij.diff.requests.DiffRequest;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** "Unity scene" viewer in the diff window: what changed on which object, instead of YAML lines. */
public final class SceneDiffTool implements FrameDiffTool {
    @Override
    public @NotNull String getName() {
        return "Unity scene";
    }

    @Override
    public boolean canShow(@NotNull DiffContext context, @NotNull DiffRequest request) {
        return sides(request) != null;
    }

    @Override
    public @NotNull DiffViewer createComponent(@NotNull DiffContext context, @NotNull DiffRequest request) {
        return new SceneDiffViewer(context, (ContentDiffRequest) request, sides(request));
    }

    private static List<SceneSide> sides(DiffRequest request) {
        if (!(request instanceof ContentDiffRequest r) || r.getContents().size() != 2) return null;
        List<SceneSide> out = new ArrayList<>();
        boolean scene = false;
        for (DiffContent c : r.getContents()) {
            SceneSide s = SceneSide.of(r, c, out.size());
            out.add(s);
            if (s.empty()) continue;
            if (s.path() == null) continue;
            String p = s.path().toLowerCase(Locale.ROOT);
            if (!p.endsWith(".unity") && !p.endsWith(".prefab")) return null;
            scene = true;
        }
        return scene ? out : null;
    }
}
