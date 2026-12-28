"""Exercise the restore step with synthetic data and an isolated HOME."""
import base64
import os
from pathlib import Path
import subprocess
import tempfile
import textwrap
import unittest


class SigningScopeTest(unittest.TestCase):
    @unittest.skipUnless(os.name == "posix", "CI uses POSIX permissions")
    def test_secret_scope_and_restore(self):
        workflow = (Path(__file__).resolve().parents[1] /
                    ".github/workflows/shift-left.yml").read_text()
        before, rest = workflow.split("      - name: Restore CI debug keystore when available\n")
        restore, after = rest.split("      - name: Compile and verify\n")
        secret = "secrets.ANDROID_DEBUG_KEYSTORE_B64"
        self.assertNotIn(secret, before)
        self.assertEqual(1, restore.count(secret))
        self.assertEqual(["          EXPECT_PIN: ${{ secrets.ANDROID_DEBUG_KEYSTORE_B64 != '' }}"],
                         [line for line in after.splitlines() if secret in line])
        script = textwrap.dedent(restore.split("run: |\n")[1])
        with tempfile.TemporaryDirectory() as home:
            key = Path(home) / ".android/debug.keystore"
            for data in (b"", b"synthetic fixture"):
                env = {"HOME": home, "PATH": os.environ["PATH"],
                       "ANDROID_DEBUG_KEYSTORE_B64": base64.b64encode(data).decode()}
                result = subprocess.run(["bash", "-e", "-c", script], env=env,
                                        capture_output=True, check=True)
                self.assertEqual(b"", result.stdout + result.stderr)
                if data:
                    self.assertEqual(data, key.read_bytes())
                    self.assertEqual(0o600, key.stat().st_mode & 0o777)
                else:
                    self.assertFalse(key.exists())
