package littlejlib.jacli;

import module java.base;
import littlejlib.jacli.index.JProject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 0.2.3 changed what an index row means (Lombok members indexed) without bumping {@link JProject#FORMAT}, so
 * every machine that updated kept answering from its old PARTIAL index until a source file changed. Nothing
 * failed; the fix just did not arrive. This test makes the decision explicit: when a file that decides what
 * the index holds changes, it fails until someone records the new hash, and the message asks whether FORMAT
 * must move too.
 */
class IndexFormatGuardTest {

    /** The files whose change can change what a stored row means. */
    static final List<String> FILES = List.of(
            "src/main/java/littlejlib/jacli/core/Extractor.java",
            "src/main/java/littlejlib/jacli/core/Analyzer.java",
            "src/main/java/littlejlib/jacli/core/SymbolKey.java",
            "src/main/java/littlejlib/jacli/proj/Projects.java");

    /** Recorded together: the hash of FILES and the FORMAT that was right for them. */
    static final String HASH = "49da4dc8190e177e";
    static final int FORMAT = 8;

    @Test
    @DisplayName("a change to extraction is a conscious decision about JProject.FORMAT")
    void formatFollowsExtraction() throws Exception {
        var now = hash();
        assertEquals(FORMAT, JProject.FORMAT, "JProject.FORMAT moved: record the hash below with it (HASH = \"" + now + "\")");
        assertEquals(HASH, now, """
                A file that decides what the index holds changed: %s
                If what a stored row MEANS changed (new declarations, different keys, other files indexed),
                bump JProject.FORMAT so every installed jacli rebuilds its indexes, and set FORMAT here to match.
                Either way, record the new hash: HASH = "%s"
                """.formatted(FILES, now));
    }

    static String hash() throws Exception {
        var md = java.security.MessageDigest.getInstance("SHA-256");
        for (var f : FILES) md.update(Files.readString(Path.of(f)).replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(md.digest()).substring(0, 16);
    }
}
