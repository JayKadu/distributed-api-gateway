#!/usr/bin/env python3
"""Prints a Markdown coverage table from a JaCoCo CSV report (used for the CI job summary)."""
import csv
import sys

path = sys.argv[1] if len(sys.argv) > 1 else "gateway/target/site/jacoco/jacoco.csv"
rows = list(csv.DictReader(open(path)))


def ratio(counter, subset=rows):
    missed = sum(int(r[f"{counter}_MISSED"]) for r in subset)
    covered = sum(int(r[f"{counter}_COVERED"]) for r in subset)
    total = missed + covered
    return (covered / total * 100 if total else 100.0), covered, total


print("## Test coverage (gateway)\n")
print("| Metric | Coverage |")
print("| --- | --- |")
for counter in ("LINE", "BRANCH", "INSTRUCTION"):
    pct, covered, total = ratio(counter)
    print(f"| {counter.title()} | **{pct:.1f}%** ({covered}/{total}) |")

print("\n| Package | Lines |")
print("| --- | --- |")
for package in sorted({r["PACKAGE"] for r in rows}):
    pct, _, _ = ratio("LINE", [r for r in rows if r["PACKAGE"] == package])
    print(f"| `{package}` | {pct:.0f}% |")
