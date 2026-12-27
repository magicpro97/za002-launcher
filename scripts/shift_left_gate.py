#!/usr/bin/env python3
"""Conservative PR evidence gate. It checks declared evidence, not its truth."""
from __future__ import annotations

import argparse
import hashlib
import json
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
LABELS = ("Unit", "Build", "Performance", "Driver UX", "Soak")


def runtime_path(path: str) -> bool:
    return (
        path.startswith(("app/src/main/", "autocan-sim/src/main/", "baselineprofile/src/main/", "gradle/"))
        or path.endswith((".gradle.kts", ".gradle", "proguard-rules.pro", "compose-stability.conf"))
        or path in {"gradle.properties", "gradlew", "gradlew.bat"}
    )


def required_checks(paths: list[str]) -> set[str]:
    runtime = [p for p in paths if runtime_path(p)]
    if not runtime:
        return set()
    checks = {"Unit", "Build", "Performance", "Driver UX"}
    # Conservatively require a long soak for process, camera, asset/ML, lifecycle,
    # thermal, data transport, resource or build/dependency changes.
    critical = (
        "/detect/", "/camera/", "/thermal/", "/work/", "/startup/", "/di/",
        "/data/", "/activitycenter/", "/pane/", "/res/drawable", "/assets/",
        "/jni", "/aidl/", "AndroidManifest", "ResourceManager", "Za002App",
        "MainActivity", "Boot", "Receiver", "Service", "AppPane", "CarSignals",
        "Vf3UsbCan", "MediaSession", "MediaWebServer", "QuickLaunchApps",
        "domain/adas/", "domain/camera/", "domain/DrivingState", "domain/gear/",
    )
    if any(
        any(fragment in p for fragment in critical)
        or p.startswith(("gradle/", "autocan-sim/"))
        or p.endswith((".gradle.kts", ".gradle", "proguard-rules.pro"))
        or p in {"gradle.properties", "gradlew", "gradlew.bat"}
        for p in runtime
    ):
        checks.add("Soak")
    return checks


def evidence_errors(body: str, required: set[str]) -> list[str]:
    if not required:
        return []
    # Ignore HTML comments; an unchecked template or hidden example is not evidence.
    body = re.sub(r"<!--.*?-->", "", body, flags=re.S)
    errors = []
    for label in LABELS:
        matches = re.findall(
            rf"^\s*{re.escape(label)}:\s*(PASS|NOT RUN|N/A)\s*\|([^\r\n]*)$",
            body,
            flags=re.M,
        )
        if len(matches) != 1:
            errors.append(f"{label}: exactly one status and evidence line required")
            continue
        status, detail = matches[0]
        if not detail.strip():
            errors.append(f"{label}: actual evidence or rationale required")
        elif label in required and status != "PASS":
            errors.append(f"{label}: HOLD — applicable evidence must PASS")
        elif status == "NOT RUN":
            errors.append(f"{label}: HOLD — record N/A with reason if truly unaffected")
    return errors


def validate_lock(root: pathlib.Path = ROOT) -> list[str]:
    manifest = json.loads((root / "docs/engineering/android-skills.lock.json").read_text())
    errors: list[str] = []
    for skill in manifest["skills"]:
        path = root / ".agents/skills" / skill["name"]
        actual = {
            str(f.relative_to(path)): hashlib.sha256(f.read_bytes()).hexdigest()
            for f in path.rglob("*") if f.is_file()
        }
        if actual != skill["files"]:
            errors.append(f"{skill['name']}: vendored contents differ from the pinned manifest")
    return errors


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--event", type=pathlib.Path, help="GitHub pull_request event JSON")
    parser.add_argument("--github-output", type=pathlib.Path)
    args = parser.parse_args()
    errors = validate_lock()
    if args.event:
        event = json.loads(args.event.read_text())
        pr = event["pull_request"]
        base, head = pr["base"]["sha"], pr["head"]["sha"]
        if any(not re.fullmatch(r"[0-9a-f]{40}", s) for s in (base, head)):
            raise ValueError("Invalid revision in GitHub event")
        paths = subprocess.check_output(
            ["git", "diff", "--name-only", "-z", f"{base}...{head}"], cwd=ROOT
        ).decode().split("\0")
        checks = required_checks(paths)
        if args.github_output:
            with args.github_output.open("a") as output:
                output.write(f"runtime={'true' if checks else 'false'}\n")
        if checks:
            print("Applicable gates:", ", ".join(sorted(checks)))
            errors.extend(evidence_errors(pr.get("body") or "", checks))
    if errors:
        for error in errors:
            print(error, file=sys.stderr)
        return 1
    print("Skill integrity / PR evidence format OK (not runtime verification).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
