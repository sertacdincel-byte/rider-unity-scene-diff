package com.byteplugins.unitydiff.core;

import com.byteplugins.unitydiff.core.Change.Component;
import com.byteplugins.unitydiff.core.Change.Field;
import com.byteplugins.unitydiff.core.Change.Obj;
import com.byteplugins.unitydiff.core.Change.Raw;
import com.byteplugins.unitydiff.core.Change.Status;
import com.byteplugins.unitydiff.core.git.GitBatch;
import com.byteplugins.unitydiff.core.git.GitSource;
import com.byteplugins.unitydiff.core.git.GuidIndex;
import com.byteplugins.unitydiff.core.git.History;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Headless access to the comparison.
 * <pre>
 * show    &lt;repo&gt; &lt;commit&gt;:&lt;path&gt; [--quiet] [--all]   print the diff of one file against the commit's parent
 * history &lt;repo&gt; [--shard i/n] [git log arguments]     compare every scene and prefab change of a commit range
 * mutate  &lt;repo&gt;                                        change one value at random and require a row that shows it
 * grammar &lt;repo&gt; [git log arguments]                   check that every line of every revision is parsed
 * </pre>
 * The guid index is kept in {@code ~/.cache/unity-diff} unless {@code -Dcache=<dir>} says otherwise.
 */
public final class Cli {
    private static final int WORKERS = 4;

