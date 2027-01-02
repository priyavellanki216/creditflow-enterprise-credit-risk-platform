"""Smoke test against a disposable local CreditFlow environment."""
import json
import os
import secrets
import time
import urllib.request
import urllib.error

base = "http://127.0.0.1:" + str(int(os.getenv("PORT", "8088")))
headers = {"Content-Type": "application/json"}


def post(path, data, expected=200):
    req = urllib.request.Request(base + path, json.dumps(data).encode(), headers)
    try:
        response = urllib.request.urlopen(req, timeout=15)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        if response.status != expected:
            raise RuntimeError(f"{path} returned {response.status}")
        return json.loads(response.read() or b"{}")


credentials = dict(username="demo_"+secrets.token_hex(6), password=secrets.token_hex(18))
post("/auth/register", credentials)
headers["Authorization"] = "Bearer " + post("/auth/login", credentials)["token"]
request = dict(reference="DEMO-0001", amount=24000, months=24)
profile = post("/api/imports/profile", request)
assert profile == dict(income=5000, liabilities=950, obligations=100,
                       employment="SALARIED", amount=24000, months=24)
failure = post("/api/imports/profile", dict(request, reference="DEMO-0002"), 502)
assert failure["code"] == "PROVIDER_FAULT"
headers["Idempotency-Key"] = secrets.token_hex(16)
loan = post("/api/loans", profile)
assert loan["id"] == post("/api/loans", profile)["id"]
print("Profile mapped. Duplicate submission returned the same loan ID.")
print("Synthetic SOAP fault recorded under", failure["correlationId"])
for _ in range(45):
    req = urllib.request.Request(base + "/api/loans/" + loan["id"],
                                 headers={"Authorization": headers["Authorization"]})
    with urllib.request.urlopen(req, timeout=10) as response:
        row = json.load(response)
    if row["status"] != "QUEUED":
        break
    time.sleep(1)
assert row["status"] in ("MANUAL_REVIEW", "APPROVED", "REJECTED"), row["status"]
assert len(row["decisions"]) == 1
print("Single completed decision:", row["status"])
