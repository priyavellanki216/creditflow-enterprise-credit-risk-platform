# CreditFlow engineering report

**Local source verified. GitHub publication and fresh remote verification remain blocked.** No AWS deployment was attempted.

## Release and publication

The input archive matched all 53 tracked files at 91afaad, with nine commits. All original commits, benchmark CSV and JSON files, test summaries, coverage and screenshots remain available. See [original status](docs/original/BUILD_STATUS.md). The latest release hash is available from git rev-parse HEAD in the extracted repository.

Configured origin is https://github.com/priyavelli216/creditflow-enterprise-credit-risk-platform.git. Public GitHub API requests for both the owner and repository returned HTTP 404. Those responses do not establish whether an inaccessible repository exists. GitHub CLI has no authenticated account here. The Git transport requested credentials. Without a connected account there is no verified write permission, repository creation, visibility change, push, remote SHA or GitHub clone. The [Windows guide](docs/windows.md) includes a guarded PowerShell publisher that checks the owner and existing repositories, verifies remote main and clones it. It was syntax checked only. Confirm the username before publishing.

## Changes

- Kept the Java 21/Spring Boot 3.4.5 services, PostgreSQL/Flyway model, Redis cache, Angular dashboard, SQS integration and policy engine. The [architecture guide](docs/architecture.md) includes the database relationships and processing sequence.
- Reject a bearer token when the signed role differs from the account or the account was removed. Isolate exceptions for individual SQS deliveries and leave unsuccessful messages unacknowledged. Added races on create and review and negative tests for policy and idempotency inputs.
- Added bounded automatic refresh for queued decisions and isolated each submission key. Added frontend workflow tests to CI and a local proxy for Angular development.
- Added an empty .env.example, Windows environment generation, a loopback-only data service override, and separate repeat benchmark and browser output locations. Scanned Git history for common key, password, credential URL, JWT and token patterns and inspected tracked paths. No matching secret was identified. Pattern checks cannot detect every possible secret.

## New measurements

| Check | Result |
|---|---|
| Maven verify | Passed on working source and separate local clone. 17 tests per run, 17 passed, none failed, errored or skipped |
| JaCoCo | 298/346 lines overall (86.13%). Loans, Rules and Worker combined 203/238 (85.29%). Worker alone 80/101 (79.21%) |
| Frontend | npm ci, four Node tests against compiled TypeScript, production build and local Angular dev server startup passed. No frontend coverage measurement |
| Integration | Flyway V1 on fresh PostgreSQL. Health UP. Nginx API smoke produced one approval. Chromium registration and five applications produced two approvals, two reviews and one rejection. Isolated Redis reported five hits and one miss across smoke and browser checks |
| Docker | Compose configuration checks passed for base and development overlay. Docker build and startup failed at daemon access. No containers started |
| Terraform | Formatting and provider initialization passed. AWS provider startup failed during validate because the Unix socket operation was denied. No plan or apply |
| CI and AWS | Workflow committed, GitHub Actions unexecuted. Live SQS, S3, ECS, RDS, IAM, ALB, CloudWatch and ElastiCache unverified |

[Backend summary](docs/recheck/backend.txt) · [Coverage](docs/recheck/jacoco.csv) · [Frontend](docs/recheck/frontend.txt) · [Integration](docs/recheck/integration.txt)

The independent checkout was a local git clone --no-local of 0e606fa with a clean main branch. It started without target or node_modules. Maven used a local dependency cache, compiled the sources and ran the tests on a separate, newly initialized PostgreSQL instance via TEST_DB_URL. npm ci installed dependencies from the lockfile. The freshly built jar and Angular output ran with a new database, Redis instance, Nginx and Chromium. The checked-in app and test sources are unchanged since that checkout. Follow-up commits add setup, evidence and documentation. This does not verify GitHub access. Four separate JVMs were exercised in the original release. The new live checks used combined mode. No new Docker-based Testcontainers run was possible.

## New local benchmarks

| Submissions | p50 / p95 / p99 ms | Accepted/s | HTTP error rate | Through evaluation |
|---:|---:|---:|---:|---:|
| 1,000 | 93.04 / 346.52 / 637.75 | 91.75 | 0% | 26.16 s |
| 5,000 | 45.83 / 156.69 / 253.97 | 194.12 | 0% | 95.42 s |

All 6,000 IDs were distinct within their batches and all 6,000 automatic decisions were recorded. The first batch was slower than the original. The shared host ran other verification work concurrently. Compare [methodology and historical results](docs/verification.md) with [new evidence](bench/recheck). Submission latency excludes asynchronous decision time.

## Environment and remaining checks

Cloud workspace only. Existing tools verified included JDK 21.0.13.1, Maven 3.9.9, Git 2.56.1, GitHub CLI 2.46.0, Node 24.24.0, npm 11.21.3, Angular CLI 20.3.0 after npm ci, PostgreSQL 17.12, Redis 8.0.2 and Terraform 1.11.4. Ports 4200, 5432, 6379, 8080–8083 and 8088 were available in the initial check. No Windows installation was performed.

Workspace-local binaries added and version checked included Docker client and engine 26.1.5, Compose 2.26.1, AWS CLI 2.44.11 and PowerShell 7.4.19. Docker has no accessible host socket, and starting dockerd requires privileges unavailable here. No rootless user ID mapping helper was present. Terraform's pinned AWS provider 5.98.0 initialized from cache but could not bind its local IPC socket. Both require a compatible host.

Recheck publication, the full Docker stack, Testcontainers, Terraform validation and CI before declaring completion. Test the actual AWS queue batch and redrive paths, S3 export, network controls, browser reviewer and admin actions, dependency updates and sustained worker capacity separately. npm reported deprecation warnings for transitive tar and glob dependencies. This project allows open officer registration and uses shared service credentials for local development. It is a synthetic demonstration with illustrative policies only.
