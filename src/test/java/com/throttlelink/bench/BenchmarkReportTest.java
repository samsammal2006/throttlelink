package com.throttlelink.bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tests the markdown rendering only, with obviously synthetic rows. No benchmark is run. */
class BenchmarkReportTest {

    @Test
    @DisplayName("renders one table per key-space size with both thread columns")
    void rendersTables() {
        List<BenchmarkReport.Row> rows = List.of(
                new BenchmarkReport.Row("TOKEN_BUCKET", 1, 1, 1000, 10),
                new BenchmarkReport.Row("TOKEN_BUCKET", 1, 8, 2000, 20),
                new BenchmarkReport.Row("FIXED_WINDOW", 1, 1, 3000, 30),
                new BenchmarkReport.Row("FIXED_WINDOW", 1, 8, 4000, 40),
                new BenchmarkReport.Row("FIXED_WINDOW", 262144, 1, 5000, 50));
        String md = BenchmarkReport.tables(rows);

        assertTrue(md.contains("One hot key"), md);
        assertTrue(md.contains("262,144 distinct keys"), md);
        assertTrue(md.contains("| FIXED_WINDOW | 3,000 ± 30 | 4,000 ± 40 | 8 |"), md);
        assertTrue(md.contains("| TOKEN_BUCKET | 1,000 ± 10 | 2,000 ± 20 | 8 |"), md);
        assertTrue(md.contains("| FIXED_WINDOW | 5,000 ± 50 | n/a | n/a |"), "missing measurements show n/a: " + md);
        assertTrue(md.indexOf("FIXED_WINDOW") < md.indexOf("TOKEN_BUCKET"), "algorithms keep a stable order");
    }

    @Test
    @DisplayName("replaces only the section between the markers")
    void replacesSection() {
        String doc = "before\n" + BenchmarkReport.START_MARKER + "\nold placeholder\n"
                + BenchmarkReport.END_MARKER + "\nafter\n";
        String updated = BenchmarkReport.replaceSection(doc, "new table\n");
        assertEquals("before\n" + BenchmarkReport.START_MARKER + "\nnew table\n"
                + BenchmarkReport.END_MARKER + "\nafter\n", updated);
        // idempotent: running again with the same content changes nothing
        assertEquals(updated, BenchmarkReport.replaceSection(updated, "new table\n"));
    }

    @Test
    @DisplayName("fails loudly when the markers are missing")
    void missingMarkers() {
        assertThrows(IllegalArgumentException.class, () -> BenchmarkReport.replaceSection("no markers here", "x"));
        assertThrows(IllegalArgumentException.class, () -> BenchmarkReport.replaceSection(
                BenchmarkReport.END_MARKER + " " + BenchmarkReport.START_MARKER, "x"));
    }
}
