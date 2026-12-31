# Engineering completion report

**Local build and verification succeeded. Cloud and container validation remain open.**

## Completed

- Built the Spring Boot API, independent profile and risk HTTP endpoints, transactional queue, asynchronous decision worker, immutable versions, reviewer workflow, role restrictions, JWT sign-in, Redis policy cache and Angular workspace. See README for versions and docs/architecture.md for boundaries.
- Packaged Java 21 with Maven 3.9.9 and built the Angular production bundle with Node 24.24.0. Flyway applied V1 on local PostgreSQL 17.12. Redis 8.0.2 served policy lookups.
- Verified the four JVM layout using local loopback URLs and one smoke submission. The application returned one approval. Used combined mode for load measurements. The smoke and load runs used the pre-hardening jar. The final source passed a fresh Maven package with the updated error handling.
- Used headless Chromium through Nginx to register and sign in, submit five synthetic loans, refresh details and inspect the overview. Captured two approvals, two reviews and one rejection. The first browser check refreshed too early. Repeated refreshes until a decision arrived resolved the timeout. The portable browser script adapts this check for a standard Playwright installation.
- Ran **14 JUnit tests, 14 passed, 0 failed, 0 skipped** including five parameterized cases. MockMvc used real PostgreSQL through TEST_DB_URL. Mockito covered account creation and simulated the SQS client. The worker test exercises duplicate event IDs. See [Surefire summary](docs/test-summary.txt) and [JaCoCo CSV](docs/jacoco.csv).
- JaCoCo 0.8.13 measured **285/330 lines (86.36%)** overall, **201/234 (85.90%)** for Loans, Rules and Worker combined. Rules alone reached 21/22 lines and 24/24 branches. These figures exclude the frontend.
- Completed local 1,000 and 5,000 application benchmarks at 189.51 and 198.49 accepted requests/s respectively. Zero HTTP errors. All applications reached evaluation outcomes. See [method and percentiles](docs/verification.md) and raw files in bench/.
- Added Docker builds, Compose, GitHub Actions verification, Terraform configuration, six diagrams, API guide, synthetic examples and security checklist.

## Failures and fixes

Initial Maven setup failed due to proxy and Java compiler metadata. After provisioning the compiler support and Maven trust store the compiler found a RequestBody import conflict, which was resolved. Mockito inline attachment failed in the sandbox (six test errors). Switching to subclass mocking resolved initialization. The next run had one failed rollback test because the injected failure targeted a Spring proxy field. The corrected test exercises the underlying target, expects a safe 503 and checks for zero persisted loans. The final suite includes two further policy and queue tests.

## Remaining work and constraints

- Docker is absent. Run the documented CI sequence on a Docker-capable host for the Testcontainers branch, image builds and Compose smoke test. GitHub Actions has not run.
- Terraform 1.11.4 initialized the pinned provider and formatting passed. Validation failed when the provider could not open a Unix socket in this sandbox. Run terraform validate and review an environment-specific plan before any deployment.
- No AWS deployment or live SQS, S3, IAM, ALB, RDS or ElastiCache validation. Test IAM denial, delivery redrive, S3 export, network isolation, failover and recovery in a controlled account. Deployment is manual.
- GitHub CLI was signed out. No remote repository was created. README contains publication commands.
- Prioritize concurrent review races, sustained worker throughput, distributed outage tests, expired JWTs, gateway rate limiting, cache poisoning protection and browser automation for administrative workflows. Review dependencies before public use. This simulator has open officer registration, shared database credentials in Compose, no instant JWT revocation and no external identity verification. Do not expose it to consumers or use it to underwrite loans.
