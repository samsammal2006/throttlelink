#!/usr/bin/env bash
# Runs the JMH benchmark on THIS machine and writes the measured table into BENCHMARKS.md.
#
#   scripts/run-benchmarks.sh           # full run (about 10 minutes)
#   scripts/run-benchmarks.sh --quick   # short smoke run (about 1 minute, rough numbers)
#
# Needs: JDK 17+ and Maven on the PATH. On Windows use Git Bash or WSL.
set -euo pipefail

cd "$(dirname "$0")/.."

MODE_ARGS=()
case "${1:-}" in
  "")      ;;
  --quick) MODE_ARGS=(--quick) ;;
  *)       echo "usage: $0 [--quick]" >&2; exit 2 ;;
esac

SEP=":"
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) SEP=";" ;; esac

echo ">> Compiling and resolving the test classpath (JMH is a test-scoped dependency)..."
mvn -q -B -DskipTests test-compile dependency:build-classpath \
    -Dmdep.outputFile=target/benchmark.classpath -Dmdep.includeScope=test

CP="target/test-classes${SEP}target/classes${SEP}$(cat target/benchmark.classpath)"

echo ">> Running benchmarks. Close other heavy applications and keep the machine plugged in."
java -cp "$CP" com.throttlelink.bench.BenchmarkRunner --output BENCHMARKS.md "${MODE_ARGS[@]}"

echo ">> Done. Results were written to BENCHMARKS.md"
