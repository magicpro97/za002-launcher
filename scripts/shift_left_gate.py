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
PHYSICAL = ("Performance", "Driver UX", "Soak")
LABELS = ("Unit", "Build", *PHYSICAL)


def runtime_path(path: str) -> bool:
    return (
        path.startswith(("app/src/main/", "autocan-sim/src/main/", "baselineprofile/src/main/", "gradle/"))
        or path.endswith((".gradle.kts", ".gradle", "proguard-rules.pro", "compose-stability.conf"))
        or path in {"gradle.properties", "gradlew", "gradlew.bat"}
    )


def android_test_path(path: str) -> bool:
    return bool(re.match(r"^(app|autocan-sim|baselineprofile)/src/(test|androidTest)[^/]*/", path))


def required_checks(paths: list[str]) -> set[str]:
    runtime = [p for p in paths if runtime_path(p)]
    if not runtime:
        return {"Unit", "Build"} if any(
            android_test_path(p) or p == ".github/workflows/shift-left.yml" for p in paths
        ) else set()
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
    body = public_body(body)
    errors = []
    for label in LABELS:
        # Docs-only PRs may omit fields, but blank or duplicate fields still fail.
        if not required and not re.search(rf"^[ \t]*{re.escape(label)}[ \t]*:", body, re.M):
            continue
        line = field(body, label)
        match = re.fullmatch(r"(PASS|NOT RUN|N/A|DEFERRED)[ \t]*\|(.*)", line or "")
        if not match:
            errors.append(f"{label}: exactly one status and evidence line required")
            continue
        status, detail = match.groups()
        if not detail.strip():
            errors.append(f"{label}: actual evidence or rationale required")
        elif status == "DEFERRED":
            # Check the declaration only. Reviewers verify the checklist's substance.
            if label not in PHYSICAL:
                errors.append(f"{label}: HOLD — cannot defer off-car checks")
            elif not re.search(r"\bon[- ]car\b.*\w.*\b(?:file|raise|report|open)\b.*\bGitHub issues?\b",
                               detail, re.I):
                errors.append(f"{label}: HOLD — state on-car checklist and file bugs as GitHub issues")
        elif label in required and status != "PASS":
            errors.append(f"{label}: HOLD — applicable evidence must PASS")
        elif status == "NOT RUN":
            errors.append(f"{label}: HOLD — record N/A with reason if truly unaffected")
    return errors



def public_body(body: str) -> str:
    """Only visible prose counts as evidence, not examples inside code/comments."""
    visible = []
    fence: tuple[str, int] | None = None
    html_open = re.compile(r"<!--|<pre\b[^>]*>", re.I)
    pre_end = re.compile(r"</pre\s*>", re.I)
    comment_end = re.compile(r"-->")
    html_end = None
    for line in body.splitlines():
        marker = re.match(r"^ {0,3}(`{3,}|~{3,})(.*)$", line)
        if fence is not None:
            if marker and marker[1][0] == fence[0] and len(marker[1]) >= fence[1] and not marker[2].strip():
                fence = None
            continue
        if html_end is None and marker:
            fence = (marker[1][0], len(marker[1]))
            continue
        if html_end is None and re.match(r"^ {4}|^ {0,3}\t", line):
            continue

        # Inside either HTML block, only its own closing delimiter matters.
        parts = []
        pos = 0
        while match := (html_end or html_open).search(line, pos):
            if html_end is None:
                parts.append(line[pos:match.start()])
                html_end = comment_end if match[0] == "<!--" else pre_end
            else:
                if html_end is pre_end:
                    parts.append("\n")
                html_end = None
            pos = match.end()
        if html_end is None:
            parts.append(line[pos:])
        visible.append("".join(parts))
    return "\n".join(visible)


def field(body: str, label: str) -> str | None:
    values = re.findall(rf"^[ \t]*{re.escape(label)}[ \t]*:[ \t]*([^\r\n]*)$", body, flags=re.M)
    return values[0].strip() if len(values) == 1 and values[0].strip() else None


def docs_path(path: str) -> bool:
    return path in {"README.md", "AGENTS.md", "CLAUDE.md", "GEMINI.md"} or (
        path.startswith("docs/") and path.lower().endswith(".md")
    )


def ui_path(path: str) -> bool:
    if not runtime_path(path):
        return False
    direct = ("/ui/", "/res/layout", "/res/drawable", "/res/mipmap", "/res/values",
              "/res/font", "/res/anim", "AppPane.kt", "LauncherRecentsActivity.kt",
              "FullscreenHomeOverlay.kt", "MainActivity.kt", "/pane/")
    renderers = ("Overlay", "HudDrawing", "DrivingBubble", "Full360Layout",
                 "QuadCameraLayout", "QuadTwoPieceLayout", "QuadVf3CarDrawer",
                 "CameraGlTextureView", "AlertSounds", "AdasAlertHost")
    return any(part in path for part in direct) or (
        "/detect/" in path and any(part in path for part in renderers)
    )


def git_file(revision: str, path: str) -> bytes | None:
    result = subprocess.run(["git", "show", f"{revision}:{path}"], cwd=ROOT,
                            capture_output=True, check=False)
    return result.stdout if result.returncode == 0 else None


