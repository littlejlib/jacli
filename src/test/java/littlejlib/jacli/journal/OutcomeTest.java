package littlejlib.jacli.journal;

import module java.base;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** PRP jacli-C: the journal classifies a call from exactly what the caller saw. Texts are real jacli output. */
class OutcomeTest {

    @Test
    @DisplayName("an unknown option is a usage error, keyed by picocli's own line, colour codes stripped")
    void usage() {
        var o = Outcome.classify(2, "", "\u001B[31m\u001B[1mUnknown option: '-a'\u001B[21m\u001B[39m\u001B[0m\nPossible solutions: --all\nUsage: jacli api ...\n");
        assertEquals(Outcome.USAGE, o.outcome());
        assertEquals("Unknown option: '-a'", o.detail().getFirst());
    }

    @Test
    @DisplayName("no symbol matched, on a PARTIAL index, keeps the spec and the tier")
    void noMatch() {
        var out = """
                # no symbol matched 'QualityMetrics#getCoveragePercentage'
                # PARTIAL  31 files, 683 declarations, 9193 references, 240 javac errors, 620 unresolved  classpath=cache:maven-offline
                # 'QualityMetrics#getCoveragePercentage' is NOT DECLARED in this project, but it IS used here - 8 references.
                """;
        var o = Outcome.classify(1, out, "");
        assertEquals(Outcome.NO_MATCH, o.outcome());
        assertEquals("PARTIAL", o.tier());
        assertEquals(240, o.javacErrors());
        assertEquals(2, o.detail().size(), o.detail().toString());
    }

    @Test
    @DisplayName("a good answer from a PARTIAL index is recorded as degraded, a RESOLVED one as ok")
    void degradedAndOk() {
        assertEquals(Outcome.DEGRADED, Outcome.classify(0, "# X\n# 1 declaration  -  PARTIAL  3 files, 11 declarations", "").outcome());
        assertEquals(Outcome.OK, Outcome.classify(0, "# X\n# 1 declaration  -  RESOLVED  3 files, 31 declarations", "").outcome());
    }

    @Test
    @DisplayName("zero references is recorded as empty, so a misleading 'never used' shows up in the audit")
    void empty() {
        var out = """
                # jarrunner.jr.maven.JarSection#sources  -  java.util.List sources
                # declared: C:\\x\\JarSection.java:13
                # 0 references in 0 files  -  RESOLVED  20 files, 297 declarations, 2769 references  classpath=cache:maven-offline
                # no references found. The symbol is declared but never used in this project.
                """;
        var o = Outcome.classify(0, out, "");
        assertEquals(Outcome.EMPTY, o.outcome());
        assertTrue(o.detail().getFirst().contains("JarSection#sources"), o.detail().toString());
    }

    @Test
    @DisplayName("a stack trace is a crash, whatever the exit code")
    void crash() {
        var o = Outcome.classify(1, "", "java.lang.IllegalStateException: boom\n\tat littlejlib.jacli.X.y(X.java:1)\n");
        assertEquals(Outcome.CRASH, o.outcome());
        assertTrue(o.detail().getFirst().contains("IllegalStateException"));
    }

    @Test
    @DisplayName("the report groups usage errors and shows an example call")
    void report() {
        var calls = new ArrayList<com.google.gson.JsonObject>();
        for (int i = 0; i < 3; i++) {
            var o = new com.google.gson.JsonObject();
            o.addProperty("at", "2026-12-01T05:00:00Z");
            o.addProperty("v", "0.2.5");
            o.addProperty("verb", "api");
            o.add("args", Journal.GSON.toJsonTree(List.of("-a", "JarSection")));
            o.addProperty("outcome", Outcome.USAGE);
            o.add("detail", Journal.GSON.toJsonTree(List.of("Unknown option: '-a'")));
            o.addProperty("path", "daemon");
            calls.add(o);
        }
        var text = JournalCmd.report(calls, List.of(), 30, 15);
        assertTrue(text.contains("3x  Unknown option: '-a'"), text);
        assertTrue(text.contains("e.g. jacli api -a JarSection"), text);
    }
}
