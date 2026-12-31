const test = require("node:test");
const assert = require("node:assert/strict");
const {
  queueFilter,
  shouldRefresh,
  requestHeaders,
} = require("./.checks/workflow.js");

test("only a new submission carries its retry key", () => {
  const headers = (path, method) =>
    requestHeaders(path, method, "session", "request-id");
  assert.equal(headers("/api/loans", "POST")["Idempotency-Key"], "request-id");
  for (const [path, method] of [
    ["/api/loans", "GET"],
    ["/api/loans/1", "PUT"],
    ["/api/1/review", "POST"],
  ])
    assert.equal(headers(path, method)["Idempotency-Key"], undefined);
});
test("login omits bearer credentials and authenticated calls send them", () => {
  assert.equal(
    requestHeaders("/auth/login", "POST", "", "").Authorization,
    undefined,
  );
  assert.equal(
    requestHeaders("/api/loans", "GET", "session", "").Authorization,
    "Bearer session",
  );
});
test("manual review filter does not leak into other views", () => {
  assert.equal(
    queueFilter("Manual review", "Applications", "FAILED"),
    "MANUAL_REVIEW",
  );
  assert.equal(
    queueFilter("Applications", "Manual review", "MANUAL_REVIEW"),
    "",
  );
  assert.equal(queueFilter("Applications", "Applications", "FAILED"), "FAILED");
});
test("background refresh stops after navigation, a final state or the retry limit", () => {
  const active = (id, status, n, page = "Application details") =>
    shouldRefresh(page, id, "a", status, n);
  assert.ok(active("a", "QUEUED", 14));
  assert.ok(!active("b", "QUEUED", 0));
  assert.ok(!active("a", "QUEUED", 15));
  assert.ok(!active("a", "QUEUED", 1, "Overview"));
  for (const state of ["MANUAL_REVIEW", "APPROVED", "REJECTED", "FAILED"])
    assert.ok(!active("a", state, 1));
});
