package com.bytelab.unitydiff;

import com.intellij.codeInsight.daemon.SyntheticPsiFileSupport;
import com.intellij.diff.contents.DiffContent;
import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.contents.EmptyContent;
import com.intellij.diff.contents.FileContent;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.Pair;
import com.intellij.openapi.vcs.FilePath;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.testFramework.LightVirtualFile;

import java.lang.reflect.Method;

/**
 * One side of a diff request. {@code path} is null when the content does not say where it comes from,
 * {@code revision} is empty when it does not say which commit, and {@code document} is null for binary content.
 */
record SceneSide(boolean empty, boolean local, String path, String revision, Document document) {
    private static volatile Key<?> revisionInfo;

    static SceneSide of(DiffContent c) {
        if (c instanceof EmptyContent) return new SceneSide(true, false, null, "", null);
        Document doc = c instanceof DocumentContent dc ? dc.getDocument() : null;
        VirtualFile file = c instanceof FileContent fc ? fc.getFile() : null;
        boolean local = file != null && file.isInLocalFileSystem();
        String path = local ? file.getPath() : null, revision = "";
        Key<?> key = revisionInfo;
        // Looked up lazily: the key exists only once the VCS diff code has been loaded.
        if (key == null) revisionInfo = key = Key.findKeyByName("Merge.RevisionInfo");
        if (key != null && c.getUserData(key) instanceof Pair<?, ?> pair) {
            if (path == null && pair.first instanceof FilePath fp) path = fp.getPath();
            if (pair.second != null) revision = commit(pair.second);
        }
        if (path == null && c instanceof DocumentContent dc) {
            path = original(dc.getHighlightFile());
            if (path == null) path = original(ReadAction.compute(() -> FileDocumentManager.getInstance().getFile(dc.getDocument())));
        }
        return new SceneSide(false, local, path, revision, doc);
    }

    /** By reflection: VcsRevisionNumber sits in a platform module that a plugin does not see unless it depends on it. */
    private static String commit(Object revisionNumber) {
        try {
            Method m = revisionNumber.getClass().getMethod("asString");
            m.setAccessible(true);
            return m.invoke(revisionNumber) instanceof String s ? s : "";
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "";
        }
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

    String text() {
        return empty || document == null ? null : ReadAction.compute(document::getText);
    }
}
