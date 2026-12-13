package com.throttlelink.bench;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Turns measured benchmark rows into the markdown that goes into BENCHMARKS.md.
 * Deliberately free of JMH types so it can be unit tested with synthetic rows. It only formats numbers it is given.
 */
public final class BenchmarkReport {

    public static final String START_MARKER = "<!-- BENCHMARK-RESULTS:START -->";
    public static final String END_MARKER = "<!-- BENCHMARK-RESULTS:END -->";

    /** One measured benchmark: throughput in ops/s with its 99.9% confidence half-width. */
    public record Row(String algorithm, int keys, int threads, double opsPerSecond, double error) {
    }

    private static final List<String> ALGORITHM_ORDER = List.of(
            "FIXED_WINDOW", "SLIDING_WINDOW_LOG", "SLIDING_WINDOW_COUNTER", "TOKEN_BUCKET");

    private BenchmarkReport() {
    }

    /** One table per key-space size, rows ordered by algorithm, with single- and multi-thread columns side by side. */
    public static String tables(List<Row> rows) {
        List<Integer> keySizes = rows.stream().map(Row::keys).distinct().sorted().toList();
        StringBuilder sb = new StringBuilder();
        for (int keys : keySizes) {
            sb.append(keys == 1
                    ? "**One hot key** (all threads share one key; mostly denials after the first 1000 requests per second)\n\n"
                    : "**" + String.format(Locale.ROOT, "%,d", keys)
                    + " distinct keys** (each key far below its limit; mostly allows)\n\n");
            sb.append("| Algorithm | Single thread (ops/s) | Multi-thread (ops/s) | Threads used |\n");
            sb.append("|---|---:|---:|---:|\n");

            List<Row> forKeys = rows.stream().filter(r -> r.keys() == keys).toList();
            List<String> algorithms = new ArrayList<>(forKeys.stream().map(Row::algorithm).distinct().toList());
            algorithms.sort(Comparator.comparingInt((String a) -> {
                int i = ALGORITHM_ORDER.indexOf(a);
                return i < 0 ? Integer.MAX_VALUE : i;
            }).thenComparing(Comparator.naturalOrder()));

            for (String algorithm : algorithms) {
                Row single = forKeys.stream()
                        .filter(r -> r.algorithm().equals(algorithm) && r.threads() == 1).findFirst().orElse(null);
                Row multi = forKeys.stream()
                        .filter(r -> r.algorithm().equals(algorithm) && r.threads() > 1).findFirst().orElse(null);
                sb.append("| ").append(algorithm).append(" | ")
                        .append(cell(single)).append(" | ")
                        .append(cell(multi)).append(" | ")
                        .append(multi == null ? "n/a" : Integer.toString(multi.threads())).append(" |\n");
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String cell(Row row) {
        if (row == null) {
            return "n/a";
        }
        return String.format(Locale.ROOT, "%,.0f ± %,.0f", row.opsPerSecond(), row.error());
    }

    /** Replaces everything between the START and END markers (markers are kept). */
    public static String replaceSection(String document, String newContent) {
        int start = document.indexOf(START_MARKER);
        int end = document.indexOf(END_MARKER);
        if (start < 0 || end < 0 || end < start) {
            throw new IllegalArgumentException("Document must contain " + START_MARKER + " followed by " + END_MARKER);
        }
        return document.substring(0, start + START_MARKER.length())
                + "\n" + newContent.strip() + "\n"
                + document.substring(end);
    }
}
