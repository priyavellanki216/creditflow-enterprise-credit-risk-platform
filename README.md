# CreditFlow

Enterprise-style Java Spring Boot and AWS credit risk decisioning platform featuring microservices, explainable risk rules, secure REST APIs, Angular dashboard, PostgreSQL, automated testing and CI/CD.

CreditFlow is an independent portfolio simulation. Use synthetic data only. There is no Equifax affiliation, proprietary integration or validated scoring model. Never use it to make real credit decisions.

![Officer overview](docs/overview.png)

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
2. Choose New application. Enter income 5000, monthly debt 950, other obligations 100, principal 24000, term 24 and SALARIED. Submit and refresh until the decision appears. Initial policy v1 sends the 41% DTI case to manual review.
3. Sign out. Register separate local accounts named demo_reviewer and demo_admin. Sign out after each. As the local database operator, first verify you created both accounts and then assign their roles.

```sh
docker compose exec postgres psql -U credit -d credit -c "UPDATE users SET role='REVIEWER' WHERE username='demo_reviewer'"
docker compose exec postgres psql -U credit -d credit -c "UPDATE users SET role='ADMIN' WHERE username='demo_admin'"
```

4. Sign in again as demo_reviewer. Open Manual review, choose View, choose a reason, and approve or reject. The application shows both decisions. A rejected case can be revised by its officer. Sign in as demo_admin to publish a new policy. In-flight revisions keep their original policy version.

![Decision detail](docs/decision.png)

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

Run from the extracted repository root after reviewing the contents. These commands create a public repository on the GitHub account selected by the CLI. Check the account first.

```sh
gh auth login
gh auth status
git status
gh repo create creditflow-enterprise-credit-risk-platform --public --source=. --remote=origin --push --description "Enterprise-style Java Spring Boot and AWS credit risk decisioning platform featuring microservices, explainable risk rules, secure REST APIs, Angular dashboard, PostgreSQL, automated testing and CI/CD."
```

License: MIT. See [contributing](CONTRIBUTING.md).
