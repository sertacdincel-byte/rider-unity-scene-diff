package com.byteplugins.unitydiff;

import com.byteplugins.unitydiff.core.Lines;
import com.byteplugins.unitydiff.core.SceneDiff;
import com.byteplugins.unitydiff.core.Source;
import com.byteplugins.unitydiff.core.UnityFile;
import com.byteplugins.unitydiff.core.git.DiskSource;
import com.byteplugins.unitydiff.core.git.GitBatch;
import com.byteplugins.unitydiff.core.git.GitSource;
import com.byteplugins.unitydiff.core.git.GuidIndex;
import com.byteplugins.unitydiff.core.git.WorkingSource;
import com.byteplugins.unitydiff.ui.ScenePanel;
import com.intellij.diff.DiffContentFactory;
import com.intellij.diff.DiffContext;
import com.intellij.diff.FrameDiffTool.DiffViewer;
import com.intellij.diff.FrameDiffTool.ToolbarComponents;
import com.intellij.diff.contents.DiffContent;
import com.intellij.diff.requests.ContentDiffRequest;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.diff.tools.binary.BinaryDiffTool;
import com.intellij.diff.tools.simple.SimpleDiffTool;
import com.intellij.diff.tools.util.side.OnesideTextDiffViewer;
import com.intellij.diff.tools.util.side.TwosideTextDiffViewer;
import com.intellij.diff.util.DiffUserDataKeys;
import com.intellij.diff.util.DiffUserDataKeysEx;
import com.intellij.diff.util.DiffUtil;
import com.intellij.diff.util.Side;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.Pair;
import com.intellij.util.concurrency.AppExecutorUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.Timer;

final class SceneDiffViewer implements DiffViewer, ScenePanel.Host {
    private static final Logger LOG = Logger.getInstance(SceneDiffViewer.class);

    /** Characters of both sides together; the comparison itself has no limit. */
    private static final long TEXT_LIMIT = 40_000_000;

    private record Loaded(SceneDiff.Result result, String revisions, String note) {}

    private final DiffContext context;
    private final ContentDiffRequest request;
    private final List<SceneSide> sides;
    private final VcsHistory history;
    private final Disposable disposable = Disposer.newDisposable("Unity scene diff");
    /** One thread: the comparison reads lazily through a single git pipe. */
    private final ExecutorService worker = AppExecutorUtil.createBoundedApplicationPoolExecutor("Unity scene diff", 1);
    private final JPanel root = new JPanel(new BorderLayout());
    private final ScenePanel panel = new ScenePanel(this);
    private final JPanel textPanel = new JPanel(new BorderLayout());
    private final JLabel convertedNote = new JLabel("Binary dosya, Unity’nin metin biçimine çevrilmiş haliyle gösteriliyor");
    private ContentDiffRequest textRequest;
    private DiffViewer text;
    /** Both sides when at least one was saved as binary, else null. */
    private UnityFile[] converted;
    private boolean textStale;
    private GitBatch git;
    private boolean loaded;
    private int load;
    private volatile boolean disposed;

    SceneDiffViewer(DiffContext context, ContentDiffRequest request, List<SceneSide> sides) {
        this.context = context;
        this.request = request;
        textRequest = request;
        this.sides = sides;
        history = new VcsHistory(context.getProject());
        root.add(panel, BorderLayout.CENTER);
        JButton back = new JButton("← Sahne görünümüne dön");
        back.addActionListener(e -> swap(panel, panel.focus()));
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        bar.add(back);
        convertedNote.setVisible(false);
        bar.add(convertedNote);
        textPanel.add(bar, BorderLayout.NORTH);
    }

    @Override
    public @NotNull ToolbarComponents init() {
        // A working-copy side is the file's live document: follow edits and saves from Unity.
        Timer timer = new Timer(500, e -> reload());
        timer.setRepeats(false);
        Disposer.register(disposable, timer::stop);
        for (SceneSide s : sides) {
            if (s.document() == null) continue;
            s.document().addDocumentListener(new DocumentListener() {
                @Override
                public void documentChanged(@NotNull DocumentEvent event) {
                    timer.restart();
                }
            }, disposable);
        }
        reload();
        return new ToolbarComponents();
    }

