package littlejlib.jacli.journal;

import module java.base;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import littlejlib.jacli.proj.Home;

/**
 * A local, append-only record of how jacli is used and where it falls short, read back by
 * {@code jacli journal} so the tool can be audited every few weeks and improved from evidence.
 * <p>
 * Two files a month under {@code ~/littlejlib/jacli/journal}: {@code calls-YYYY-MM.jsonl}, one line per
 * query, written by the client that printed the answer; and {@code index-YYYY-MM.jsonl}, one line per
 * full index that did not resolve cleanly, written where the javac errors are known. Nothing is ever
 * sent anywhere. {@code JACLI_JOURNAL=off} turns it off.
 * <p>
 * Writing must never cost the caller an answer: every failure here is swallowed.
 */
public final class Journal {

    private Journal() { }

    static final Gson GSON = new Gson();
    /** Past this a month's file keeps only the calls that went wrong. */
    static final long CAP_BYTES = 20L * 1024 * 1024;
    static final int DETAIL_LINES = 6;

    /** Commands that manage jacli itself or run on every prompt; their use says nothing about the queries. */
    static final Set<String> NOT_QUERIES = Set.of("claude", "daemon", "install", "update", "journal", "tutorial",
            "-h", "--help", "-V", "--version", "--full", "--brief");

    public static boolean enabled() {
        return !"off".equalsIgnoreCase(System.getenv("JACLI_JOURNAL"));
    }

    public static boolean wants(List<String> argv) {
        return enabled() && !argv.isEmpty() && !NOT_QUERIES.contains(argv.getFirst());
    }

    public static Path dir() {
        return Home.dir().resolve("journal");
    }

    static Path file(String kind, YearMonth month) {
        return dir().resolve(kind + "-" + month + ".jsonl");
    }

    /** One query: what was asked, how it ended, and the lines that say why when it did not end well. */
    public static void call(List<String> argv, Path cwd, int exit, String stdout, String stderr, long ms, String path) {
        if (!wants(argv)) return;
        try {
            var c = Outcome.classify(exit, stdout, stderr);
            var o = new JsonObject();
            o.addProperty("at", Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
            o.addProperty("v", version());
            o.addProperty("verb", argv.getFirst());
            o.add("args", GSON.toJsonTree(argv.subList(1, argv.size())));
            o.addProperty("cwd", String.valueOf(cwd));
            o.addProperty("exit", exit);
            o.addProperty("ms", ms);
            o.addProperty("path", path);
            o.addProperty("outcome", c.outcome());
            if (c.tier() != null) o.addProperty("tier", c.tier());
            if (c.javacErrors() > 0) o.addProperty("javacErrors", c.javacErrors());
            if (!c.detail().isEmpty()) o.add("detail", GSON.toJsonTree(c.detail()));
            append(file("calls", YearMonth.now()), o, c.outcome().equals(Outcome.OK));
        } catch (RuntimeException e) {
            // never let the journal cost an answer
        }
    }

    /** One full index that did not resolve cleanly, with the javac errors only this side can see. */
    public static void index(Path root, String tier, int files, int javacErrors, int unresolved,
                             String classpathSource, List<String> errorLines, String why) {
        if (!enabled()) return;
        try {
            var o = new JsonObject();
            o.addProperty("at", Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
            o.addProperty("v", version());
            o.addProperty("root", root.toString());
            o.addProperty("tier", tier);
            o.addProperty("files", files);
            o.addProperty("javacErrors", javacErrors);
            o.addProperty("unresolved", unresolved);
            o.addProperty("classpath", classpathSource);
            o.addProperty("why", why);
            o.add("errors", GSON.toJsonTree(errorLines));
            append(file("index", YearMonth.now()), o, false);
        } catch (RuntimeException e) {
            // never let the journal cost an index
        }
    }

    static synchronized void append(Path f, JsonObject o, boolean droppable) {
        try {
            Files.createDirectories(f.getParent());
            if (droppable && Files.exists(f) && Files.size(f) > CAP_BYTES) return;
            Files.writeString(f, GSON.toJson(o) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException e) {
            // a journal that cannot be written is not worth failing over
        }
    }

    static String version() {
        return littlejlib.jacli.release.Version.number();
    }

    /** Every record of one kind from the months that cover the last {@code days} days, oldest first. */
    public static List<JsonObject> read(String kind, int days) {
        var since = Instant.now().minus(Duration.ofDays(days));
        var out = new ArrayList<JsonObject>();
        var month = YearMonth.from(since.atZone(ZoneId.systemDefault()));
        for (var m = month; !m.isAfter(YearMonth.now()); m = m.plusMonths(1)) {
            var f = file(kind, m);
            if (!Files.exists(f)) continue;
            try (var lines = Files.lines(f, StandardCharsets.UTF_8)) {
                lines.forEach(line -> {
                    try {
                        var o = GSON.fromJson(line, JsonObject.class);
                        if (o != null && o.has("at") && !Instant.parse(o.get("at").getAsString()).isBefore(since))
                            out.add(o);
                    } catch (RuntimeException e) {
                        // a torn line from two writers at once; skip it
                    }
                });
            } catch (IOException | UncheckedIOException e) {
                // unreadable month: report what the others hold
            }
        }
        return out;
    }
}
