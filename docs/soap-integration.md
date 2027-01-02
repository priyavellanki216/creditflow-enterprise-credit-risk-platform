# Credit checks with Spring Web Services

A loan officer or administrator can request an advisory signal from a **local synthetic provider**. This demonstration never contacts a credit bureau. CLEAR and REFER are fictional signals. They have no effect on loan approvals. There is no provider authentication or production deployment.

## Architecture

```mermaid
sequenceDiagram
    participant O as Officer
    participant A as CreditFlow API
    participant C as CreditProviderClient
    participant P as Mock provider
    O->>A: POST /api/credit-checks with JWT
    A->>A: Verify role and validate JSON
    A->>C: CreditCheckRequest
    C->>P: SOAP 1.1 CheckCredit
    P->>P: Validate XSD and simulate signal
    alt Valid reply
        P-->>C: CheckCreditResponse
        C->>C: Validate XSD and echoed fields
        C-->>A: CreditCheckResponse
        A-->>O: 200 JSON
    else Fault, invalid reply or timeout
        C-->>A: ProviderFailure
        A-->>O: Safe error code and correlation ID
    end
```

The API uses the existing Spring Security chain in api or all mode. The client sends a DOM payload with Spring-WS WebServiceTemplate and SOAPAction. A dedicated transport disables redirects. No JWT, internal service key or provider URL comes from the JSON body. The simulator runs in its own JVM on IPv4 loopback. The API JVM does not register a SOAP servlet.

Unlike the [profile import](profile-import.md), this read-only check returns no editable loan profile. It does not require a stored application. No decision engine, event, database migration, issue record or loan transaction participates in this call. Account validation still uses the existing user database. There is no implicit retry or fallback approval.

## Contract and mapping

- [WSDL 1.1](../src/main/resources/credit-provider/credit.wsdl) uses SOAP 1.1 document/literal binding, CreditPort and CheckCredit.
- [Shared XML schema](../src/main/resources/credit-provider/creditSchema.xsd) defines the sequence and permitted values. Both Maven builds package it from the same source path.
- At runtime retrieve http://127.0.0.1:9095/ws/credit.wsdl and the relative import http://127.0.0.1:9095/ws/creditSchema.xsd. Send SOAP requests to /ws, not the WSDL URL.
- The synthetic provider validates both payloads. CreditFlow validates the response namespace, root, schema and both echoed values. Amounts are compared numerically using BigDecimal.

| REST field | XML field | Rule |
|---|---|---|
| applicationReference | ApplicationReference | DEMO- plus exactly four ASCII digits |
| requestedAmount | RequestedAmount | 0.01 to 9999999999.99, up to two decimal places in synthetic units |
| signal | Signal | Output only. CLEAR up to and including 25000, REFER above 25000 |

DEMO-9999 simulates a SOAP Server fault regardless of the valid amount.

## Local setup

Use Java 21, Maven and Python 3. Use the repository root as the working directory. These commands use a POSIX shell. The mock provider needs no database. The example uses native JVMs because container loopback is isolated.

1. Build both JARs. Root tests use Testcontainers by default and need Docker. For native PostgreSQL tests see the test instructions below.

```sh
mvn -B -ntp -f mock-provider/pom.xml clean verify
mvn -B -ntp clean verify
java -jar mock-provider/target/mock-provider-1.0.0.jar
```

2. In a second terminal, use a disposable local PostgreSQL database and Redis. If you already have isolated services, use their DB_URL, DB_USER, DB_PASSWORD and REDIS_HOST. Otherwise the following optional setup requires Docker, OpenSSL and free ports 55432 and 6379. Containers use temporary storage.

```sh
export DB_PASSWORD="$(openssl rand -hex 24)" DB_USER=credit
export DB_URL=jdbc:postgresql://127.0.0.1:55432/credit REDIS_HOST=127.0.0.1
docker run --rm -d --name cf-soap-db -p 127.0.0.1:55432:5432 \
  -e POSTGRES_USER=credit -e POSTGRES_DB=credit -e POSTGRES_PASSWORD="$DB_PASSWORD" postgres:17.5
docker run --rm -d --name cf-soap-redis -p 127.0.0.1:6379:6379 redis:7.4.3-alpine
docker exec cf-soap-db pg_isready -U credit
```

Wait until PostgreSQL reports accepting connections. Start CreditFlow in that terminal. Flyway runs on startup.

```sh
export JWT_SECRET="$(openssl rand -hex 32)" INTERNAL_KEY="$(openssl rand -hex 32)"
export SERVICE=all CREDIT_PROVIDER_URL=http://127.0.0.1:9095/ws
export CREDIT_CONNECT_TIMEOUT=1s CREDIT_READ_TIMEOUT=3s
java -jar target/creditflow-1.0.0.jar --server.address=127.0.0.1 --server.port=8080
```

