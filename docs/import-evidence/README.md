# Local verification on 2 January 2027

Implementation commit dbe6dd4c367dc9993b17f12b8824ac54ad8e3071, based on 8bdbb69. Unpublished branch. The original release reports describe earlier commits.

- Java 21, Maven offline verify with the Mockito Java agent and a new native PostgreSQL 17 test database via TEST_DB_URL. V1 and V2 applied. The final run passed 36 executions (20 original and 16 new), including 10 parameterized provider rejection cases. See the adjacent Surefire reports. An initial run exposed an absent logging context in the disabled path and a mismatched zero-income test fixture. Both were corrected before the final run.
- Native Spring Boot in all mode, disposable PostgreSQL and Redis, scripts/demo_sources.py and scripts/demo_import.py. The returned profile matched all six fields. Two submissions with a shared key returned one loan ID. Polling returned one MANUAL_REVIEW decision. SQL confirmed one MANUAL_REVIEW loan and one SOAP PROVIDER_FAULT issue. Admin resolution and permissions were exercised separately by MockMvc.
- The combined Compose configuration passed docker compose config -q. Docker runtime, GitHub Actions and cloud deployment were not run for this branch. No new performance or coverage claims. No real provider, personal data or commercial integration.
