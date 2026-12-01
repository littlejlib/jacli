package littlejlib.jacli.journal;

import module java.base;
import com.google.gson.JsonObject;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * The audit view of the journal: what callers tried that jacli refused, what they asked for that did not
 * resolve, what crashed, and which projects index badly and why. Each section is a list of things to
 * fix in jacli or in how it is taught, most frequent first.
 */
@Command(name = "journal", description = "What went wrong in recent jacli calls, for auditing and improving jacli.",
        footer = {
            "",
            "jacli keeps a local journal of its calls and of every index that did not resolve cleanly,",
            "under ~/littlejlib/jacli/journal (calls-YYYY-MM.jsonl, index-YYYY-MM.jsonl). Nothing is sent",
            "anywhere. JACLI_JOURNAL=off turns it off. The files are JSON lines, for anything this summary",
            "does not answer."
        })
public final class JournalCmd implements Callable<Integer> {

    @Option(names = "--days", description = "How far back to look. Default ${DEFAULT-VALUE}.")
    int days = 30;

    @Option(names = { "-l", "--limit" }, description = "Entries per section. Default ${DEFAULT-VALUE}.")
    int limit = 15;

    @Override
    public Integer call() {
        System.out.print(report(Journal.read("calls", days), Journal.read("index", days), days, limit));
        return 0;
    }

    static String report(List<JsonObject> calls, List<JsonObject> index, int days, int limit) {
        var sb = new StringBuilder();
        sb.append("# jacli journal  -  last ").append(days).append(" days, ").append(calls.size())
                .append(" calls  -  ").append(Journal.dir()).append('\n');
        if (calls.isEmpty() && index.isEmpty()) return sb.append("# nothing recorded yet\n").toString();

        var outcomes = count(calls, o -> str(o, "outcome"));
        sb.append("# outcomes: ").append(join(outcomes)).append('\n');
        var byVerb = new TreeMap<String, Map<String, Integer>>();
        for (var o : calls)
            byVerb.computeIfAbsent(str(o, "verb"), k -> new TreeMap<>()).merge(str(o, "outcome"), 1, Integer::sum);
        sb.append("# by verb:\n");
        byVerb.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, Map<String, Integer>> e) ->
                        -e.getValue().values().stream().mapToInt(Integer::intValue).sum()))
                .forEach(e -> sb.append("    ").append(e.getKey()).append("  ").append(join(sorted(e.getValue()))).append('\n'));
        var fallback = calls.stream().filter(o -> str(o, "path").startsWith("fallback")).count();
        if (fallback > 0) sb.append("# ").append(fallback).append(" calls fell back to in-process because the daemon was unavailable\n");

        section(sb, "usage errors - what callers typed that jacli refused (teach it, or accept it)",
                calls, Outcome.USAGE, limit);
        section(sb, "no match - what callers asked for that did not resolve", calls, Outcome.NO_MATCH, limit);
        section(sb, "ambiguous specs", calls, Outcome.AMBIGUOUS, limit);
        section(sb, "empty answers - check each is true: a symbol used only through generated or reflective code reads as unused",
                calls, Outcome.EMPTY, limit);
        section(sb, "crashes", calls, Outcome.CRASH, limit);
        section(sb, "other errors", calls, Outcome.ERROR, limit);

        var degraded = calls.stream().filter(o -> Outcome.DEGRADED.equals(str(o, "outcome"))).toList();
        if (!degraded.isEmpty()) {
            sb.append("\n## answers from a degraded index, by project\n");
            count(degraded, o -> str(o, "cwd")).entrySet().stream().limit(limit)
                    .forEach(e -> sb.append(String.format("  %4dx  %s%n", e.getValue(), e.getKey())));
        }

        if (!index.isEmpty()) {
            sb.append("\n## projects that did not index cleanly (latest index of each)\n");
            var latest = new LinkedHashMap<String, JsonObject>();
            for (var o : index) latest.put(str(o, "root"), o);
            latest.values().stream().limit(limit).forEach(o -> {
                sb.append("  ").append(str(o, "root")).append('\n')
                        .append("      ").append(str(o, "tier")).append("  ").append(num(o, "javacErrors"))
                        .append(" javac errors, ").append(num(o, "files")).append(" files, classpath=")
                        .append(str(o, "classpath")).append("  ").append(str(o, "at")).append("  v").append(str(o, "v")).append('\n');
                if (o.has("errors"))
                    o.getAsJsonArray("errors").asList().stream().limit(5)
                            .forEach(e -> sb.append("        ").append(e.getAsString()).append('\n'));
            });
        }
        return sb.toString();
    }

    static void section(StringBuilder sb, String title, List<JsonObject> calls, String outcome, int limit) {
        var hits = calls.stream().filter(o -> outcome.equals(str(o, "outcome"))).toList();
        if (hits.isEmpty()) return;
        sb.append("\n## ").append(title).append("  (").append(hits.size()).append(")\n");
        var examples = new HashMap<String, JsonObject>();
        var counts = count(hits, o -> {
            var key = o.has("detail") && !o.getAsJsonArray("detail").isEmpty()
                    ? o.getAsJsonArray("detail").get(0).getAsString() : "(no detail)";
            examples.putIfAbsent(key, o);
            return key;
        });
        counts.entrySet().stream().limit(limit).forEach(e -> {
            var ex = examples.get(e.getKey());
            sb.append(String.format("  %4dx  %s%n", e.getValue(), e.getKey()));
            sb.append("         e.g. jacli ").append(str(ex, "verb"));
            if (ex.has("args")) ex.getAsJsonArray("args").forEach(a -> sb.append(' ').append(quote(a.getAsString())));
            sb.append("   (").append(str(ex, "v")).append(", ").append(str(ex, "at")).append(")\n");
        });
    }

    static Map<String, Integer> count(List<JsonObject> list, Function<JsonObject, String> key) {
        var m = new HashMap<String, Integer>();
        for (var o : list) m.merge(key.apply(o), 1, Integer::sum);
        return sorted(m);
    }

    static Map<String, Integer> sorted(Map<String, Integer> m) {
        var out = new LinkedHashMap<String, Integer>();
        m.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }

    static String join(Map<String, Integer> m) {
        return m.entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).collect(Collectors.joining(", "));
    }

    static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    static String num(JsonObject o, String k) {
        return o.has(k) ? o.get(k).getAsString() : "?";
    }

    static String quote(String a) {
        return a.matches("[A-Za-z0-9_.:/\\\\=-]+") ? a : "'" + a + "'";
    }
}
