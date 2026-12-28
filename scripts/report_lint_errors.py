#!/usr/bin/env python3
"""Failure-only CI diagnostics: no source excerpts, raw messages, or private paths."""
import re
from pathlib import Path

REPORT = Path("app/build/intermediates/lint_intermediate_text_report/release/lintReportRelease/lint-results-release.txt")
ERROR = re.compile(r"(?:^|/)(app/src/[A-Za-z0-9_./-]+):(\d{1,7}): Error: (.{0,4096}) \[([A-Za-z0-9_.-]{1,80})\]$")
PERMISSION = re.compile(r"\bandroid\.permission\.[A-Z_0-9]{1,80}\b")


def lint_locations(lines):
    count = 0
    for line in lines:
        if len(line) > 8192:
            continue
        match = ERROR.search(line.strip())
        if not match:
            continue
        path, line_number, message, issue = match.groups()
        if ".." in Path(path).parts:
            continue
        permissions = sorted(set(PERMISSION.findall(message)))[:4]
        yield " ".join([f"{path}:{line_number}", issue, *permissions])
        count += 1
        if count >= 30:
            break


def main():
    if not REPORT.is_file():
        print("Release lint location report unavailable")
        return
    # Known build report, bounded read. No raw source or lint messages sent to CI logs.
    with REPORT.open("r", encoding="utf-8", errors="replace") as report:
        lines = report.read(2 * 1024 * 1024).splitlines()
    print("Release lint error locations (maximum 30):")
    for line in lint_locations(lines):
        print(line)


if __name__ == "__main__":
    main()
