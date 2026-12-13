# Runs the JMH benchmark on THIS machine and writes the measured table into BENCHMARKS.md.
# Windows PowerShell version of run-benchmarks.sh.
#
#   .\scripts\run-benchmarks.ps1            # full run (about 10 minutes)
#   .\scripts\run-benchmarks.ps1 -Quick     # short smoke run (about 1 minute, rough numbers)
#
# Needs: JDK 17+ and Maven on the PATH. If PowerShell blocks the script, run it once with:
#   powershell -ExecutionPolicy Bypass -File .\scripts\run-benchmarks.ps1
param([switch]$Quick)
$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")

Write-Host ">> Compiling and resolving the test classpath (JMH is a test-scoped dependency)..."
mvn -q -B -DskipTests test-compile dependency:build-classpath "-Dmdep.outputFile=target/benchmark.classpath" "-Dmdep.includeScope=test"
if ($LASTEXITCODE -ne 0) { throw "Maven failed" }

$cp = "target/test-classes;target/classes;" + (Get-Content "target/benchmark.classpath" -Raw).Trim()
$extra = @()
if ($Quick) { $extra += "--quick" }

Write-Host ">> Running benchmarks. Close other heavy applications and keep the laptop plugged in."
java -cp $cp com.throttlelink.bench.BenchmarkRunner --output BENCHMARKS.md @extra
if ($LASTEXITCODE -ne 0) { throw "Benchmark run failed" }
Write-Host ">> Done. Results were written to BENCHMARKS.md"
