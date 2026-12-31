export function requestHeaders(
  path: string,
  method: string,
  token: string,
  key: string,
) {
  const headers: Record<string, string> = {
    "Content-Type": "application/json",
  };
  if (token) headers["Authorization"] = "Bearer " + token;
  if (key && path === "/api/loans" && method === "POST")
    headers["Idempotency-Key"] = key;
  return headers;
}

export function shouldRefresh(
  page: string,
  currentId: string | undefined,
  id: string,
  status: string,
  attempts: number,
) {
  return (
    page === "Application details" &&
    currentId === id &&
    status === "QUEUED" &&
    attempts < 15
  );
}

export function queueFilter(page: string, previous: string, filter: string) {
  if (page === "Manual review") return "MANUAL_REVIEW";
  return page === "Applications" && previous === page ? filter : "";
}