def mock_errors(reference: str, base: str, head: str, read_file=git_file) -> list[str]:
    if not re.fullmatch(r"docs/mockups/[a-z0-9][a-z0-9_-]*/approval\.json", reference):
        return ["Mock approval: use docs/mockups/<slug>/approval.json already merged into base"]
    record = read_file(base, reference)
    if record is None or record != read_file(head, reference):
        return ["Mock approval: record must exist unchanged at base and head"]
    try:
        data = json.loads(record)
        artifact, digest = data["mock_path"], data["mock_sha256"]
        for key in ("approved_by", "approved_at", "approval_reference", "scope"):
            if not isinstance(data[key], str) or not data[key].strip():
                raise ValueError(key)
        prefix = str(pathlib.PurePosixPath(reference).parent) + "/"
        if not isinstance(artifact, str) or not artifact.startswith(prefix):
            raise ValueError("mock path")
        if not re.fullmatch(r"[a-zA-Z0-9_.-]+", artifact[len(prefix):]) or artifact.endswith("approval.json"):
            raise ValueError("mock filename")
        if not artifact.lower().endswith((".png", ".jpg", ".jpeg", ".svg", ".html", ".webp", ".pdf")):
            raise ValueError("visual mock format")
        if not isinstance(digest, str) or not re.fullmatch(r"[a-f0-9]{64}", digest):
            raise ValueError("mock hash")
        original = read_file(base, artifact)
        if not original or original != read_file(head, artifact):
            raise ValueError("mock must exist unchanged at base and head")
        if hashlib.sha256(original).hexdigest() != digest:
            raise ValueError("mock hash mismatch")
    except (KeyError, ValueError, TypeError, json.JSONDecodeError):
        return ["Mock approval: incomplete record, invalid artifact or changed digest"]
    return []


def review_errors(body: str, paths: list[str], documented: list[str], base: str, head: str,
                  read_file=git_file) -> list[str]:
    errors = []
    body = public_body(body)
    if not documented or not any(docs_path(p) for p in documented):
        errors.append("Documentation: update a relevant Markdown file in docs/ or project guidance")
    implementer = field(body, "Implementer")
    review = field(body, "Cross-review")
    result = review.split("|", 3) if review else []
    if not implementer or not re.fullmatch(r"[A-Za-z0-9_.:/-]+", implementer):
        errors.append("Implementer: unique implementation agent/session ID required")
    if len(result) != 4:
        errors.append("Cross-review: PASS | exact head SHA | independent reviewer ID | review report required")
    else:
        verdict, review_head, reviewer, evidence = (part.strip() for part in result)
        if verdict != "PASS" or review_head != head:
            errors.append("Cross-review: HOLD — review must PASS for the exact current head")
        if not re.fullmatch(r"[A-Za-z0-9_.:/-]+", reviewer) or reviewer.casefold() == (implementer or "").casefold():
            errors.append("Cross-review: reviewer must be distinct from implementer")
        if not evidence:
            errors.append("Cross-review: linked report or distinct reviewer run ID required")
    ui = field(body, "UI change")
    parts = ui.split("|", 1) if ui else []
    if len(parts) != 2 or parts[0].strip() not in {"YES", "NO"} or not parts[1].strip():
        errors.append("UI change: YES | scope or NO | reason required")
    else:
        changed = parts[0].strip() == "YES"
        if any(ui_path(p) for p in paths) and not changed:
            errors.append("UI change: UI-facing source detected; approved mock required")
        reference = field(body, "Mock approval")
        if changed:
            if not reference:
                errors.append("Mock approval: record path required for UI change")
            else:
                errors.extend(mock_errors(reference, base, head, read_file))
        elif reference != "N/A":
            errors.append("Mock approval: N/A for non-UI changes")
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


def base_lineage_errors(current_base: str, merge_base: str) -> list[str]:
    if current_base != merge_base:
        return ["Base: HOLD — update branch to current target base and repeat review/CI"]
    return []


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
        merge_base = subprocess.check_output(["git", "merge-base", base, head], cwd=ROOT, text=True).strip()
        errors.extend(base_lineage_errors(base, merge_base))
        changes = subprocess.check_output(
            ["git", "diff", "--name-status", "--no-renames", "-z", merge_base, head], cwd=ROOT
        ).decode().split("\0")
        pairs = list(zip(changes[0::2], changes[1::2]))
        paths = [path for _, path in pairs]
        documented = [path for status, path in pairs if status in {"A", "M"}]
        errors.extend(review_errors(pr.get("body") or "", paths, documented, base, head))
        checks = required_checks(paths)
        if args.github_output:
            with args.github_output.open("a") as output:
                output.write(f"android={'true' if checks else 'false'}\n")
        if checks:
            print("Applicable gates:", ", ".join(sorted(checks)))
        errors.extend(evidence_errors(pr.get("body") or "", checks))
    if errors:
        for error in errors:
            print(error, file=sys.stderr)
        return 1
    print("Skill integrity / PR review and evidence format OK (not runtime verification).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
