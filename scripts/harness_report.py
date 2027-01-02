"""Validate and summarize one replay's JSONL. No fallback to partial reports."""
import json
import math
from pathlib import Path
import sys


def integer(value):
    return type(value) is int and value >= 0


def number(value):
    return type(value) in (int, float) and math.isfinite(value) and value >= 0


def validate_report(path):
    frames = 0
    summary = None
    with Path(path).open(encoding="utf-8") as source:
        for line in source:
            row = json.loads(line)
            if not isinstance(row, dict) or summary is not None:
                raise ValueError("Expected frame rows followed by a single terminal summary")
            if row.get("summary") is True:
                summary = row
                continue
            if ("summary" in row or not isinstance(row.get("file"), str)
                    or not row["file"].strip()
                    or not all(integer(row.get(key)) for key in
                               ("t_ms", "raw", "kept", "filtered", "confirmed"))
                    or not all(number(row.get(key)) for key in ("top_score", "max_area"))
                    or "alert" not in row or
                    (row["alert"] is not None and not isinstance(row["alert"], str))):
                raise ValueError("Malformed frame row")
            frames += 1
    if (frames == 0 or summary is None or not integer(summary.get("frames"))
            or summary["frames"] != frames
            or not all(integer(summary.get(key)) for key in ("alerts_total", "LIVE_MIN_HITS"))
            or not all(number(summary.get(key)) for key in
                       ("avg_raw", "avg_kept", "alerts_per_min", "NEAR_THRESHOLD", "COLLISION_TTC_S"))):
        raise ValueError("Missing or invalid terminal summary/frame count")
    return summary


def main():
    try:
        s = validate_report(sys.argv[1])
    except (OSError, ValueError, OverflowError) as error:
        print(f"Harness report rejected: {error}", file=sys.stderr)
        return 1
    print(f"Frames: {s['frames']}")
    print(f"Avg raw boxes/frame: {s['avg_raw']:.3f}")
    print(f"Avg kept boxes/frame: {s['avg_kept']:.3f}")
    print(f"Collision alerts total: {s['alerts_total']}")
    print(f"Collision alerts/min: {s['alerts_per_min']:.2f}")
    print(f"NEAR_THRESHOLD={s['NEAR_THRESHOLD']} LIVE_MIN_HITS={s['LIVE_MIN_HITS']} COLLISION_TTC_S={s['COLLISION_TTC_S']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
