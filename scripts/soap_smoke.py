"""Run against the two local JARs and a disposable database. Python 3 standard library."""
import json
import os
import secrets
import urllib.error
import urllib.request

base = "http://127.0.0.1:" + str(int(os.environ.get("PORT", "8080")))
headers = {"Content-Type": "application/json"}


def post(path, body, expected=200):
    request = urllib.request.Request(base + path, json.dumps(body).encode(), headers)
    try:
        response = urllib.request.urlopen(request, timeout=15)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        if response.status != expected:
            raise RuntimeError(f"{path} returned {response.status}, expected {expected}")
        data = json.load(response)
        if expected >= 400:
            assert set(data) == {"correlationId", "code"}
            assert data["correlationId"] == response.headers["X-Correlation-Id"]
        return data


credentials = dict(username="soap_" + secrets.token_hex(6), password=secrets.token_hex(20))
post("/auth/register", credentials)
headers["Authorization"] = "Bearer " + post("/auth/login", credentials)["token"]
path = "/api/credit-checks"
sample = dict(applicationReference="DEMO-0001", requestedAmount=25000)
assert post(path, dict(sample, requestedAmount=-1), 400)["code"] == "INVALID_CREDIT_REQUEST"
fault = post(path, dict(sample, applicationReference="DEMO-9999"), 502)
assert fault["code"] == "PROVIDER_FAULT"
for amount, signal in [(25000, "CLEAR"), (25000.01, "REFER")]:
    request = dict(sample, requestedAmount=amount)
    assert post(path, request) == dict(request, signal=signal)
print("Passed validation, sanitized SOAP fault, CLEAR and REFER through the REST API.")
