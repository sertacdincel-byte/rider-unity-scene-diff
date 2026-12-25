package com.bytelab.unitydiff.core.git;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** One long-lived {@code git cat-file --batch}; reading a blob costs a pipe round trip instead of a process. */
public final class GitBatch implements AutoCloseable {
    private final Process process;
    private final OutputStream in;
    private final InputStream out;

    public GitBatch(Path repo) throws IOException {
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

    public String text(String spec) throws IOException {
        byte[] b = read(spec);
        return b == null ? null : new String(b, StandardCharsets.UTF_8);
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
