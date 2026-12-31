# API guide

Use JSON. Swagger UI is at /swagger-ui/index.html and the schema is at /v3/api-docs. Use a bearer header for /api calls. The browser keeps its JWT in memory. Tokens last 30 minutes. Each request checks the signed role against the current account. A role mismatch or deleted account invalidates access. Sign in again after a role change. This check adds a database lookup. There is no logout denylist.

| Method and path | Access and contract |
|---|---|
| POST /auth/register | Public. username and password. Always creates LOAN_OFFICER |
| POST /auth/login | Same fields. Returns token and role |
| GET /api/loans?status=QUEUED&page=0 | 50 rows per page. Officers see their own, other roles see all |
| POST /api/loans | Officer or admin. Profile plus Idempotency-Key of 8–100 letters, digits, underscores or hyphens. Returns id |
| GET /api/loans/{id} | Same visibility. Includes profile, processing, decisions and activity |
| PUT /api/loans/{id}?revision=1 | Officer owner or admin. Full replacement for rejected or pending manual review only |
| POST /api/{id}/review?revision=1 | Reviewer or admin. outcome APPROVED or REJECTED and reason VERIFIED, UNVERIFIED or EXCEPTION |
| POST /api/{id}/retry | Admin. Requeue a FAILED revision |
| GET /api/policies | All authenticated users. Latest 50, newest first |
| POST /api/policies | Admin. minimum, ceiling, reviewAt and rejectAt. Positive, reviewAt below rejectAt, maximum 100 percent |
| POST /api/export | Admin. Latest 10,000 audit entries to AUDIT_BUCKET under audit/ |
| GET /actuator/health | Public liveness including database. Redis is optional |

All successful operations above return 200. A missing or malformed field generally yields 400. Authentication failures yield 401, denied actions 403, hidden or missing objects 404, duplicate names, stale revisions or conflicting keys 409, gateway throttling 429 and dependency failures 503. Use X-Correlation-Id to investigate server logs.

### Synthetic example

```json
{"income":5000,"liabilities":950,"obligations":100,"employment":"SALARIED","amount":24000,"months":24}
```

All monetary inputs use USD with up to two decimal places. Income and principal are positive. Debt payments and separate obligations are nonnegative. Employment accepts SALARIED, SELF_EMPLOYED and UNEMPLOYED. Term is 1–360 whole months.

Projected DTI equals 100 × (monthly debt + other monthly obligations + principal / months) / monthly income. This simplified principal-only payment omits interest and fees. Compare using exact products before rounding to four decimals. The example yields 41 percent and MANUAL_REVIEW on v1.

| Code | Default trigger |
|---|---|
| LOW_INCOME | Income below 2,000 |
| EXCESS_AMOUNT | Principal over 100,000 |
| DTI_LIMIT | DTI at least 50 percent |
| DTI_BORDERLINE | No rejection trigger and DTI at least 35 percent |
| VERIFY_INCOME_SOURCE | Unemployed with positive declared income |
| WITHIN_POLICY | No issues |

Any rejection trigger wins. Otherwise verification or borderline DTI yields medium risk and manual review. Other cases are low risk. The two internal POST endpoints /internal/profile and /internal/risk require X-Service-Key and bypass the public gateway. Risk accepts a profile and policy object. Manual overrides preserve the original model result.
