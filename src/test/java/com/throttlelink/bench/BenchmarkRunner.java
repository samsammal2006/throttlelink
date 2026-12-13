package com.throttlelink.bench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.openjdk.jmh.results.RunResult;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.RunnerException;
import org.openjdk.jmh.runner.options.Options;
import org.openjdk.jmh.runner.options.OptionsBuilder;
import org.openjdk.jmh.runner.options.TimeValue;

/**
 * Runs {@link RateLimiterBenchmark} and writes the measured results into BENCHMARKS.md between the result markers.
 *
 * <pre>
 *   java -cp ... com.throttlelink.bench.BenchmarkRunner [--quick] [--output BENCHMARKS.md]
 * </pre>
 * Normally started through {@code scripts/run-benchmarks.sh}, which builds the classpath.
 */
public final class BenchmarkRunner {

    private BenchmarkRunner() {
    }

    public static void main(String[] args) throws RunnerException, IOException {
        boolean quick = false;
        Path output = Path.of("BENCHMARKS.md");
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--quick" -> quick = true;
                case "--output" -> output = Path.of(args[++i]);
                default -> throw new IllegalArgumentException("Unknown argument: " + args[i]);
            }
        }

        OptionsBuilder builder = new OptionsBuilder();
        builder.include(RateLimiterBenchmark.class.getSimpleName())
                .forks(1)
                .warmupIterations(quick ? 1 : 3)
                .warmupTime(TimeValue.seconds(quick ? 1 : 2))
                .measurementIterations(quick ? 2 : 5)
                .measurementTime(TimeValue.seconds(quick ? 1 : 2))
                .shouldFailOnError(true);
        Options options = builder;

        Collection<RunResult> results = new Runner(options).run();

        List<BenchmarkReport.Row> rows = new ArrayList<>();
        for (RunResult result : results) {
            int threads = result.getParams().getThreads();
            rows.add(new BenchmarkReport.Row(
                    result.getParams().getParam("algorithm"),
                    Integer.parseInt(result.getParams().getParam("keys")),
                    threads,
                    result.getPrimaryResult().getScore(),
                    result.getPrimaryResult().getScoreError()));
        }

        String section = environment(quick) + "\n\n" + BenchmarkReport.tables(rows);
        String document = Files.readString(output, StandardCharsets.UTF_8);
        Files.writeString(output, BenchmarkReport.replaceSection(document, section), StandardCharsets.UTF_8);
        System.out.println("Wrote results to " + output.toAbsolutePath());
    }

    private static String environment(boolean quick) {
        return "_Measured on " + LocalDate.now() + " &middot; "
                + System.getProperty("java.vm.name") + " " + System.getProperty("java.version") + " &middot; "
                + System.getProperty("os.name") + " " + System.getProperty("os.arch") + " &middot; "
                + Runtime.getRuntime().availableProcessors() + " logical CPUs &middot; "
                + (quick ? "QUICK smoke run (1 warm-up, 2 measurement iterations): numbers are rough" :
                "3 warm-up + 5 measurement iterations of 2s, 1 fork")
                + ". Error is the 99.9% confidence half-width reported by JMH._";
    }
}
