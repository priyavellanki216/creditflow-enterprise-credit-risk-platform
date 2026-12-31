"""Check a pair of CreditFlow CSV/JSON results without needing a running stack."""
from pathlib import Path
import argparse
import csv
import json
import math
import uuid


def require(ok, message):
    if not ok:
        raise ValueError(message)


def validate(folder, size):
    summary = json.loads((folder / f"{size}.json").read_text(encoding="utf-8"))
    with (folder / f"{size}.csv").open(newline="", encoding="utf-8") as stream:
        rows = list(csv.DictReader(stream))
    require(len(rows) == summary["n"] == size, "request count mismatch")
    require({int(row["index"]) for row in rows} == set(range(size)), "missing or duplicate index")
    accepted = [row for row in rows if row["http"] == "200" and row["loan"]]
    ids = {uuid.UUID(row["loan"]) for row in accepted}
    require(len(accepted) == len(ids), "reused application ID")
    require(math.isclose(1 - len(ids) / size, summary["error_rate"]), "error rate mismatch")
    require(math.isclose(len(ids) / summary["seconds"], summary["accepted_per_second"]),
            "throughput mismatch")
    times = sorted(float(row["milliseconds"]) for row in accepted)
    require(times and all(math.isfinite(t) and t >= 0 for t in times), "invalid response time")
    for pct in (50, 95, 99):
        measured = times[math.ceil(pct * len(times) / 100) - 1]
        require(measured == summary["ms"][str(pct)], f"p{pct} mismatch")
    counts = {key: int(value) for key, value in
              (line.split("|") for line in summary["states"].splitlines())}
    require(sum(counts.values()) == len(ids), "outcome total mismatch")
    require(set(counts) <= {"APPROVED", "MANUAL_REVIEW", "REJECTED"}, "incomplete evaluation")
    if "automatic_decisions" in summary:
        require(summary["automatic_decisions"] == len(ids), "decision count mismatch")
    require(summary["drain_inclusive_seconds"] >= summary["seconds"], "drain time mismatch")
    print(f"{size} rows verified, {len(ids)} accepted, p95 {summary['ms']['95']} ms")
    return ids


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    args = parser.parse_args()
    first = validate(args.folder, 1000)
    second = validate(args.folder, 5000)
    require(first.isdisjoint(second), "IDs repeated between batches")
