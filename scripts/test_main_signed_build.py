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
        self.env.pop("RCLONE_CONF_B64", None)

    def run_script(self, *args, ok=True):
        result = subprocess.run(["bash", str(SCRIPT), *args], cwd=ROOT, env=self.env,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        self.assertEqual(result.returncode == 0, ok, result.stdout)
        return result.stdout

    def test_guard(self):
        self.prepare_publish()
        self.run_script("guard")
        for key, value in [("GITHUB_REPOSITORY", "fork/za002-launcher"),
                           ("GITHUB_REF", "refs/heads/other"),
                           ("GITHUB_EVENT_NAME", "pull_request"),
                           ("GITHUB_SHA", "0" * 40)]:
            old = self.env[key]
            self.env[key] = value
            self.run_script("guard", ok=False)
            self.run_script("restore", ok=False)
            self.assertIn(b"Checkout" if key == "GITHUB_SHA" else b"authorized",
                          self.run_script("publish", self.apk, ok=False))
            self.env[key] = old
        self.assertFalse((self.home / ".android/debug.keystore").exists())

    def test_restore_fail_closed(self):
        key = self.home / ".android/debug.keystore"
        self.run_script("restore", ok=False)
        self.env["ANDROID_DEBUG_KEYSTORE_B64"] = "invalid data!"
        self.run_script("restore", ok=False)
        self.assertFalse(key.exists())
        self.env["ANDROID_DEBUG_KEYSTORE_B64"] = "YQ==Yg=="
        self.run_script("restore", ok=False)
        self.assertFalse(key.exists())
        self.env["ANDROID_DEBUG_KEYSTORE_B64"] = base64.b64encode(b"synthetic only").decode()
        out = self.run_script("restore")
        self.assertNotIn(b"synthetic only", out)
        self.assertEqual(key.read_bytes(), b"synthetic only")
        self.assertEqual(key.stat().st_mode & 0o777, 0o600)
        self.run_script("restore", ok=False)

    def prepare_apk(self):
        tools = self.home / "build-tools/37.0.0"
        tools.mkdir(parents=True)
        signer = tools / "apksigner"
        signer.write_text('#!/bin/bash\n[[ "$1 $2 $3 $4" == "verify --min-sdk-version 29 --print-certs" ]] || exit 2\nprintf "%s\\n" "$REPORT"\n')
        signer.chmod(0o700)
        aapt = tools / "aapt"
        aapt.write_text("#!/bin/bash\necho \"package: name='$PACKAGE' versionCode='$CODE' versionName='$VERSION'\"\n")
        aapt.chmod(0o700)
        apk = self.home / "test.apk"
        apk.write_bytes(b"synthetic")
        self.apk = apk
        self.env.update(PACKAGE="com.magicpro97.za002launcher", CODE="401", VERSION="0.2.0",
                        REPORT=f"Signer #1 certificate SHA-256 digest: {CERT}")

    def test_verify(self):
        self.prepare_apk()
        apk = self.apk
        for label in ("Signer #1", "V3.0 Signer:"):
            self.env["REPORT"] = f"{label} certificate SHA-256 digest: {CERT}\nSource Stamp Signer certificate SHA-256 digest: {'0'*64}"
            self.assertIn(CERT.encode(), self.run_script("verify", str(apk)))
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

    def prepare_publish(self):
        self.prepare_apk()
        self.apk.write_bytes(b"PK1234")
        self.temp = self.home / "temp"
        self.temp.mkdir()
        self.trace = self.home / "trace"
        self.drive_id = "Synthetic_ID-789"
        self.config = b"[gdrive]\r\ntoken = synthetic-token\r\n"
        config = base64.b64encode(self.config).decode()
        self.env.update(PATH=f"{self.home}:{self.env['PATH']}", TMPDIR=str(self.temp),
                        CODE="420", RCLONE_CONF_B64=config[:5] + " \r\n" + config[5:] + "\r\n",
                        LINK=f"https://drive.google.com/open?id={self.drive_id}",
                        FAKE_ID=self.drive_id, FAILURE="")
        for name, script in {
            "rclone": r'''
echo "${@:3}" >> "$HOME/trace"
[[ $1 == --config && $2 == "$TMPDIR/"* && $(stat -c %a "$2") == 600 ]]
grep -q synthetic-token "$2"
shift 2
echo "$LINK synthetic-token" >&2
if [[ $1 == copyto ]]; then echo "$LINK synthetic-token"; else echo "$LINK"; fi
[[ $FAILURE != "$1" ]]
''',
            "curl": r'''
echo curl >> "$HOME/trace"
echo "$LINK synthetic-token" >&2
[[ $1 == -fsSL && $2 == "https://drive.usercontent.google.com/download?id=$FAKE_ID&export=download&confirm=t" ]]
[[ $3 == -o && $4 == "$TMPDIR/"* ]]
if [[ $FAILURE == curl ]]; then echo "$2"; exit 1; fi
case $FAILURE in
    magic) printf XX1234 ;;
    size) printf PK123 ;;
    hash) printf PK1235 ;;
    *) cat "$HOME/test.apk" ;;
esac > "$4"
'''
        }.items():
            tool = self.home / name
            tool.write_text("#!/bin/bash\nset -eu\n" + script)
            tool.chmod(0o700)

    def assert_no_leaks(self, out, *, masked=False):
        masks = f"::add-mask::{self.env['LINK']}\n::add-mask::{self.drive_id}\n".encode()
        if masked:
            self.assertTrue(out.startswith(masks) or b"\n" + masks in out)
        self.assertEqual(out.count(masks), int(masked))
        encoded = self.env.get("RCLONE_CONF_B64", "").encode()
        for value in (self.config, self.config.replace(b"\r\n", b"\n"), b"synthetic-token",
                      encoded, b"".join(encoded.split())):
            if value:
                self.assertNotIn(value, out)
        visible = out.replace(masks, b"")
        for value in (self.env["LINK"].encode(), self.drive_id.encode(), b"https://"):
            if value:
                self.assertNotIn(value, visible)

    def test_raw_config_leak_on_stderr(self):
        self.prepare_publish()
        # Isolate the full-config check from the separate synthetic-token check.
        self.config = b"[gdrive]\r\ntoken = fake\r\n"
        signer = self.home / "build-tools/37.0.0/apksigner"
        signer.write_text('#!/bin/bash\nprintf "%s" "$FAKE_CONFIG" >&2\nprintf "%s\\n" "$REPORT"\n')
        self.env["FAKE_CONFIG"] = self.config.decode()
        out = self.run_script("verify", self.apk)
        self.assertIn(self.config, out)
        with self.assertRaises(AssertionError):
            self.assert_no_leaks(out)

    def test_publish_invalid_base64(self):
        self.prepare_publish()
        header = base64.b64encode(b"[gdrive]\r\n")
        for config in (header + base64.b64encode(b"token = fake\r\n"),
                       header[:-1], header[:-3] + b"===", header[:-4] + b"====",
                       header[:-4] + b"=A==", b"!" + header[1:]):
            with self.subTest(config=config):
                self.env["RCLONE_CONF_B64"] = config.decode()
                self.assertEqual(self.publish(error="Invalid Drive configuration encoding"), [])

    def publish(self, *, ok=False, masked=False, error=None):
        self.trace.unlink(missing_ok=True)
        out = self.run_script("publish", self.apk, ok=ok)
        if error:
            self.assertIn(error.encode(), out)
        self.assert_no_leaks(out, masked=masked)
        self.assertEqual(list(self.temp.iterdir()), [])
        self.assertFalse((self.home / ".config/rclone").exists())
        return self.trace.read_text().splitlines() if self.trace.exists() else []

    def test_publish_config(self):
        self.prepare_publish()
        for config in (None, "", " \r\n", self.env["RCLONE_CONF_B64"] + "!",
                       base64.b64encode(b"[other]\n#[gdrive]\n").decode()):
            if config is None:
                self.env.pop("RCLONE_CONF_B64")
            else:
                self.env["RCLONE_CONF_B64"] = config
            self.assertEqual(self.publish(), [])

    def test_publish_input(self):
        self.prepare_publish()
        link = self.home / "link.apk"
        link.symlink_to(self.apk)
        folder = self.home / "folder.apk"
        folder.mkdir()
        for args in ((), (self.apk, link), (link,), (folder,), (self.home / "missing.apk",)):
            self.run_script("publish", *args, ok=False)
        self.assertFalse(self.trace.exists())
        for key, value in (("CODE", "419"), ("CODE", "1"), ("PACKAGE", "other"),
                           ("VERSION", ""), ("VERSION", "../bad"),
                           ("REPORT", self.env["REPORT"].replace(CERT, "0"*64))):
            old = self.env[key]
            self.env[key] = value
            self.assertEqual(self.publish(), [])
            self.env[key] = old

    def test_publish_success(self):
        self.prepare_publish()
        self.env["RCLONE_CONF_B64"] += "\t"
        dest = f"gdrive:za002-launcher/za002-launcher-v0.2.0-420-arm64-v8a-release-{self.env['GITHUB_SHA'][:7]}.apk"
        for link in (self.env["LINK"], f"https://drive.google.com/file/d/{self.drive_id}/view?usp=sharing"):
            self.env["LINK"] = link
            self.assertEqual(self.publish(ok=True, masked=True),
                             [f"copyto --checksum --no-traverse {self.apk} {dest}", f"link {dest}", "curl"])

    def test_publish_failures(self):
        self.prepare_publish()
        for failure, message in (("copyto", "Drive upload failed"), ("link", "Drive link creation failed"),
                                 ("curl", "Anonymous download failed"), ("magic", "Download lacks PK signature"),
                                 ("size", "Download size mismatch"), ("hash", "Download digest mismatch")):
            with self.subTest(failure=failure):
                self.env["FAILURE"] = failure
                download = failure not in ("copyto", "link")
                trace = self.publish(masked=download, error=message)
                self.assertTrue(trace)
                self.assertEqual(trace[-1].split()[0], "curl" if download else failure)
        self.env["FAILURE"] = ""
        for link in ("", self.env["LINK"] + "!", self.env["LINK"] + "\ninjected",
                     "https://drive.google.com/open?id=", f"https://other/open?id={self.drive_id}"):
            self.env["LINK"] = link
            self.assertEqual(len(self.publish()), 2)

    def test_workflow_scope(self):
        workflow = (ROOT / ".github/workflows/main-signed-build.yml").read_text()
        pr = (ROOT / ".github/workflows/shift-left.yml").read_text()
        self.assertIn("push:\n    branches: [main]", workflow)
        for forbidden in ("pull_request", "workflow_dispatch", "upload-artifact", "gh release"):
            self.assertNotIn(forbidden, workflow)
        binding = "RCLONE_CONF_B64: ${{ secrets.RCLONE_CONF_B64 }}"
        self.assertEqual(workflow.count(binding), 1)
        self.assertNotIn("RCLONE_CONF_B64", workflow.replace(binding, ""))
        self.assertNotIn("RCLONE_CONF_B64", pr)
        before, publish = workflow.split("      - name: Publish verified APK to Google Drive\n")
        publish, cleanup = publish.split("      - name: Remove temporary signing key")
        self.assertTrue(publish.startswith(f"        env:\n          {binding}\n"))
        self.assertNotIn("      - name:", publish)
        path = " app/build/outputs/apk/release/*.apk"
        self.assertLess(before.index("main_signed_build.sh guard"), before.index("main_signed_build.sh verify" + path))
        self.assertIn("main_signed_build.sh publish" + path, publish)
        self.assertIn("github.repository == 'magicpro97/za002-launcher'", workflow)
        self.assertIn("github.ref == 'refs/heads/main'", workflow)
        self.assertIn("github.event_name == 'push'", workflow)
        self.assertIn("ref: ${{ github.sha }}", workflow)
        self.assertIn("persist-credentials: false", workflow)
        self.assertEqual(workflow.count("secrets.ANDROID_DEBUG_KEYSTORE_B64"), 1)
        self.assertNotIn("secrets.ANDROID_DEBUG_KEYSTORE_B64", pr)
        self.assertLess(workflow.index("main_signed_build.sh guard"), workflow.index("secrets.ANDROID_DEBUG_KEYSTORE_B64"))
