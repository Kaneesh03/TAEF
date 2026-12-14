# Recovery baseline

## Show a lost payment confirmation

Use PowerShell from the repository root with JAVA_HOME set to a JDK, Node 22+ and PostgreSQL command-line tools. Tested with JDK 25, Node 24 and PostgreSQL 16 on Windows. Set PG_BIN to the PostgreSQL bin directory if it differs from C:/Program Files/PostgreSQL/16/bin. On Linux or macOS use PG_BIN or put the binaries on PATH. Run as a regular user.

```powershell
.\gradlew.bat baselineClasspath
node scripts/recovery-baseline.mjs 1 1 --demo-worker
```

The first command compiles the modules and writes local JVM classpaths. Repeat it after Java or configuration edits. The runner launches two JVMs directly because bootJar currently fails on CopyProcessingSpec.getDirMode with the repository's Gradle and Spring Boot plugin versions.

The runner starts a password-protected temporary PostgreSQL cluster, runs Flyway, starts a single-port simulator and a server on loopback, provisions a test tenant and reserves a resource. It does not require Supabase or payment credentials. Allow time for startup before measuring recovery. The normal exit path stops both services and removes the temporary cluster.

1. Show the new transaction ID and RUNNING status.
2. The simulator records a successful payment and returns HTTP 504. The harness supplies successful order and inventory observations over HTTP and reports the ambiguity.
3. Watch IN_DOUBT. No second charge or manual recovery request is made. This mode starts the worker with a two-second stuck threshold and one-second polling delay for this process only.
4. The runner checks for one worker claim, three observations, COMPLETED and a COMMITTED reservation. It prints the audit's derived evidence summary. Explain that this proves local recovery against simulated participants. No bank, remote fulfilment acknowledgement or customer checkout page is involved.

## Reproduce measurements

```powershell
node scripts/recovery-baseline.mjs 1 1 --worker
node scripts/recovery-baseline.mjs 20 1
node scripts/recovery-baseline.mjs 50 10
```

The worker command enables the existing scheduler with its normal 30-second threshold and five-second interval. The runner observes status every 250 ms for up to 50 seconds. The other commands use explicit API triggers with the worker disabled. They first check three cases outside the timed sample.

| Simulated observations | Expected transaction | Expected reservation |
| --- | --- | --- |
| Payment timed out after commit, three successful observations | COMPLETED | COMMITTED |
| Payment declined and other participants failed | COMPENSATED | RELEASED |
| Successful payment and inventory, failed order | IN_DOUBT | RESERVED |

The decline case intentionally passes a known decline through the ambiguous recovery endpoint to exercise compensation. It is a test fixture. A merchant normally handles a definitive decline directly.

### Initial measurements on 14 December 2026

| Lost-response samples | Concurrent requests per batch | Recovery p50 / p95 | Flow p50 / p95 | Verified flows/s |
| --- | --- | --- | --- | --- |
| 20 | 1 | 39.06 / 48.99 ms | 72.95 / 90.80 ms | 11.84 |
| 50 | 10 | 134.92 / 176.59 ms | 254.43 / 350.33 ms | 30.61 |

Scheduled recovery took 34.58 seconds in one run with default timing. This includes waiting for eligibility and polling. The explicit trigger timings cover the recovery HTTP request only. Flow latency begins at registration and ends at the trigger response, including simulator setup and the ambiguity status check. Throughput also includes the final audit read. Percentiles use nearest rank. These short loopback runs characterize this machine and do not estimate production capacity or payment network latency.

Each successful run writes a timestamped JSON report under build/baseline with measured transaction IDs and timings. A failed assertion terminates the run. The runner reads the reservation and fusion summary through the authenticated audit API. It does not benchmark dashboard rendering or check adaptive accuracy against independent financial records.

### API change after the baseline

Reporting ambiguity on RUNNING or IN_DOUBT returns HTTP 202. The recoveryScheduled field now reflects whether the polling worker is enabled. It expresses eligibility for automatic processing, without guaranteeing a processing time. Other transaction states return HTTP 409 with the actual state. The server default remains manual recovery.