    public static void main(String[] args) throws Exception {
        System.setOut(new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), false, StandardCharsets.UTF_8));
        if (args.length < 2) {
            System.err.println("usage: show|history|mutate|grammar <repo> ...");
            System.exit(2);
        }
        Path repo = Path.of(args[1]);
        List<String> rest = new ArrayList<>(Arrays.asList(args).subList(2, args.length));
        boolean ok = switch (args[0]) {
            case "show" -> show(repo, rest);
            case "history" -> history(repo, rest);
            case "mutate" -> mutate(repo, rest);
            case "grammar" -> grammar(repo, rest);
            default -> throw new IllegalArgumentException(args[0]);
        };
        System.out.flush();
        System.exit(ok ? 0 : 1);
    }

    private static GuidIndex index(Path repo) throws IOException {
        String dir = System.getProperty("cache", Path.of(System.getProperty("user.home"), ".cache", "unity-diff").toString());
        return GuidIndex.load(repo, Path.of(dir));
    }

    // ---- show

    private static boolean show(Path repo, List<String> args) throws IOException {
        boolean quiet = args.remove("--quiet"), all = args.remove("--all");
        int colon = args.get(0).indexOf(':');
        String rev = args.get(0).substring(0, colon), path = args.get(0).substring(colon + 1);
        GuidIndex ix = index(repo);
        try (GitBatch g = new GitBatch(repo)) {
            String x = g.text(rev + "^:" + path), y = g.text(rev + ":" + path);
            if (x != null && !UnityFile.isUnityYaml(x) || y != null && !UnityFile.isUnityYaml(y)) {
                System.out.println("not a readable Unity asset");
                return false;
            }
            print(SceneDiff.compare(x, y, new GitSource(repo, g, ix, rev + "^"), new GitSource(repo, g, ix, rev)), quiet, all);
        }
        return true;
    }

    private static void print(SceneDiff.Result r, boolean quiet, boolean all) {
        Map<Change.Quiet, Integer> folded = new TreeMap<>();
        for (Obj o : r.objects) {
            if (!o.visible() && !quiet) {
                for (Component c : o.components) for (Field f : c.fields()) folded.merge(f.quiet, 1, Integer::sum);
                continue;
            }
            System.out.println(sign(o.status) + " " + (o.path.isEmpty() ? o.kind.toString() : o.path) + (o.source == null ? "" : "  <" + o.source + ">"));
            for (Component c : o.components) {
                boolean open = all || c.status == Status.CHANGED || o.status == Status.CHANGED;
                if (!c.visible() && !quiet) {
                    for (Field f : c.fields()) folded.merge(f.quiet, 1, Integer::sum);
                    continue;
                }
                System.out.println("    " + sign(c.status) + " " + c.type + (c.child.isEmpty() ? "" : "  @ " + c.child) + (c.childUnknown ? "  @ (part of the model)" : ""));
                if (!open) continue;
                String header = null;
                for (Field f : c.fields()) {
                    if (f.quiet != null) {
                        folded.merge(f.quiet, 1, Integer::sum);
                        if (!quiet) continue;
                    }
                    if (f.header != null && !f.header.equals(header)) System.out.println("        [" + (header = f.header) + "]");
                    System.out.println("        " + f.state + (f.quiet == null ? "" : " (" + f.quiet + ")") + "  " + f.label + ": " + f.before + " -> " + f.after
                            + (f.scriptDefault == null ? "" : f.equalsDefault ? "  [script default]" : "  [script default is " + f.scriptDefault + "]")
                            + "  :" + ((f.newStart >= 0 ? f.newStart : f.oldStart) + 1));
                }
            }
        }
        for (Raw w : r.raw) {
            System.out.println("RAW " + w.type() + " " + w.path() + " :" + (w.newLine() + 1));
            w.removed().forEach(l -> System.out.println("    -" + l));
            w.added().forEach(l -> System.out.println("    +" + l));
        }
        System.out.println("folded " + folded + (r.layoutLines > 0 ? ", layout only " + r.layoutLines : "") + (r.reordered ? ", documents reordered" : "") + (r.conflictMarkers ? ", CONFLICT MARKERS" : ""));
    }

    private static String sign(Status s) {
        return s == Status.ADDED ? "+" : s == Status.REMOVED ? "-" : "~";
    }

    // ---- history

    private static final class Tally {
        int files, binary, whole, objects, raw, rawFiles, blank;
        long nanos, slowest;
        String slowestName = "";
        final Map<String, Integer> rows = new TreeMap<>();
        final Map<String, Integer> rawBy = new TreeMap<>();
        final List<String> notes = new ArrayList<>();
        final Map<String, Integer> unproven = new TreeMap<>();
        final Map<String, String> samples = new LinkedHashMap<>();
    }

    private static boolean history(Path repo, List<String> args) throws Exception {
        int shard = 0, shards = 1;
        int at = args.indexOf("--shard");
        if (at >= 0) {
            String[] s = args.get(at + 1).split("/");
            shard = Integer.parseInt(s[0]);
            shards = Integer.parseInt(s[1]);
            args.subList(at, at + 2).clear();
        }
        long t0 = System.nanoTime();
        GuidIndex ix = index(repo);
        List<History.Change> all = History.of(repo, args);
        System.out.printf("index %d guids, %d changes, %.1fs%n", ix.size(), all.size(), (System.nanoTime() - t0) / 1e9);
        // Changes of one commit stay together, so they share what was read of the project.
        Map<String, List<History.Change>> commits = new LinkedHashMap<>();
        for (History.Change c : all) commits.computeIfAbsent(c.commit(), k -> new ArrayList<>()).add(c);
        List<List<History.Change>> mine = new ArrayList<>();
        int n = 0;
        for (List<History.Change> c : commits.values()) if (n++ % shards == shard) mine.add(c);
        Queue<List<History.Change>> queue = new ConcurrentLinkedQueue<>(mine);
        List<Tally> tallies = new ArrayList<>();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < WORKERS; i++) {
            Tally t = new Tally();
            tallies.add(t);
            Thread th = new Thread(null, () -> work(repo, ix, queue, t), "diff-" + i, 64 << 20);
            threads.add(th);
            th.start();
        }
        for (Thread t : threads) t.join();
        Tally sum = new Tally();
        for (Tally t : tallies) {
            sum.files += t.files;
            sum.binary += t.binary;
            sum.whole += t.whole;
            sum.objects += t.objects;
            sum.raw += t.raw;
            sum.rawFiles += t.rawFiles;
            sum.blank += t.blank;
            sum.nanos += t.nanos;
            if (t.slowest > sum.slowest) {
                sum.slowest = t.slowest;
                sum.slowestName = t.slowestName;
            }
            t.rows.forEach((k, v) -> sum.rows.merge(k, v, Integer::sum));
            t.rawBy.forEach((k, v) -> sum.rawBy.merge(k, v, Integer::sum));
            t.unproven.forEach((k, v) -> sum.unproven.merge(k, v, Integer::sum));
            sum.notes.addAll(t.notes);
            t.samples.forEach(sum.samples::putIfAbsent);
        }
        System.out.printf("files %d (binary %d, whole %d), objects %d, avg %.0f ms, slowest %.1f s %s%n", sum.files, sum.binary, sum.whole, sum.objects,
                sum.nanos / 1e6 / Math.max(1, sum.files), sum.slowest / 1e9, sum.slowestName);
        System.out.println("rows " + sum.rows);
        System.out.println("raw lines " + sum.raw + " in " + sum.rawFiles + " files");
        sum.rawBy.entrySet().stream().sorted((p, q) -> q.getValue() - p.getValue()).limit(30)
                .forEach(e -> System.out.println("  " + e.getValue() + "  " + e.getKey() + "   e.g. " + sum.samples.get(e.getKey())));
        System.out.println("script fields gone without proof: " + sum.unproven.size());
        sum.unproven.entrySet().stream().sorted((p, q) -> q.getValue() - p.getValue()).limit(25)
                .forEach(e -> System.out.println("  " + e.getValue() + "  " + e.getKey() + "   e.g. " + sum.samples.get("u " + e.getKey())));
        sum.samples.entrySet().stream().filter(e -> e.getKey().startsWith("p ")).limit(20).forEach(e -> System.out.println("  prefab value unknown: " + e));
        sum.notes.stream().limit(40).forEach(System.out::println);
        System.out.printf("problems %d, total %.1fs%n", sum.notes.size(), (System.nanoTime() - t0) / 1e9);
        return sum.notes.isEmpty();
    }

    private static void work(Path repo, GuidIndex ix, Queue<List<History.Change>> queue, Tally t) {
        try (GitBatch g = new GitBatch(repo)) {
            for (List<History.Change> commit; (commit = queue.poll()) != null; ) {
                Source before = new GitSource(repo, g, ix, commit.get(0).commit() + "^"), after = new GitSource(repo, g, ix, commit.get(0).commit());
                for (History.Change c : commit) {
                    try {
                        one(g, c, before, after, t);
                    } catch (RuntimeException | StackOverflowError e) {
                        StackTraceElement[] s = e.getStackTrace();
                        t.notes.add("CRASH " + c.label() + " " + e + (s.length > 0 ? " at " + s[0] : ""));
                    }
                }
            }
        } catch (IOException e) {
            t.notes.add("GIT " + e);
        }
    }

    private static void one(GitBatch g, History.Change c, Source before, Source after, Tally t) throws IOException {
        String x = c.oldBlob() == null ? null : g.text(c.oldBlob()), y = c.newBlob() == null ? null : g.text(c.newBlob());
        t.files++;
        if (x != null && !UnityFile.isUnityYaml(x) || y != null && !UnityFile.isUnityYaml(y)) {
            t.binary++;
            return;
        }
        long t0 = System.nanoTime();
        SceneDiff.Result r = SceneDiff.compare(x, y, before, after);
        int rows = 0;
        for (Obj o : r.objects) {
            t.rows.merge("object " + o.status, 1, Integer::sum);
            for (Component k : o.components) {
                if (k.status != Status.CHANGED) t.rows.merge("component " + k.status, 1, Integer::sum);
                rows++;
                if (r.wholeFile) continue;
                for (Field f : k.fields()) {
                    rows++;
                    t.rows.merge(f.quiet == null ? f.state.toString() : "~" + f.quiet, 1, Integer::sum);
                    if (f.quiet == null && f.state == Change.State.REMOVED && k.classId == 114 && k.status == Status.CHANGED && !f.path.endsWith("]") && !f.path.contains("/")) {
                        t.unproven.merge(k.type + "." + f.path, 1, Integer::sum);
                        t.samples.putIfAbsent("u " + k.type + "." + f.path, c.label());
                    }
                    if (f.state.toString().startsWith("OVERRIDE") && f.before != null && f.after != null && f.quiet == null && k.status == Status.CHANGED && (f.before.type() == Value.Type.PREFAB || f.after.type() == Value.Type.PREFAB)) {
                        t.rows.merge(k.childUnknown ? "unknown prefab value (model)" : "unknown prefab value", 1, Integer::sum);
                        if (!k.childUnknown) t.samples.putIfAbsent("p " + k.type + "." + f.path.replaceAll("\\d+", "n"), c.label() + " " + o.path);
                    }
                    boolean pair = f.before != null && f.after != null && f.state != Change.State.ORDER;
                    if (pair && f.quiet == null && f.before.text().equals(f.after.text()) && f.before.type() != Value.Type.PREFAB) t.notes.add("LOOKS EQUAL " + c.label() + " " + k.type + " " + f.path + " = " + f.after);
                }
            }
        }
        long dt = System.nanoTime() - t0;
        t.nanos += dt;
        if (dt > t.slowest) {
            t.slowest = dt;
            t.slowestName = c.label();
        }
        t.objects += r.objects.size();
        if (r.wholeFile) t.whole++;
        if (!r.raw.isEmpty()) t.rawFiles++;
        for (Raw w : r.raw) {
            int n = w.removed().size() + w.added().size();
            t.raw += n;
            String s = (w.removed().isEmpty() ? w.added() : w.removed()).get(0).strip();
            String key = (r.conflictMarkers ? "[conflict] " : "") + w.type() + " | " + s.replaceAll(":.*", "");
            t.rawBy.merge(key, n, Integer::sum);
            t.samples.putIfAbsent(key, c.label() + ":" + (w.newLine() + 1));
        }
        String p = strip(x), q = strip(y);
        if (rows == 0 && r.raw.isEmpty() && !r.reordered && r.layoutLines == 0 && !p.equals(q)) t.notes.add("SILENT " + c.label());
    }

    private static String strip(String s) {
        return s == null ? "" : s.replace("\r", "");
    }

    // ---- mutate

    /**
     * Edits one value of a real file and requires the comparison to report exactly that line. Unlike the
     * completeness check this does not trust the claims: it knows the answer beforehand.
     */
    private static boolean mutate(Path repo, List<String> args) throws Exception {
        java.util.Random rnd = new java.util.Random(7);
        List<String> paths = new ArrayList<>();
        for (String p : GitBatch.run(repo, "ls-tree", "-r", "--name-only", "HEAD")) if (p.endsWith(".unity") || p.endsWith(".prefab")) paths.add(p);
        java.util.Collections.shuffle(paths, rnd);
        GuidIndex ix = index(repo);
        int tried = 0, folded = 0, raw = 0;
        List<String> missed = new ArrayList<>();
        java.util.regex.Pattern number = java.util.regex.Pattern.compile("^(.*[:\\s])(-?\\d+(?:\\.\\d+)?)(}?)$");
        try (GitBatch g = new GitBatch(repo)) {
            Source head = new GitSource(repo, g, ix, "HEAD");
            long until = System.nanoTime() + 45_000_000_000L;
            for (String p : paths) {
                if (System.nanoTime() > until) break;
                String s = g.text("HEAD:" + p);
                if (!UnityFile.isUnityYaml(s)) continue;
                String[] lines = Text.lines(s);
                for (int k = 0; k < 6; k++) {
                    int at = rnd.nextInt(lines.length);
                    java.util.regex.Matcher m = number.matcher(lines[at]);
                    if (lines[at].startsWith("---") || lines[at].startsWith("%") || !m.matches()) continue;
                    String keep = lines[at];
                    lines[at] = m.group(1) + (m.group(2).startsWith("-") ? "7" : "") + m.group(2).replace("-", "") + (m.group(2).contains(".") ? "7" : "3") + m.group(3);
                    if (m.group(2).contains(".")) lines[at] = m.group(1) + "9" + m.group(2).replace("-", "") + m.group(3);
                    String t = String.join("\n", lines) + "\n";
                    String was = lines[at];
                    lines[at] = keep;
                    tried++;
                    SceneDiff.Result r = SceneDiff.compare(s, t, head, head);
                    boolean seen = false;
                    Change.Quiet quiet = null;
                    for (Obj o : r.objects) for (Component c : o.components) for (Field f : c.fields()) {
                        if (f.newStart <= at && at < f.newEnd || f.oldStart <= at && at < f.oldEnd) {
                            if (f.quiet == null) seen = true;
                            else quiet = f.quiet;
                        }
                    }
                    if (seen) continue;
                    if (quiet != null) folded++;
                    else if (!r.raw.isEmpty()) raw++;
                    missed.add((quiet != null ? "FOLDED " + quiet + " " : r.raw.isEmpty() ? "MISSED " : "RAW ") + p + ":" + (at + 1) + " " + keep.strip() + " => " + was.strip());
                }
            }
        }
        missed.forEach(System.out::println);
        System.out.printf("edits %d, shown in a row %d, shown as raw lines %d, folded %d, MISSED %d%n", tried, tried - missed.size(), raw, folded, missed.size() - folded - raw);
        return missed.size() == folded + raw;
    }

    // ---- grammar

    private static boolean grammar(Path repo, List<String> log) throws Exception {
        Map<String, String> label = new LinkedHashMap<>();
        for (History.Change c : History.of(repo, log)) {
            if (c.newBlob() != null) label.putIfAbsent(c.newBlob(), c.label());
            if (c.oldBlob() != null) label.putIfAbsent(c.oldBlob(), c.label() + " (old)");
        }
        Queue<String> queue = new ConcurrentLinkedQueue<>(label.keySet());
        Queue<String> report = new ConcurrentLinkedQueue<>();
        long[][] sums = new long[WORKERS][3];
        List<Thread> threads = new ArrayList<>();
        for (int w = 0; w < WORKERS; w++) {
            long[] sum = sums[w];
            Thread t = new Thread(() -> {
                try (GitBatch g = new GitBatch(repo)) {
                    for (String b; (b = queue.poll()) != null; ) {
                        String s = g.text(b);
                        if (!UnityFile.isUnityYaml(s)) {
                            sum[2]++;
                            continue;
                        }
                        UnityFile f = UnityFile.parse(s);
                        sum[0] += f.lines.length;
                        for (UnityFile.Doc d : f.docs.values()) {
                            sum[1]++;
                            BitSet seen = new BitSet();
                            cover(d.body(), seen);
                            for (int l = d.start + 2; l < d.end; l++) {
                                if (!seen.get(l) && !Text.blank(f.lines[l])) report.add("UNPARSED " + label.get(b) + ":" + (l + 1) + " " + f.lines[l]);
                            }
                        }
                    }
                } catch (IOException e) {
                    report.add("GIT " + e);
                }
            });
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) t.join();
        report.stream().limit(40).forEach(System.out::println);
        System.out.printf("revisions %d, not yaml %d, documents %d, lines %d, unparsed %d%n", label.size(), Arrays.stream(sums).mapToLong(s -> s[2]).sum(),
                Arrays.stream(sums).mapToLong(s -> s[1]).sum(), Arrays.stream(sums).mapToLong(s -> s[0]).sum(), report.size());
        return report.isEmpty();
    }

    private static void cover(Node n, BitSet seen) {
        if (n.isScalar() || n.flow) {
            seen.set(n.start, n.end);
            return;
        }
        seen.set(n.start);
        for (Node.Entry e : n.entries) cover(e.value(), seen);
        for (Node i : n.items) cover(i, seen);
    }
}