    private void reload() {
        if (disposed) return;
        int id = ++load;
        Path file = sides.stream().filter(s -> s.path() != null).findFirst().map(s -> Path.of(s.path())).orElse(null);
        Repo repo = file == null ? null : Repo.of(file);
        Path project = file == null ? null : Repo.project(file);
        if (!loaded) {
            String first = repo != null ? repo.firstTime() ? "git geçmişi" : null : project != null && Repo.firstTime(project) ? "projedeki .meta dosyaları" : null;
            panel.message("Okunuyor…", first == null ? "" : "İlk açılış daha uzun sürer: asset adları için " + first + " bir kez taranıyor.", null, null);
        }
        worker.execute(() -> {
            if (disposed) return;
            try {
                openGit(repo);
                SceneSide.Read a, b;
                try {
                    Lines shared = new Lines();
                    a = sides.get(0).read(context.getProject(), repo, git, history, shared);
                    b = sides.get(1).read(context.getProject(), repo, git, history, shared);
                } catch (SceneSide.Unreadable e) {
                    ui(() -> {
                        if (id == load) unreadable(e.getMessage(), e.why);
                    });
                    return;
                }
                Loaded l = compare(repo, project, a.file(), b.file());
                boolean binary = a.converted() || b.converted();
                ui(() -> {
                    if (id != load) return;
                    loaded = true;
                    if (binary || converted != null) {
                        converted = binary ? new UnityFile[]{a.file(), b.file()} : null;
                        textStale = true;
                    }
                    String p = sides.stream().map(SceneSide::path).filter(x -> x != null).reduce((x, y) -> y).orElse("");
                    panel.show(l.result, p.substring(p.lastIndexOf('/') + 1), l.revisions, l.note);
                });
            } catch (Throwable e) {
                fail(e, id);
            }
        });
    }

    private void openGit(@Nullable Repo repo) {
        if (repo == null || git != null) return;
        try {
            git = new GitBatch(repo.root);
        } catch (IOException e) {
            LOG.warn("git is not usable for " + repo.root, e);
        }
    }

    private static long size(UnityFile[] files) {
        long n = 0;
        for (UnityFile f : files) if (f != null) for (String s : f.lines) n += s.length() + 1;
        return n;
    }

    /** Rider's text viewer gets the converted text of a binary file: rows point at its lines. */
    private ContentDiffRequest convertedRequest() {
        DiffContentFactory f = DiffContentFactory.getInstance();
        DiffContent[] c = new DiffContent[2];
        for (int i = 0; i < 2; i++) c[i] = converted[i] == null ? f.createEmpty() : f.create(context.getProject(), String.join("\n", converted[i].lines) + "\n");
        List<String> titles = request.getContentTitles();
        return new SimpleDiffRequest(request.getTitle(), c[0], c[1], titles.get(0), titles.get(1));
    }

    private Loaded compare(@Nullable Repo repo, @Nullable Path project, UnityFile a, UnityFile b) throws IOException {
        Source[] from = {Source.NONE, Source.NONE};
        String[] name = new String[2];
        String note = "";
        boolean read = false;
        try {
            if (repo != null) {
                GuidIndex index = repo.index();
                if (git == null) throw new IOException("git did not start");
                Source working = null;
                for (int i = 0; i < 2; i++) {
                    SceneSide s = sides.get(i);
                    if (s.empty()) continue;
                    String rev = s.revision();
                    if (!s.local() && !rev.isEmpty() && git.has(rev + "^{commit}")) {
                        from[i] = new GitSource(repo.root, git, index, rev);
                        name[i] = rev.length() > 9 ? rev.substring(0, 9) : rev;
                        continue;
                    }
                    if (working == null) working = new WorkingSource(repo.root, index);
                    from[i] = working;
                    if (!s.local()) note = "Bir tarafın commit’i bilinmiyor, asset adları çalışma kopyasından okundu";
                }
                read = true;
            }
        } catch (IOException e) {
            LOG.warn("git is not usable for " + repo.root, e);
            closeGit();
            from = new Source[]{Source.NONE, Source.NONE};
            name = new String[2];
        }
        if (!read) note = (repo == null ? "" : "git çalıştırılamadı, ") + (disk(project, from) ? "asset adları projenin diskteki halinden okundu" : "asset adları okunamadı");
        for (int i = 0; i < 2; i++) if (name[i] == null) name[i] = sides.get(i).empty() ? "yok" : sides.get(i).local() ? "çalışma kopyası" : i == 0 ? "önceki sürüm" : "sonraki sürüm";
        return new Loaded(SceneDiff.compare(a, b, from[0], from[1]), name[0] + " → " + name[1], note);
    }

    /** Fills in both sources; an older revision gets today's names but none of today's values. */
    private boolean disk(@Nullable Path project, Source[] from) {
        if (project == null) return false;
        try {
            GuidIndex index = Repo.disk(project);
            for (int i = 0; i < 2; i++) from[i] = new DiskSource(project, index, sides.get(i).local());
            return true;
        } catch (IOException e) {
            LOG.warn("no asset names from " + project, e);
            return false;
        }
    }

