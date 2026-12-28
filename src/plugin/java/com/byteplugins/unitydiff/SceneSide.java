package com.byteplugins.unitydiff;

import com.byteplugins.unitydiff.core.BinaryAsset;
import com.byteplugins.unitydiff.core.Lines;
import com.byteplugins.unitydiff.core.UnityFile;
import com.byteplugins.unitydiff.core.git.GitBatch;
import com.intellij.codeInsight.daemon.SyntheticPsiFileSupport;
import com.intellij.diff.contents.DiffContent;
import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.contents.EmptyContent;
import com.intellij.diff.contents.FileContent;
import com.intellij.diff.requests.ContentDiffRequest;
import com.intellij.diff.requests.DiffRequest;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.Pair;
import com.intellij.openapi.vcs.FilePath;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.testFramework.LightVirtualFile;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * One side of a diff request. {@code path} is null when the content does not say where it comes from,
 * {@code revision} is empty when it does not say which commit. {@code title} is what the diff window shows above the side,
 * {@code vcs} the version control plugin's revision object, {@code origin} its file path and revision number;
 * these and {@code document} and {@code file} can be null.
 */
record SceneSide(boolean empty, boolean local, String path, String revision, String title, Document document, VirtualFile file, Object vcs, Pair<?, ?> origin) {
    /** {@code converted}: the lines are not what Rider itself would show for this side. */
    record Read(UnityFile file, boolean converted) {}

    /** The side cannot be shown; the messages are for the user. */
    static final class Unreadable extends Exception {
        final String why;

        Unreadable(String title, String why) {
            super(title);
            this.why = why;
        }
    }

    private static final Logger LOG = Logger.getInstance(SceneSide.class);
    private static final String PLASTIC = "com.unity.versioncontrol.application.";
    private static volatile Key<?> revisionInfo, change;

    /** {@code index}: 0 for the old side, 1 for the new one. */
    static SceneSide of(ContentDiffRequest request, DiffContent c, int index) {
        if (c instanceof EmptyContent) return new SceneSide(true, false, null, "", null, null, null, null, null);
        Document doc = c instanceof DocumentContent dc ? dc.getDocument() : null;
        VirtualFile file = c instanceof FileContent fc ? fc.getFile() : null;
        boolean local = file != null && file.isInLocalFileSystem();
        String path = local ? file.getPath() : null, revision = "";
        Pair<?, ?> origin = null;
        Key<?> key = revisionInfo;
        // Looked up lazily: the key exists only once the VCS diff code has been loaded.
        if (key == null) revisionInfo = key = Key.findKeyByName("Merge.RevisionInfo");
        if (key != null && c.getUserData(key) instanceof Pair<?, ?> pair) {
            if (path == null && pair.first instanceof FilePath fp) path = fp.getPath();
            origin = pair;
            if (pair.second != null) revision = commit(pair.second);
        }
        if (path == null && c instanceof DocumentContent dc) {
            path = original(dc.getHighlightFile());
            if (path == null) path = original(ReadAction.compute(() -> FileDocumentManager.getInstance().getFile(dc.getDocument())));
        }
        if (path == null) path = original(file);
        return new SceneSide(false, local, path, revision, request.getContentTitles().get(index), doc, file, vcs(request, index), origin);
    }

    /** By reflection: VcsRevisionNumber sits in a platform module that a plugin does not see unless it depends on it. */
    private static String commit(Object revisionNumber) {
        try {
            return call(revisionNumber, "asString") instanceof String s ? s : "";
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "";
        }
    }

    static Object call(Object o, String method) throws ReflectiveOperationException {
        Method m = o.getClass().getMethod(method);
        m.setAccessible(true);
        return m.invoke(o);
    }

