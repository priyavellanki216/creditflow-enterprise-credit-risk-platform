# Preview a synthetic credit profile

This optional API combines two independent wire formats before an officer submits a loan. The provider contracts are fictional. No credit bureau or commercial account is involved.

## Run the example

From the repository root, generate the local secrets as described in the README. Use a disposable database. The demo creates an officer, a loan and one unresolved support issue. With Docker Compose v2 and Python 3 installed, run the following commands.

```sh
docker compose -f compose.yaml -f compose.import.yaml up -d --build
curl --retry 40 --retry-delay 3 --retry-all-errors -fsS http://127.0.0.1:8088/actuator/health
python scripts/demo_import.py
docker compose -f compose.yaml -f compose.import.yaml down
```

For a native API, start `python scripts/demo_sources.py` separately and set the following environment variables before launching CreditFlow. Run the smoke script with PORT set to the API port.

| Setting | Native example | Behavior |
|---|---|---|
| INCOME_URL | http://127.0.0.1:9100/income | Base URL without trailing slash |
| DEBT_URL | http://127.0.0.1:9100/debt | SOAP 1.1 endpoint |
| IMPORT_TIMEOUT_MS | 2500 | Per connect and read operation, range 100 to 15000 ms |

Leave both URLs blank to disable preview. A single configured URL prevents startup. Use only trusted synthetic services. HTTP is intended for isolated local tests. No user-supplied URL, internal key, JWT or login credentials are forwarded. Responses are limited to 64 KiB per provider. The demo has no provider authentication and must not be deployed with real data.

## Walk through the mapping

As a loan officer or admin, send this JSON to `POST /api/imports/profile` with a bearer token.

```json
{"reference":"DEMO-0001","amount":24000,"months":24}
```

1. REST GET /income/DEMO-0001 returns monthlyPay as a decimal string and employmentCode. EMP, SELF and NONE map to SALARIED, SELF_EMPLOYED and UNEMPLOYED.
2. SOAP POST /debt uses action `urn:creditflow:demo/GetDebt` and a namespaced GetDebt request. MonthlyDebt and OtherPayments map to monthly liabilities and obligations. All amounts use the same synthetic currency.
3. Both responses must echo the requested reference. Monetary values allow up to two decimal places. The resulting profile must pass the existing loan validation rules.

Expected preview for DEMO-0001 follows.

```json
{"income":5000.00,"liabilities":950,"obligations":100,"employment":"SALARIED","amount":24000,"months":24}
```

The preview is editable input, not authoritative verification. No loan is created until the officer sends the reviewed JSON to POST /api/loans with a new Idempotency-Key. Reuse the same key for a retry of that submission. Under the original demo policy this example enters manual review.

## Support workflow

- HTTP 400 indicates invalid client input. Check the reference format (DEMO- followed by four digits), amount and term.
- HTTP 503 with IMPORT_DISABLED indicates missing configuration. Enable both providers and restart the API.
- HTTP 502 indicates a provider or mapping failure. HTTP 504 indicates a timeout. Match the returned correlationId to X-Correlation-Id and the structured warning. DEMO-0002 deliberately triggers a SOAP fault.
- Admins can inspect GET /api/import-issues, correct the cause, repeat the preview, then POST /api/import-issues/{trace}/resolve. GET /api/import-issues?resolved=true shows resolved rows. Each list returns the newest 100 records. Resolution stores the admin ID and timestamp. It never resubmits a loan.
- The PostgreSQL issue log stores metadata only. This is an internal queue without Jira integration, automated retries or automatic retention. Database outages can prevent issue recording.

## Regression checks

Run `mvn verify` with Docker for Testcontainers or use the existing disposable PostgreSQL test setup. FlowTest exercises the actual HTTP clients against local fixtures, MockMvc authorization and Flyway-backed persistence. ProfileImportTest uses Mockito for isolation, including a simulated timeout.