    private void closeGit() {
        try {
            if (git != null) git.close();
        } catch (IOException ignored) {
            // The process is gone already.
        }
        git = null;
    }

    private void fail(Throwable e, int id) {
        LOG.warn("Unity scene diff failed", e);
        closeGit();
        ui(() -> {
            if (id != load) return;
            loaded = false;
            panel.message("Karşılaştırma yapılamadı", e.toString(), "Metin farkını aç", () -> openText(-1, -1));
        });
    }

    private void unreadable(String title, String why) {
        loaded = false;
        panel.message(title, why, "Rider’ın kendi farkını aç", () -> openText(-1, -1));
    }

    /** The diff can sit in a modal dialog, and these updates touch nothing but the panel. */
    private void ui(Runnable r) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!disposed) r.run();
        }, ModalityState.any());
    }

    @Override
    public void load(Runnable work, Runnable done) {
        int id = load;
        worker.execute(() -> {
            if (disposed) return;
            try {
                work.run();
                ui(done);
            } catch (Throwable e) {
                fail(e, id);
            }
        });
    }

    @Override
    public void openText(int oldLine, int newLine) {
        Side side = newLine >= 0 ? Side.RIGHT : Side.LEFT;
        int line = Math.max(newLine, 0);
        if (side == Side.LEFT) line = Math.max(oldLine, 0);
        if (converted != null && size(converted) > TEXT_LIMIT) {
            panel.notice("Metin hali " + size(converted) / 1_000_000 + " MB, Rider’ın metin görünümü için çok büyük");
            return;
        }
        if (textStale) {
            if (text != null) {
                textPanel.remove(text.getComponent());
                Disposer.dispose(text);
                text = null;
            }
            textRequest = converted == null ? request : convertedRequest();
            convertedNote.setVisible(converted != null);
            textStale = false;
        }
        boolean first = text == null;
        if (first && !createText(oldLine < 0 && newLine < 0 ? null : Pair.create(side, line))) return;
        swap(textPanel, text.getPreferredFocusedComponent());
        Editor editor = text instanceof TwosideTextDiffViewer t && !first ? t.getEditor(side) : text instanceof OnesideTextDiffViewer o ? o.getEditor() : null;
        if (editor == null) return;
        int target = line;
        ui(() -> {
            DiffUtil.moveCaret(editor, target);
            DiffUtil.scrollEditor(editor, target, false);
        });
    }

    /** Rider's own viewer for the same request. A fresh one scrolls by itself once its first comparison is done. */
    private boolean createText(@Nullable Pair<Side, Integer> target) {
        for (var tool : List.of(SimpleDiffTool.INSTANCE, BinaryDiffTool.INSTANCE)) {
            if (!tool.canShow(context, textRequest)) continue;
            Pair<Side, Integer> line = replace(DiffUserDataKeys.SCROLL_TO_LINE, target);
            // Positions left behind by an earlier text viewer would win over the line.
            var change = replace(DiffUserDataKeysEx.SCROLL_TO_CHANGE, null);
            var caret = replace(DiffUserDataKeysEx.EDITORS_CARET_POSITION, null);
            try {
                text = tool.createComponent(context, textRequest);
                text.init();
            } finally {
                textRequest.putUserData(DiffUserDataKeys.SCROLL_TO_LINE, line);
                textRequest.putUserData(DiffUserDataKeysEx.SCROLL_TO_CHANGE, change);
                textRequest.putUserData(DiffUserDataKeysEx.EDITORS_CARET_POSITION, caret);
            }
            textPanel.add(text.getComponent(), BorderLayout.CENTER);
            return true;
        }
        return false;
    }

    private <T> T replace(Key<T> key, @Nullable T value) {
        T old = textRequest.getUserData(key);
        textRequest.putUserData(key, value);
        return old;
    }

    private void swap(JComponent show, @Nullable JComponent focus) {
        root.removeAll();
        root.add(show, BorderLayout.CENTER);
        root.revalidate();
        root.repaint();
        if (focus != null) focus.requestFocusInWindow();
    }

    @Override
    public @NotNull JComponent getComponent() {
        return root;
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return text != null && textPanel.getParent() == root ? text.getPreferredFocusedComponent() : panel.focus();
    }

    @Override
    public void dispose() {
        disposed = true;
        Disposer.dispose(disposable);
        if (text != null) Disposer.dispose(text);
        worker.execute(this::closeGit);
        worker.shutdown();
    }
}
