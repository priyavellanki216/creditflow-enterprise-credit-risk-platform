# Verification and reproduction

### Build

Run `mvn -B verify` with JDK 21, Maven 3.9.9 and Docker available for Testcontainers. The suite creates a PostgreSQL 17.5 container by default. Alternatively point TEST_DB_URL at a **disposable database named tests**, with DB_USER and DB_PASSWORD in the environment. The suite migrates the database, truncates accounts and loans with cascade and removes additional policy versions. Never supply a shared database. Redis port 1 deliberately exercises cache fallback. Review target/surefire-reports and target/site/jacoco/index.html. Run `cd web && npm ci && npm test && npm run build` with Node 22.19 or 24.24. Start Compose as described in README and run `python3 bench/smoke.py` to verify the gateway. CI runs these checks and Terraform validation.

### Manual security checklist

- Verify that no credentials appear in Git history, server logs, client storage or handled error responses. Invalid validation payloads should only log status and correlation ID.
- Try registration with an extra role field and signing in with an invalid password. Expect rejection. Attempt malformed, expired and modified bearer tokens.
- As a second officer, verify another officer's ID returns 404. Try policy changes and review actions without appropriate privileges.
- Submit simultaneous duplicate keys with the same and changed amounts. Confirm one event and 409 on conflicting payloads.
- Race manual review against revision. Verify only one action succeeds. Check that SQL metacharacters in filters are literal.
- Verify /internal paths remain inaccessible through Nginx. Test the login burst limit and 32 KB body limit. Restrict registration before any public deployment.
- Review dependency advisories, image vulnerabilities, IAM boundaries, TLS and database backups independently. Rotate secrets and invalidate old tokens before sharing a deployment.

### Benchmark procedure

Use an isolated environment running all mode directly on loopback, without the gateway. Install Python 3.12, psql and redis-cli. Set PGHOST, PGUSER, PGDATABASE and password access for the same database. The local Redis server uses its default port. Run `python3 bench/run.py` from the repository root. This writes measurements beneath bench/local by default (override BENCH_OUT to use another directory) and leaves synthetic data in the database. Use a disposable checkout and database. Run with v1 as the current policy and no competing clients.

The driver registers one officer and submits four deterministic profiles round-robin with unique keys and 12 persistent HTTP clients. It measures wall-clock elapsed time per POST through the response body, excluding authentication. Latencies use nearest rank among successful submissions. Throughput measures accepted submissions per second until the final response. Errors count all requests without a returned ID. Polling PostgreSQL once per second checks final statuses. Drain-inclusive time includes that polling delay. The second run follows the first on warm caches. Each JSON file includes Redis server hit/miss deltas and one EXPLAIN ANALYZE primary key lookup. Those are individual samples. CSV records contain index, status, synthetic ID and milliseconds.

### Original measurements at d931eb7

| Requests | p50 ms | p95 ms | p99 ms | Accepted/s | Error rate | Through drain | Redis hits | Lookup ms |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1,000 | 42.013 | 171.9521 | 469.1885 | 189.51 | 0% | 16.93 s | 999/1,000 | 0.059 |
| 5,000 | 39.6181 | 165.8509 | 326.5116 | 198.49 | 0% | 116.43 s | 5,000/5,000 | 0.088 |

Final counts were 500/250/250 and 2,500/1,250/1,250 for approved, manual review and rejected respectively. Manual review is a completed evaluation awaiting human action. The 5,000 submissions took 25.19 seconds to accept. Async processing continued for approximately 91 more seconds. Worker throughput is a bottleneck.

One local Linux x86_64 sandbox reported AMD EPYC 9V74, 9 visible CPUs and 10,206,448 KiB memory. The JVM used ActiveProcessorCount=3, TieredStopAtLevel=1 and Xmx512m. PostgreSQL 17.12, Redis 8.0.2, Java 21.0.13.1 and the client shared the host with other build work. Runs used the backend at d931eb7, before error handling and formatting changes. Single runs, no confidence intervals. No gateway, TLS, split services, cloud traffic or production data in these measurements.

