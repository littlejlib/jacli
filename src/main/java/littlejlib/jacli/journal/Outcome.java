package littlejlib.jacli.journal;

import module java.base;

/**
 * How one call ended, read from what the caller actually saw: the exit code and the printed text. Reading
 * the text rather than threading state through every verb keeps this in one place and makes it see
 * exactly what an agent saw, which is the thing being audited.
 *
 * @param outcome one of the constants below
 * @param tier    the index tier from the answer's header line, or null when the answer had none
 * @param detail  the few lines that say why, when the outcome was not OK
 */
public record Outcome(String outcome, String tier, int javacErrors, List<String> detail) {

    public static final String OK = "ok", USAGE = "usage", NO_MATCH = "no-match", AMBIGUOUS = "ambiguous",
            DEGRADED = "degraded", EMPTY = "empty", CRASH = "crash", ERROR = "error";

    static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;]*m");
    static final Pattern HEADER = Pattern.compile("\\b(RESOLVED|PARTIAL|SYNTACTIC|TEXTUAL)\\s+\\d+ files");
    static final Pattern JAVAC = Pattern.compile("(\\d+) javac errors");

    public static Outcome classify(int exit, String stdout, String stderr) {
        var out = plain(stdout);
        var err = plain(stderr);
        var tier = (String) null;
        var m = HEADER.matcher(out);
        if (m.find()) tier = m.group(1);
        var j = JAVAC.matcher(out);
        var javac = j.find() ? Integer.parseInt(j.group(1)) : 0;

        if (err.contains("Exception") && (err.contains("\tat ") || err.contains("\n    at ") || err.contains("\nat ")))
            return new Outcome(CRASH, tier, javac, firstLines(err, l -> l.contains("Exception") || l.contains("Error"), 3));
        if (exit == 2)
            return new Outcome(USAGE, tier, javac, firstLines(err.isBlank() ? out : err,
                    l -> !l.isBlank() && !l.startsWith("Usage:") && !l.startsWith(" "), 2));
        if (exit == 3)
            return new Outcome(AMBIGUOUS, tier, javac, firstLines(out, l -> l.startsWith("# '"), DETAIL));
        if (out.contains("# no symbol matched") || exit == 1 || exit == 5)
            return new Outcome(NO_MATCH, tier, javac,
                    firstLines(out, l -> l.startsWith("# no symbol matched") || l.contains("is NOT DECLARED"), DETAIL));
        if (exit != 0)
            return new Outcome(ERROR, tier, javac, firstLines(err.isBlank() ? out : err, l -> !l.isBlank(), 3));
        if (out.contains("# no references found"))
            return new Outcome(EMPTY, tier, javac, firstLines(out, l -> l.startsWith("# ") && l.contains("  -  "), 1));
        if (tier != null && !tier.equals("RESOLVED"))
            return new Outcome(DEGRADED, tier, javac, List.of());
        return new Outcome(OK, tier, javac, List.of());
    }

    static final int DETAIL = 6;

    static String plain(String s) {
        return s == null ? "" : ANSI.matcher(s).replaceAll("");
    }

    static List<String> firstLines(String text, Predicate<String> keep, int max) {
        return text.lines().map(String::strip).filter(keep).limit(max)
                .map(l -> l.length() > 300 ? l.substring(0, 300) + "..." : l).toList();
    }
}
