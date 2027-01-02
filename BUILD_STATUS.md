# CreditFlow engineering report

**Local integration update** · [REST and SOAP verification](docs/import-evidence/README.md). The publication status below applies to the earlier release.

**Published on GitHub. Local verification passed.** No AWS deployment was attempted.

## Release and publication

The input archive matched all 53 tracked files at 91afaad, with nine commits. All original commits, benchmark CSV and JSON files, test summaries, coverage and screenshots remain available. See [original status](docs/original/BUILD_STATUS.md). The latest release hash is available from git rev-parse HEAD in the extracted repository.

GitHub confirmed [priyavellanki216/creditflow-enterprise-credit-risk-platform](https://github.com/priyavellanki216/creditflow-enterprise-credit-risk-platform) is public and the authenticated owner has write access. Verify the current branch checks on the [Actions page](https://github.com/priyavellanki216/creditflow-enterprise-credit-risk-platform/actions). The [Windows guide](docs/windows.md) includes a guarded PowerShell publisher that checks the owner and existing repositories, verifies remote main and clones it. The publisher was syntax checked only. The -Verify switch launches an isolated verification run in the new clone on a compatible Windows host.

## Changes

- Kept the Java 21/Spring Boot 3.4.5 services, PostgreSQL/Flyway model, Redis cache, Angular dashboard, SQS integration and policy engine. The [architecture guide](docs/architecture.md) includes the database relationships and processing sequence.
- Reject a bearer token when the signed role differs from the account or the account was removed. Isolate exceptions for individual SQS deliveries and leave unsuccessful messages unacknowledged. Added races on create and review and negative tests for policy and idempotency inputs.
- Added bounded automatic refresh for queued decisions and isolated each submission key. Added frontend workflow tests to CI and a local proxy for Angular development.
- Added an empty .env.example, Windows environment generation, a loopback-only data service override, and separate repeat benchmark and browser output locations. Scanned Git history for common key, password, credential URL, JWT and token patterns and inspected tracked paths. No matching secret was identified. Pattern checks cannot detect every possible secret.

- The latest worker validates cached policy structure and ordering, reloads invalid entries from PostgreSQL and rejects incomplete risk responses before persistence. New tests exercise this recovery and confirm that a malformed SQS message does not block acknowledgment of a valid message in the same batch.
- Added a repeatable browser check for a manual approval and policy publication. Added an isolated Windows verification script and a benchmark reconciliation utility.

## Published verification

The public main branch was cloned into a clean directory and the GitHub API, remote ref and local commit were compared. At 254a652 the [hosted run](https://github.com/priyavellanki216/creditflow-enterprise-credit-risk-platform/actions/runs/52979838648) passed Maven with Testcontainers, Angular tests and production build, Terraform validation, Docker Compose startup and the API smoke check. The browser installation then failed because Playwright 1.55 did not support the runner's Ubuntu 26.04 image. The workflow now selects Ubuntu 24.04 and checks Redis and the Flyway history directly. See [Actions](https://github.com/priyavellanki216/creditflow-enterprise-credit-risk-platform/actions) for the current run. The local sandbox restrictions below apply to this development workspace.

## Local verification

| Check | Result |
|---|---|
| Maven verify | Passed on working source and separate local clone. 20 tests per run, 20 passed, none failed, errored or skipped |
| JaCoCo | 336/365 lines overall (92.05%). Loans, Rules and Worker combined 241/257 (93.77%). Worker alone 118/120 (98.33%) |
| Frontend | npm ci, four Node tests against compiled TypeScript, and production build passed. Dev server startup passed in the previous release. No frontend coverage measurement |
| Integration | Flyway V1 on fresh PostgreSQL. Health UP. Nginx API smoke produced one approval. Chromium registration and five applications produced two approvals, two reviews and one rejection. Isolated Redis reported five hits and one miss. See the live integration log for subsequent review and policy actions |
| Docker | Compose configuration checks passed for base and development overlay. Docker build and startup failed at daemon access. No containers started |
| Terraform | Formatting and provider initialization passed. AWS provider startup failed during validate because the Unix socket operation was denied. No plan or apply |
| CI and AWS | See the Actions page for the status of each commit. Live SQS, S3, ECS, RDS, IAM, ALB, CloudWatch and ElastiCache unverified |

[Backend summary](docs/release/backend.txt) · [Coverage](docs/release/jacoco.csv) · [Frontend](docs/release/frontend.txt) · [Integration](docs/release/integration.txt)

The independent checkout was a local git clone --no-local of c7fb618 with a clean main branch. It started without target or node_modules. Maven used a local dependency cache, compiled the sources and ran the tests on a separate, newly initialized PostgreSQL instance via TEST_DB_URL. npm ci installed dependencies from the lockfile. The freshly built jar and Angular output ran with a new database, Redis instance, Nginx and Chromium. The Java and Angular source, application tests and HTTP drivers match this checkout. Later changes cover Windows automation, raw data reconciliation, evidence and documentation. This does not verify GitHub access. The latest live checks exercised the API, profile, risk and decision JVMs separately. The benchmark used a separate combined process. No new Docker-based Testcontainers run was possible.

## Latest local benchmarks

| Submissions | p50 / p95 / p99 ms | Accepted/s | HTTP error rate | Through evaluation |
|---:|---:|---:|---:|---:|
| 1,000 | 66.28 / 192.03 / 333.67 | 146.92 | 0.00% | 29.25 s |
| 5,000 | 43.90 / 128.09 / 196.46 | 220.28 | 0.00% | 91.07 s |

The two batches generated 6,000 unique IDs and 6,000 automatic decisions. Submission latency excludes asynchronous processing. These samples shared CPU and disk with the separate four-service validation. They cannot isolate performance changes. See [methodology](docs/verification.md), [latest measurements](bench/release), [previous repeat](bench/recheck) and [original data](bench). The prior 14-test and 17-test results are historical. Raw evidence remains intact.

## Environment and remaining checks

Cloud workspace only. Existing tools verified included JDK 21.0.13.1, Maven 3.9.9, Git 2.56.1, GitHub CLI 2.46.0, Node 24.24.0, npm 11.21.3, Angular CLI 20.3.0 after npm ci, PostgreSQL 17.12, Redis 8.0.2 and Terraform 1.11.4. Ports 4200, 5432, 6379, 8080–8083 and 8088 were available in the initial check. No Windows installation was performed.

Workspace-local binaries added and version checked included Docker client and engine 26.1.5, Compose 2.26.1, AWS CLI 2.44.11 and PowerShell 7.4.19. Docker has no accessible host socket, and starting dockerd requires privileges unavailable here. No rootless user ID mapping helper was present. Terraform's pinned AWS provider 5.98.0 initialized from cache but could not bind its local IPC socket. Both require a compatible host.

Review the latest hosted checks before deploying. Test the actual AWS queue batch and redrive paths, S3 export, network controls, dependency updates and sustained worker capacity separately. npm reported deprecation warnings for transitive tar and glob dependencies. This project allows open officer registration and uses shared service credentials for local development. It is a synthetic demonstration with illustrative policies only.
