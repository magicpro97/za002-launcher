"""Offline CI-boundary fixtures. No genuine signing material, Android SDK or network."""
import base64
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "scripts/main_signed_build.sh"
CERT = "a70c71dc06ad28257e902db918f26cd9f66b42f24af63a1221686b6398edcce0"


class MainSignedBuildTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.home = Path(self.tmp.name)
        self.env = dict(os.environ, HOME=str(self.home), ANDROID_SDK_ROOT=str(self.home),
                        GITHUB_REPOSITORY="magicpro97/za002-launcher", GITHUB_REF="refs/heads/main",
                        GITHUB_EVENT_NAME="push", GITHUB_SHA=subprocess.check_output(
                            ["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip())
        self.env.pop("ANDROID_DEBUG_KEYSTORE_B64", None)

    def run_script(self, *args, ok=True):
        result = subprocess.run(["bash", str(SCRIPT), *args], cwd=ROOT, env=self.env,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        self.assertEqual(result.returncode == 0, ok, result.stdout)
        return result.stdout

    def test_guard(self):
        self.run_script("guard")
        for key, value in [("GITHUB_REPOSITORY", "fork/za002-launcher"),
                           ("GITHUB_REF", "refs/heads/other"),
                           ("GITHUB_EVENT_NAME", "pull_request"),
                           ("GITHUB_SHA", "0" * 40)]:
            old = self.env[key]
            self.env[key] = value
            self.run_script("guard", ok=False)
            self.run_script("restore", ok=False)
            self.env[key] = old
        self.assertFalse((self.home / ".android/debug.keystore").exists())

    def test_restore_fail_closed(self):
        key = self.home / ".android/debug.keystore"
        self.run_script("restore", ok=False)
        self.env["ANDROID_DEBUG_KEYSTORE_B64"] = "invalid data!"
        self.run_script("restore", ok=False)
        self.assertFalse(key.exists())
        self.env["ANDROID_DEBUG_KEYSTORE_B64"] = base64.b64encode(b"synthetic only").decode()
        out = self.run_script("restore")
        self.assertNotIn("synthetic only", out)
        self.assertEqual(key.read_bytes(), b"synthetic only")
        self.assertEqual(key.stat().st_mode & 0o777, 0o600)
        self.run_script("restore", ok=False)

    def test_verify(self):
        tools = self.home / "build-tools/37.0.0"
        tools.mkdir(parents=True)
        signer = tools / "apksigner"
        signer.write_text('#!/bin/bash\n[[ "$1 $2 $3 $4" == "verify --min-sdk-version 29 --print-certs" ]] || exit 2\nprintf "%s\\n" "$REPORT"\n')
        signer.chmod(0o700)
        aapt = tools / "aapt"
        aapt.write_text("#!/bin/bash\nprintf \"%s\\n\" \"package: name='com.magicpro97.za002launcher' versionCode='401' versionName='0.2.0'\"\n")
        aapt.chmod(0o700)
        apk = self.home / "test.apk"
        apk.write_bytes(b"synthetic")
        for label in ("Signer #1", "V3.0 Signer:"):
            self.env["REPORT"] = f"{label} certificate SHA-256 digest: {CERT}\nSource Stamp Signer certificate SHA-256 digest: {'0'*64}"
            self.assertIn(CERT, self.run_script("verify", str(apk)))
        for report in (f"Signer #1 certificate SHA-256 digest: {'0'*64}",
                       f"Signer #1 certificate SHA-256 digest: {CERT}\nSigner #2 certificate SHA-256 digest: {CERT}",
                       f"Source Stamp Signer certificate SHA-256 digest: {CERT}",
                       ""):
            self.env["REPORT"] = report
            self.run_script("verify", str(apk), ok=False)
        self.env["REPORT"] = f"Signer #1 certificate SHA-256 digest: {CERT}"
        self.run_script("verify", ok=False)
        self.run_script("verify", str(apk), str(apk), ok=False)
        self.run_script("verify", str(self.home / "missing.apk"), ok=False)

    def test_workflow_scope(self):
        workflow = (ROOT / ".github/workflows/main-signed-build.yml").read_text()
        pr = (ROOT / ".github/workflows/shift-left.yml").read_text()
        self.assertIn("push:\n    branches: [main]", workflow)
        for forbidden in ("pull_request", "workflow_dispatch", "upload-artifact", "rclone", "gh release"):
            self.assertNotIn(forbidden, workflow)
        self.assertIn("github.repository == 'magicpro97/za002-launcher'", workflow)
        self.assertIn("github.ref == 'refs/heads/main'", workflow)
        self.assertIn("github.event_name == 'push'", workflow)
        self.assertIn("ref: ${{ github.sha }}", workflow)
        self.assertIn("persist-credentials: false", workflow)
        self.assertEqual(workflow.count("secrets.ANDROID_DEBUG_KEYSTORE_B64"), 1)
        self.assertNotIn("secrets.ANDROID_DEBUG_KEYSTORE_B64", pr)
        self.assertLess(workflow.index("main_signed_build.sh guard"), workflow.index("secrets.ANDROID_DEBUG_KEYSTORE_B64"))