    private static Object vcs(DiffRequest request, int index) {
        Key<?> key = change;
        if (key == null) change = key = Key.findKeyByName("DiffRequestPresentable.Change");
        Object c = key == null ? null : request.getUserData(key);
        try {
            return c == null ? null : call(c, index == 0 ? "getBeforeRevision" : "getAfterRevision");
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** The bytes a version control plugin has for this side, or null when it only hands out text. */
    private byte[] vcsBytes(Project project) {
        for (String m : new String[]{"getContentAsBytes", "getBinaryContent"}) {
            try {
                if (vcs != null && call(vcs, m) instanceof byte[] b) return b;
            } catch (ReflectiveOperationException | RuntimeException e) {
                // Not every version control plugin has these.
            }
        }
        return plasticBytes(project);
    }

    /** Unity Version Control hands out .unity revisions as text; its revision class for binary files gives the bytes. */
    private byte[] plasticBytes(Project project) {
        try {
            Pair<?, ?> o = origin != null && plastic(origin.second) ? origin : vcs == null ? null : Pair.create(call(vcs, "getFile"), call(vcs, "getRevisionNumber"));
            if (o == null || !plastic(o.second)) return null;
            Class<?> c = Class.forName(PLASTIC + "changes.PlasticBinaryContentRevision", true, o.second.getClass().getClassLoader());
            for (Constructor<?> k : c.getConstructors()) {
                if (k.getParameterCount() == 4) return (byte[]) call(k.newInstance(project, o.first, o.first, o.second), "getBinaryContent");
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warn("no bytes from Unity Version Control for " + path, e);
        }
        return null;
    }

    private static boolean plastic(Object number) {
        return number != null && number.getClass().getName().equals(PLASTIC + "PlasticVcsRevisionNumber");
    }

    /** Revision contents live in light files that remember where they came from. */
    private static String original(VirtualFile f) {
        if (f == null) return null;
        if (f.isInLocalFileSystem()) return f.getPath();
        String p = SyntheticPsiFileSupport.getOriginalFilePath(f);
        if (p != null) return p;
        String url = SyntheticPsiFileSupport.getOriginalFileUrl(f);
        if (url != null) return VirtualFileManager.extractPath(url);
        return f instanceof LightVirtualFile l && l.getOriginalFile() != null && l.getOriginalFile().isInLocalFileSystem() ? l.getOriginalFile().getPath() : null;
    }

    /** The asset, converted if it was saved as binary; its file is null when this side is empty. */
    Read read(Project project, Repo repo, GitBatch git, VcsHistory history, Lines shared) throws IOException, Unreadable {
        if (empty) return new Read(null, false);
        String shown = document == null ? null : ReadAction.compute(document::getText);
        if (shown != null && (shown.isBlank() || isText(shown))) return new Read(UnityFile.parse(shown, shared), false);
        // Rider takes every .unity file for text, so the document of a binary one is garbage.
        byte[] b = bytes(project, repo, git, history);
        if (b != null && BinaryAsset.is(b)) {
            try {
                return new Read(UnityFile.parse(b, shared), true);
            } catch (BinaryAsset.Unreadable e) {
                throw new Unreadable("Bu binary dosya okunamıyor", e.noTypes
                        ? "Dosyada alan adları yok. Unity Editor’ün kaydettiği dosyalarda bulunur, oyun build’inden çıkanlarda bulunmaz."
                        : "Dosya bozuk ya da tanınmayan bir Unity biçiminde (" + e.getMessage() + ").");
            }
        }
        if (b != null && GitBatch.lfsId(b) != null) {
            throw new Unreadable("Dosyanın kendisi bu bilgisayarda yok", "Git LFS’te duruyor. “git lfs pull” ile indirince burada açılır.");
        }
        if (b != null) {
            String s = new String(b, StandardCharsets.UTF_8);
            if (s.isBlank() || isText(s)) return new Read(UnityFile.parse(s, shared), true);
        } else if (shown != null) {
            throw new Unreadable("Bu sürümün baytlarına ulaşılamadı", "Dosya binary görünüyor ama sürüm kontrol eklentisi onu yalnızca metin olarak veriyor; metne çevrilince içeriği bozuluyor.");
        }
        throw new Unreadable("Bu dosyada Unity kaydı bulunamadı", "Dosya bozuk olabilir. Binary bir sahne metin sanılıp kaydedilirse de böyle olur.");
    }

    private static boolean isText(String s) {
        return s.contains("--- !u!");
    }

    private byte[] bytes(Project project, Repo repo, GitBatch git, VcsHistory history) throws IOException {
        if (local) return Files.readAllBytes(Path.of(path));
        if (git != null && path != null && !revision.isEmpty()) {
            Path p = Path.of(path).toAbsolutePath().normalize();
            byte[] b = p.startsWith(repo.root) ? git.content(revision + ":" + repo.root.relativize(p).toString().replace('\\', '/')) : null;
            if (b != null) return b;
        }
        byte[] b = vcsBytes(project);
        if (b == null && origin == null && vcs == null) b = history.bytes(path, title);
        // A light file holding text would only give the damaged text back as bytes.
        return b != null || file == null || file instanceof LightVirtualFile && !file.getFileType().isBinary() ? b : file.contentsToByteArray();
    }
}
