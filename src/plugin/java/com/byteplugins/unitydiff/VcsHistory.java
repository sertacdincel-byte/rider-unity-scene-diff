package com.byteplugins.unitydiff;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vcs.FilePath;
import com.intellij.openapi.vcs.LocalFilePath;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Revisions of a file as the project's version control plugin lists them. Rider's file history tells a viewer
 * which revision it shows only for some of these plugins; for the others the name in the title is all there is.
 * By reflection, for the same reason as in {@link SceneSide}.
 */
final class VcsHistory {
    private static final Logger LOG = Logger.getInstance(VcsHistory.class);
    private final Project project;
    private final Map<String, List<?>> revisions = new HashMap<>();

    VcsHistory(Project project) {
        this.project = project;
    }

    /** Null when no revision, or more than one, goes by that title. Asks the server, so not for the UI thread. */
    byte[] bytes(String path, String title) {
        if (project == null || path == null || title == null || title.isBlank()) return null;
        try {
            List<?> all = revisions.get(path);
            if (all == null) revisions.put(path, all = list(path));
            List<Object> named = new ArrayList<>();
            for (Object r : all) if (titled(title, (String) SceneSide.call(SceneSide.call(r, "getRevisionNumber"), "asString"))) named.add(r);
            if (named.size() == 1) return (byte[]) SceneSide.call(named.get(0), "loadContent");
            LOG.warn(named.size() + " of " + all.size() + " revisions are named " + title + " for " + path);
        } catch (InvocationTargetException e) {
            LOG.warn("no history for " + path, e.getCause());
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warn("no history for " + path, e);
        }
        return null;
    }

    /** Rider appends " (Local)" or the like to some titles. */
    static boolean titled(String title, String revision) {
        return revision != null && !revision.isEmpty() && (title.equals(revision) || title.startsWith(revision + " ("));
    }

    private List<?> list(String path) throws ReflectiveOperationException {
        ClassLoader loader = ExtensionPointName.create("com.intellij.vcs").getExtensionList().get(0).getClass().getClassLoader();
        FilePath file = new LocalFilePath(path, false);
        Class<?> managers = Class.forName("com.intellij.openapi.vcs.ProjectLevelVcsManager", true, loader);
        Object manager = managers.getMethod("getInstance", Project.class).invoke(null, project);
        Object vcs = managers.getMethod("getVcsFor", FilePath.class).invoke(manager, file);
        Object provider = vcs == null ? null : SceneSide.call(vcs, "getVcsHistoryProvider");
        if (provider == null) return List.of();
        Object session = Class.forName("com.intellij.openapi.vcs.history.VcsHistoryProvider", true, loader).getMethod("createSessionFor", FilePath.class).invoke(provider, file);
        return session == null ? List.of() : (List<?>) SceneSide.call(session, "getRevisionList");
    }
}
