package com.byteplugins.unitydiff.core.git;

import com.byteplugins.unitydiff.core.BinaryAsset;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** One long-lived {@code git cat-file --batch}; reading a blob costs a pipe round trip instead of a process. */
public final class GitBatch implements AutoCloseable {
    private final Path repo;
    private Path lfs;
    private final Process process;
    private final OutputStream in;
    private final InputStream out;

    public GitBatch(Path repo) throws IOException {
        this.repo = repo;
        process = new ProcessBuilder("git", "-C", repo.toString(), "cat-file", "--batch")
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        in = new BufferedOutputStream(process.getOutputStream());
        out = new BufferedInputStream(process.getInputStream(), 1 << 16);
    }

    /** Whether the repository holds this object. */
    public synchronized boolean has(String spec) throws IOException {
        if (spec.indexOf('\n') >= 0) return false;
        String h = ask(spec);
        if (h.endsWith(" missing") || h.endsWith(" ambiguous")) return false;
        out.skipNBytes(Long.parseLong(h.substring(h.lastIndexOf(' ') + 1)) + 1);
        return true;
    }

    private String ask(String spec) throws IOException {
        in.write((spec + "\n").getBytes(StandardCharsets.UTF_8));
        in.flush();
        StringBuilder head = new StringBuilder();
        for (int c; (c = out.read()) != '\n'; ) {
            if (c < 0) throw new IOException("git cat-file ended");
            head.append((char) c);
        }
        return head.toString();
    }

    /** The blob named by an object id or {@code rev:path}; null when it does not exist. */
    public synchronized byte[] read(String spec) throws IOException {
        if (spec.indexOf('\n') >= 0) return null;
        String h = ask(spec);
        if (h.endsWith(" missing") || h.endsWith(" ambiguous")) return null;
        int sp = h.lastIndexOf(' ');
        byte[] data = out.readNBytes(Integer.parseInt(h.substring(sp + 1)));
        out.read();
        return h.contains(" blob ") ? data : null;
    }

    /** A blob as text; binary Unity assets are converted. */
    public String text(String spec) throws IOException {
        byte[] b = content(spec);
        return b == null ? null : BinaryAsset.decode(b);
    }

    /** Like {@link #read}, but a Git LFS pointer gives the file it stands for if that has been downloaded. */
    public byte[] content(String spec) throws IOException {
        byte[] b = read(spec);
        String id = b == null ? null : lfsId(b);
        if (id == null) return b;
        if (lfs == null) lfs = repo.resolve(run(repo, "rev-parse", "--git-common-dir").get(0)).resolve("lfs/objects");
        Path f = lfs.resolve(id.substring(0, 2)).resolve(id.substring(2, 4)).resolve(id);
        return Files.isRegularFile(f) ? Files.readAllBytes(f) : b;
    }

    /** The object id in a Git LFS pointer file, or null for anything else. */
    public static String lfsId(byte[] b) {
        if (b.length > 1024) return null;
        String s = new String(b, StandardCharsets.UTF_8);
        int at = s.indexOf("\noid sha256:");
        if (!s.startsWith("version https://git-lfs.github.com/spec/") || at < 0 || s.length() < at + 76) return null;
        String id = s.substring(at + 12, at + 76);
        return id.matches("[0-9a-f]{64}") ? id : null;
    }

    @Override
    public void close() throws IOException {
        in.close();
        process.destroy();
    }

    public static List<String> run(Path repo, String... args) throws IOException {
        List<String> cmd = new ArrayList<>(List.of("git", "-C", repo.toString(), "-c", "core.quotepath=off"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        p.getOutputStream().close();
        String s = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        try {
            if (p.waitFor() != 0) throw new IOException("git " + String.join(" ", args) + " failed with " + p.exitValue());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
        return s.lines().toList();
    }
}
