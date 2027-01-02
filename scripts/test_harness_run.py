"""Host-only harness regression fixtures; never invokes a real adb."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().with_name("harness-run.sh")
FRAME = {"file": "frame.jpg", "t_ms": 0, "raw": 1, "kept": 1, "filtered": 0,
         "top_score": 0.8, "max_area": 0.2, "confirmed": 0, "alert": None}
SUMMARY = {"summary": True, "frames": 1, "avg_raw": 1.0, "avg_kept": 1.0,
           "alerts_total": 0, "alerts_per_min": 0.0, "NEAR_THRESHOLD": 0.5,
           "LIVE_MIN_HITS": 3, "COLLISION_TTC_S": 1.5}
VALID = "".join(json.dumps(row) + "\n" for row in (FRAME, SUMMARY))

FAKE_ADB = """#!/usr/bin/env python3
import os, pathlib, sys
args = sys.argv[1:]
if args[:1] == ['-s']:
    args = args[2:]
root = pathlib.Path(os.environ['FAKE_ADB_ROOT'])
mode = os.environ['FAKE_ADB_MODE']
if args[:3] == ['shell', 'am', 'instrument']:
    if mode == 'exit_failure':
        sys.exit(1)
    if mode == 'runner_failure':
        print('FAILURES!!! Tests run: 1, Failures: 1')
        sys.exit(0)
    if mode != 'no_frames':
        name = args[args.index('harnessReportName')+1] if 'harnessReportName' in args else 'adas_harness_report.jsonl'
        (root / name).write_text(os.environ['FAKE_ADB_REPORT'])
    print('OK (1 test)')
elif args[:1] == ['pull']:
    source = root / pathlib.Path(args[1]).name
    if not source.is_file():
        sys.exit(1)
    pathlib.Path(args[2]).write_bytes(source.read_bytes())
elif args[:3] == ['shell', 'rm', '-f']:
    (root / pathlib.Path(args[3]).name).unlink(missing_ok=True)
else:
    print('unexpected fake adb args', args, file=sys.stderr)
    sys.exit(99)
"""


class HarnessRunTest(unittest.TestCase):
    def run_fixture(self, mode, report=VALID):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            remote = root / "remote"
            remote.mkdir()
            # Deliberately preexisting on both sides: failure must never publish stale evidence.
            (remote / "adas_harness_report.jsonl").write_text(VALID)
            output = root / "adas-harness-results.jsonl"
            output.write_text("previous local evidence")
            adb = root / "adb"
            adb.write_text(FAKE_ADB)
            adb.chmod(0o700)
            env = dict(os.environ, PATH=str(root) + os.pathsep + os.environ["PATH"],
                       FAKE_ADB_ROOT=str(remote), FAKE_ADB_MODE=mode, FAKE_ADB_REPORT=report)
            env.pop("FRAMES_DIR", None)
            result = subprocess.run(["bash", str(SCRIPT)], cwd=root, env=env,
                                    text=True, capture_output=True, timeout=10)
            return result, output.read_text()

    def test_instrumentation_failure_does_not_publish_previous_report(self):
        for mode in ("exit_failure", "runner_failure", "no_frames"):
            with self.subTest(mode=mode):
                result, content = self.run_fixture(mode)
                self.assertNotEqual(0, result.returncode, result.stdout)
                self.assertEqual("previous local evidence", content)
                self.assertNotIn("Frames: 1", result.stdout)

    def test_invalid_report_does_not_publish(self):
        for report in ("", "not json\n", json.dumps(FRAME) + "\n",
                       json.dumps(SUMMARY) + "\n",
                       VALID + json.dumps(FRAME) + "\n",
                       VALID.replace('"frames": 1', '"frames": 2'),
                       VALID.replace('"raw": 1', '"raw": "bad"'),
                       VALID.replace('"avg_raw": 1.0', '"avg_raw": NaN')):
            with self.subTest(report=report):
                result, content = self.run_fixture("fresh", report)
                self.assertNotEqual(0, result.returncode, result.stdout)
                self.assertEqual("previous local evidence", content)

    def test_fresh_complete_report_is_published(self):
        result, content = self.run_fixture("fresh")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(VALID, content)
        self.assertIn("Frames: 1", result.stdout)


if __name__ == "__main__":
    unittest.main()
