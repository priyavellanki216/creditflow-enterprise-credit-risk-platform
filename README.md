# CreditFlow

Enterprise-style Java Spring Boot and AWS credit risk decisioning platform featuring microservices, explainable risk rules, secure REST APIs, Angular dashboard, PostgreSQL, automated testing and CI/CD.

CreditFlow is an independent portfolio simulation. Use synthetic data only. There is no Equifax affiliation, proprietary integration or validated scoring model. Never use it to make real credit decisions.

**Start here** · [Windows 10 and PowerShell](docs/windows.md) · [Engineering report](BUILD_STATUS.md) · [Latest benchmark data](bench/release)

[REST and SOAP profile import demo](docs/profile-import.md)

[Spring-WS credit checks and WSDL](docs/soap-integration.md)

![Officer overview](docs/release/overview.png)

## Run locally

Install Docker with Compose v2 and OpenSSL. From a new checkout in a POSIX shell, generate local secrets once. Keep .env with the persistent database volume.

```sh
umask 077
if [ ! -e .env ]; then
  for key in JWT_SECRET INTERNAL_KEY DB_PASSWORD; do
    echo "$key=$(openssl rand -hex 32)" >> .env
  done
fi
docker compose up -d --build
docker compose ps
curl --retry 45 --retry-all-errors --retry-delay 3 -fsS http://127.0.0.1:8088/actuator/health
python3 bench/smoke.py
```

Open [the dashboard](http://127.0.0.1:8088) or [Swagger UI](http://127.0.0.1:8088/swagger-ui/index.html). Allow all four Spring processes to finish startup before submitting. Use `docker compose logs --tail=80` to diagnose startup. Stop with `docker compose down`. No AWS account is needed.

### Walk through a review

1. Register an officer with a unique synthetic username and a disposable 12–64 character password. Use no actual customer details.
2. Choose New application. Enter income 5000, monthly debt 950, other obligations 100, principal 24000, term 24 and SALARIED. Submit and watch for the decision. The UI retries up to 15 times at 1.5-second intervals. Use Refresh for a longer wait. Initial policy v1 sends the 41% DTI case to manual review.
3. Sign out. Register separate local accounts named demo_reviewer and demo_admin. Sign out after each. As the local database operator, first verify you created both accounts and then assign their roles.

```sh
docker compose exec postgres psql -U credit -d credit -c "UPDATE users SET role='REVIEWER' WHERE username='demo_reviewer'"
docker compose exec postgres psql -U credit -d credit -c "UPDATE users SET role='ADMIN' WHERE username='demo_admin'"
```

4. Sign in again as demo_reviewer. Open Manual review, choose View, choose a reason, and approve or reject. The application shows both decisions. A rejected case can be revised by its officer. Sign in as demo_admin to publish a new policy. In-flight revisions keep their original policy version.

![Decision detail](docs/release/decision.png)

### Browser verification

The live browser check creates an officer, submits five synthetic cases and verifies all three automated outcomes. On a disposable stack it can also verify a [reviewer approval with preserved history](docs/release/review.png) and [administrator policy publication](docs/release/policy.png). The [verification guide](docs/verification.md) explains how to reproduce both modes.

## Native alternative

For an all-in-one JVM, install Maven 3.9.9 and JDK 21. Prepare local PostgreSQL on 5432 with an empty credit database and a dedicated schema owner. Start an isolated Redis instance on 6379. Export DB_USER, DB_PASSWORD, JWT_SECRET and INTERNAL_KEY. Use two independent random keys of at least 32 bytes. DB_URL defaults to jdbc:postgresql://127.0.0.1:5432/credit. Run `mvn -DskipTests package` to package only, then `java -jar target/creditflow-1.0.0.jar`. The API listens on 8080. For the web tier build with `cd web && npm ci && npm run build`. Serve dist/browser with Nginx, replacing the root and API_HOST template variable in web/default.conf.template with the absolute build path and 127.0.0.1 respectively. Include this server configuration in the http block with MIME types loaded. Bind the native setup to a development machine only.

## Engineering notes

| Area | Selected versions |
|---|---|
| Backend | Java 21, Spring Boot 3.4.5, Security 6.4.5, Spring Data BOM 2024.1.5, Hibernate 6.6.13.Final, springdoc 2.8.8 |
| Data | Flyway 10.20.1, PostgreSQL JDBC 42.7.5, Compose PostgreSQL 17.5 and Redis 7.4.3 |
| UI | Angular 20.3.0, TypeScript 5.9.2, Bootstrap 5.3.6, RxJS 7.8.2, Nginx 1.28 Alpine |
| Verification | JUnit 5.11.4, Mockito 5.14.2, Testcontainers 1.20.6, JaCoCo 0.8.13 |
| Cloud | AWS Java SDK 2.31.54, Terraform 1.11.4, AWS provider 5.98.0 |

- [Architecture, database and six diagrams](docs/architecture.md)
- [API and decision rules](docs/api.md) and [sample data](bench/samples.json)
- [Tests, security checklist and benchmarks](docs/verification.md)
- [AWS deployment guide](docs/deployment.md)
- [Build evidence and limitations](BUILD_STATUS.md)

## Publish the local repository

Run from the extracted repository root after reviewing the source and history. The release already has an origin configured for priyavellanki216. The PowerShell helper checks the active account and repository, creates a public repository if missing, pushes main without force and compares remote and fresh checkout hashes.

```powershell
gh auth login --hostname github.com --git-protocol https --web --scopes workflow
gh auth setup-git
git status
.\scripts\Publish-CreditFlow.ps1 -Verify
```

For the complete release procedure see the [Windows guide](docs/windows.md). The -Verify option starts the full Windows checks in a clean clone after a successful push. See BUILD_STATUS.md for independent local validation and the publication status.

## Repository map

| Path | Purpose |
|---|---|
| src/main/java/dev/credit | Spring entry point, access control, API, risk rules, worker and errors |
| src/main/resources | Configuration and versioned Flyway migration |
| src/test | JUnit, Mockito, PostgreSQL integration tests |
| web | Angular UI, workflow tests, Nginx and native development proxy |
| bench | Smoke and browser checks, datasets, original and repeat benchmark runs |
| infra | Terraform, provider lockfile and AWS resources |
| scripts | PowerShell secret generation and GitHub publication |
| docs | API, architecture, database diagrams, test evidence and operating guides |
| .github/workflows | Maven, Angular, Terraform and Compose verification |
| Root | Maven descriptor, Dockerfiles, Compose definitions, secret template, license and build report |

[MIT license](LICENSE) · [Contributing](CONTRIBUTING.md)