### Browser check

With a disposable default-policy installation and Playwright for Python installed, run `python -m playwright install chromium` and `python bench/browser.py`. This creates one synthetic user and five applications and saves two screenshots to bench/local/ by default. The captured run used a workspace-specific Chromium executable and a local Nginx process.

### Repeat measurements at 0e606fa

Same combined mode, PostgreSQL, Redis and JVM settings described above. The second run used a new database and its own cache. Another verification build ran concurrently on the host. The newer JWT check reads the current account for every authenticated request. These single samples cannot isolate the effect of that change from machine load. Redis counts are server-wide deltas on the isolated instance. The initial Redis connection needed a reconnect. Single-row SQL timings exclude planning.

| Requests | p50 ms | p95 ms | p99 ms | Accepted/s | HTTP errors | Through drain | Redis hits | Lookup ms |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1,000 | 93.0403 | 346.5172 | 637.7506 | 91.75 | 0 | 26.16 s | 999/1,000 | 0.039 |
| 5,000 | 45.8274 | 156.6945 | 253.9747 | 194.12 | 0 | 95.42 s | 5,000/5,000 | 0.072 |

Each sample had one distinct returned application ID per submission and the matching automatic decision count. Outcomes again split 50% approved, 25% manual review and 25% rejected. The second batch completed HTTP acceptance after 25.76 seconds. Evaluation continued for approximately 69.66 seconds. Recalculated nearest-rank percentiles from both [CSV files](../bench/recheck) matched the stored JSON. These are local simulation results. No cloud performance was measured.

### Reviewer and administrator browser integration

On an isolated installation running the original version 1 policy, set CREDITFLOW_TEST_FIXTURE to compose when running bench/browser.py from the repository root. The test creates a second random account, promotes only that account via the database operator, signs in as reviewer and approves the latest pending loan. It checks that the original manual review remains visible, signs out, promotes that account to administrator and publishes version 2 with minimum income 2,100. This changes the disposable database. Do not enable this option on a persistent installation. For native services the local option uses psql on loopback against database credit with the current PostgreSQL credentials. Without the variable, only the officer workflow runs.

The new worker tests cover an invalid cached policy, a 200 response containing an empty decision object, duplicate delivery and a batch containing both an invalid message and a valid message. SQS and the malformed risk endpoint use test doubles. Live SQS delivery and IAM permissions remain external checks.

### Latest service and benchmark rerun

The release source at c7fb618 was cloned locally using git clone --no-local. The checkout started on main with no build products. Maven compiled the application using its local dependency cache and ran 20 tests with a new PostgreSQL database. The frontend used npm ci, four workflow tests and a production build. A second dedicated database and Redis instance backed the application run. Four separate Java processes on ports 8080 through 8083 served the API, financial profile validation, risk scoring and decision worker. A native Nginx gateway at 8088 served the Angular bundle. All four health endpoints returned UP. PostgreSQL recorded migration V1 and Redis responded to PING.

One HTTP smoke test and five officer submissions produced six automatic decisions. A second synthetic account approved a pending case and confirmed the original decision remained visible. The account was then reassigned to ADMIN, signed in again and published policy version 2. The database recorded one manual decision and both policy versions. All test services were stopped. See the [integration transcript](release/integration.txt) and [screenshots](release).

The performance run used the working checkout's freshly compiled backend in combined mode with a different database and cache. The gateway was excluded. JVM parameters were the same as in the earlier benchmark. Concurrent startup of four services and browser tests shared CPU and disk, which limits comparisons. See [latest results](../BUILD_STATUS.md) and [raw measurements](../bench/release). Recheck each pair of CSV and JSON files from the root with these commands.

~~~sh
python bench/check_results.py bench
python bench/check_results.py bench/recheck
python bench/check_results.py bench/release
~~~

The checker recomputes nearest-rank p50, p95 and p99, throughput and HTTP error rate, checks row indices and unique application IDs across both batches, and compares the final counts. Historical files without a decision count are checked against their recorded status totals.