3. In a third terminal, run the smoke test. It registers one temporary synthetic officer, checks HTTP 400, a sanitized SOAP fault and both signals. It creates no loans.

```sh
curl -fsS http://127.0.0.1:9095/ws/credit.wsdl
curl -fsS http://127.0.0.1:8080/actuator/health
PORT=8080 python3 scripts/soap_smoke.py
```

Stop both Java processes with Ctrl+C. If you started the two disposable containers above, remove them with `docker stop cf-soap-db cf-soap-redis`. Their data will be discarded.

### Configuration

| API environment variable | Default | Behavior |
|---|---|---|
| CREDIT_PROVIDER_URL | blank | Disabled. Only http://127.0.0.1:PORT/ws is accepted. No query, fragment or credentials. |
| CREDIT_CONNECT_TIMEOUT | 1s | TCP connection timeout, 1ms to 30s |
| CREDIT_READ_TIMEOUT | 3s | Socket read timeout, 1ms to 30s |

These are per-operation timeouts. To change the simulator port use its --server.port flag and change the client URL too. Use environment variables in native shells. The standard Compose stack does not enable this optional simulator.

## REST example

Use a token from the existing POST /auth/login flow for a synthetic LOAN_OFFICER or ADMIN. See [API guide](api.md).

```sh
curl -i http://127.0.0.1:8080/api/credit-checks \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"applicationReference":"DEMO-0001","requestedAmount":24000.00}'
```

Expected HTTP 200 body with Cache-Control set to no-store.

```json
{"applicationReference":"DEMO-0001","requestedAmount":24000.00,"signal":"CLEAR"}
```

## SOAP example

```sh
curl -i http://127.0.0.1:9095/ws -H 'Content-Type: text/xml; charset=utf-8' \
  -H 'SOAPAction: "urn:creditflow:provider:v1/CheckCredit"' --data-binary @- <<'XML'
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" xmlns:c="urn:creditflow:provider:v1">
  <s:Body>
    <c:CheckCreditRequest>
      <c:ApplicationReference>DEMO-0001</c:ApplicationReference>
      <c:RequestedAmount>24000.00</c:RequestedAmount>
    </c:CheckCreditRequest>
  </s:Body>
</s:Envelope>
XML
```

Equivalent SOAP response, ignoring prefix and whitespace differences.

```xml
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" xmlns:c="urn:creditflow:provider:v1">
  <s:Body>
    <c:CheckCreditResponse>
      <c:ApplicationReference>DEMO-0001</c:ApplicationReference>
      <c:RequestedAmount>24000.00</c:RequestedAmount>
      <c:Signal>CLEAR</c:Signal>
    </c:CheckCreditResponse>
  </s:Body>
</s:Envelope>
```

Example SOAP 1.1 failure returned with HTTP 500 by the simulator.

```xml
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
  <s:Body><s:Fault><faultcode>s:Server</faultcode><faultstring>Simulated provider unavailable</faultstring></s:Fault></s:Body>
</s:Envelope>
```

## Troubleshooting

| REST status | Code or cause | Action |
|---|---|---|
| 400 | INVALID_CREDIT_REQUEST | Correct the JSON, reference or amount before retrying. |
| 401 / 403 | Existing authentication or role check | Verify token, role and API service mode. |
| 502 | PROVIDER_FAULT | Use a reference other than DEMO-9999 to recover. |
| 502 | INVALID_PROVIDER_RESPONSE | Check schema, namespace and echoed reference and amount. |
| 502 | PROVIDER_UNAVAILABLE | Check the local port and simulator process. |
| 503 | PROVIDER_DISABLED | Configure the URL on the API and restart it. |
| 504 | PROVIDER_TIMEOUT | Check the simulator and the configured timeouts. |

Example REST fault body. Use the actual correlationId, which also appears in X-Correlation-Id, to locate the structured log entry. Never log JWTs, raw SOAP bodies or exception messages in request handlers.

```json
{"code":"PROVIDER_FAULT","correlationId":"00000000-0000-0000-0000-000000000001"}
```

## Tests

```sh
mvn -B -ntp -Dtest=CreditChecksTest,CreditProviderClientTest test
mvn -B -ntp -f mock-provider/pom.xml verify
mvn -B -ntp clean verify
```

The focused tests use Mockito, MockMvc and loopback HTTP fixtures, including malformed XML, wrong reference or amount, invalid signals, schema violations, a delayed reply and SOAP faults. MockProviderTest starts an embedded server on a random port. FlowTest checks permissions and confirms a queued loan can still reach a decision when the check is disabled.

For native PostgreSQL instead of Testcontainers set TEST_DB_URL to a dedicated empty database named tests and set DB_USER and DB_PASSWORD before the root verify command. **FlowTest truncates test tables. Never use a shared database.** Unset TEST_DB_URL for normal runs. Test reports are in target/surefire-reports and mock-provider/target/surefire-reports.
