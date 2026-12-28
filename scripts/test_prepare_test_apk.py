"""Host-only artifact provenance tests; fake SDK binaries do not verify any real APK."""
import base64
import hashlib
import json
import shutil
import zipfile
import subprocess
import tempfile
import unittest
from pathlib import Path

from prepare_test_apk import prepare, signer_sha256, stage_encrypted


class TestPrepareTestApk(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.repo = self.root / "repo"
        self.repo.mkdir()
        self.git("init", "-q")
        self.git("config", "user.email", "fixture@example.invalid")
        self.git("config", "user.name", "Fixture")
        self.git("checkout", "-q", "-b", "main")
        (self.repo / "source.txt").write_text("base")
        self.git("add", "source.txt")
        self.git("commit", "-qm", "base")
        self.git("checkout", "-qb", "candidate")
        (self.repo / "source.txt").write_text("candidate")
        self.git("commit", "-qam", "candidate")
        self.head = self.git("rev-parse", "HEAD")
        self.git("checkout", "-q", "main")
        self.git("merge", "-q", "--no-ff", "candidate", "-m", "test merge")
        self.tested = self.git("rev-parse", "HEAD")
        self.sdk_tools = self.root / "sdk" / "build-tools" / "37.0.0"
        self.sdk_tools.mkdir(parents=True)
        _, signer_pem, signer_der = self.recipient()
        self.cert = hashlib.sha256(signer_der).hexdigest()
        self.signer_pem = signer_pem.read_text()
        signer_fixture = self.root / "signer.pem"
        signer_fixture.write_text(self.signer_pem)
        self.tool("apksigner", f"""test "$1" = verify
test "$2" = --min-sdk-version
test "$3" = 29
if [ "$4" = --print-certs ]; then
  test "$5" = --print-certs-pem
  printf 'Signer (minSdkVersion=24, maxSdkVersion=32) certificate:\n'
  cat '{signer_fixture}'
fi""")
        self.analyzer_dir = self.root / "sdk" / "cmdline-tools" / "latest" / "bin"
        self.analyzer_dir.mkdir(parents=True)
        self.version_code = self.git("rev-list", "--count", "HEAD")
        self.analyzer()
        self.apkdir = self.repo / "app/build/outputs/apk/release"
        self.apkdir.mkdir(parents=True)
        short = self.git("rev-parse", "--short=7", "HEAD")
        self.apk = self.apkdir / f"za002-launcher-v0.2.0-arm64-v8a-release-{short}.apk"
        with zipfile.ZipFile(self.apk, "w") as archive:
            archive.writestr("AndroidManifest.xml", b"fake artifact bytes, NOT an actual apk")
            archive.writestr("lib/arm64-v8a/libfixture.so", b"fake native library")
        self.out = self.root / "artifact"

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.repo, text=True).strip()

    def tool(self, name, body):
        p = self.sdk_tools / name
        p.write_text("#!/bin/sh\nset -eu\n" + body + "\n")
        p.chmod(0o755)

    def analyzer(self, package="com.magicpro97.za002launcher", minimum="29", target="31", version_code=None):
        # Official apkanalyzer manifest scalar commands; include leading/trailing whitespace
        # and CRLF to approximate varied command-line output without pretending to run SDK.
        p = self.analyzer_dir / "apkanalyzer"
        p.write_text("#!/bin/sh\nset -eu\n"
            "test \"$1\" = manifest\ncase \"$2\" in\n"
            f"application-id) printf ' {package} \\r\\n';;\n"
            f"version-code) printf ' {version_code or self.version_code} \\r\\n';;\n"
            "version-name) printf ' 0.2.0 \\r\\n';;\n"
            f"min-sdk) printf ' {minimum} \\r\\n';;\n"
            f"target-sdk) printf ' {target} \\r\\n';;\n"
            "*) exit 7;;\nesac\n")
        p.chmod(0o755)

    def test_test_delivery_minimum_version_rejects_older_provenance(self):
        with self.assertRaisesRegex(ValueError, "minimum test delivery version"):
            prepare(self.repo, self.head, self.root / "sdk", self.out,
                    minimum_version_code=int(self.version_code) + 1)
        self.assertFalse(self.out.exists())

    def recipient(self, bits=2048):
        """Synthetic temporary fixture; not the owner's actual recipient or an APK signer."""
        key = self.root / "fixture-key.pem"
        cert = self.root / "fixture-cert.pem"
        subprocess.run(["openssl", "req", "-x509", "-newkey", f"rsa:{bits}", "-nodes",
                        "-sha256", "-subj", "/CN=Artifact test fixture", "-days", "1",
                        "-keyout", str(key), "-out", str(cert)],
                       check=True, capture_output=True)
        der = subprocess.check_output(["openssl", "x509", "-in", str(cert), "-outform", "DER"])
        return key, cert, der

    def event(self, der, fingerprint=None, opt=True):
        fingerprint = fingerprint or hashlib.sha256(der).hexdigest()
        recipient = base64.b64encode(der).decode("ascii")
        body = ("<!-- Test APK artifact: YES -->\n" if opt else "") + (
            f"<!-- Test APK recipient: {fingerprint} {recipient} -->")
        event = self.root / "event.json"
        event.write_text(json.dumps({"repository": {"full_name": "fixture/repo"},
            "pull_request": {"head": {"sha": self.head, "repo": {"full_name": "fixture/repo"}},
                             "body": body}}))
        return event

    @unittest.skipUnless(shutil.which("openssl"), "OpenSSL unavailable for synthetic round-trip")
    def test_cms_round_trip_contains_only_expected_files(self):
        key, cert, der = self.recipient()
        out = self.root / "candidate.cms"
        stage_encrypted(self.repo, self.head, self.root / "sdk", self.event(der), out)
        self.assertTrue(out.is_file())
        self.assertNotIn(b"fake artifact bytes", out.read_bytes())
        decrypted = self.root / "decrypted.zip"
        subprocess.run(["openssl", "cms", "-decrypt", "-binary", "-inform", "DER",
                        "-in", str(out), "-recip", str(cert), "-inkey", str(key),
                        "-out", str(decrypted)], check=True, capture_output=True)
        with zipfile.ZipFile(decrypted) as archive:
            self.assertEqual(set(archive.namelist()), {self.apk.name, "manifest.json", "SHA256SUMS"})
            self.assertEqual(archive.read(self.apk.name), self.apk.read_bytes())
            meta = json.loads(archive.read("manifest.json"))
            self.assertEqual(meta["pr_head_commit"], self.head)
            self.assertEqual(meta["recipient_certificate_sha256"], hashlib.sha256(der).hexdigest())
            self.assertEqual(meta["apk_sha256"], hashlib.sha256(self.apk.read_bytes()).hexdigest())
        self.assertFalse(list(self.root.glob("za002-test-plain-*")))
        # Authenticated encryption: a modified ciphertext or a different private key
        # must not decrypt successfully. Never consume a failed decrypt's output.
        corrupted = self.root / "corrupted.cms"
        content = bytearray(out.read_bytes())
        content[-8] ^= 1
        corrupted.write_bytes(content)
        self.assertNotEqual(subprocess.run(
            ["openssl", "cms", "-decrypt", "-binary", "-inform", "DER", "-in", str(corrupted),
             "-recip", str(cert), "-inkey", str(key), "-out", str(self.root / "failed.zip")],
            capture_output=True).returncode, 0)
        wrong_key, wrong_cert, _ = self.recipient()
        self.assertNotEqual(subprocess.run(
            ["openssl", "cms", "-decrypt", "-binary", "-inform", "DER", "-in", str(out),
             "-recip", str(wrong_cert), "-inkey", str(wrong_key), "-out", str(self.root / "wrong.zip")],
            capture_output=True).returncode, 0)

    @unittest.skipUnless(shutil.which("openssl"), "OpenSSL unavailable for synthetic cert validation")
    def test_wrong_fingerprint_malformed_cert_and_missing_opt_in_fail_closed(self):
        _, _, der = self.recipient()
        out = self.root / "candidate.cms"
        for payload in ((der, "0" * 64, True), (b"not a valid DER cert", None, True),
                        (der, None, False), (der + b"trailing bytes", None, True)):
            event = self.event(*payload)
            with self.assertRaises(ValueError):
                stage_encrypted(self.repo, self.head, self.root / "sdk", event, out)
            self.assertFalse(out.exists())
            self.assertFalse(list(self.root.glob("za002-test-plain-*")))
        event = self.event(der)
        duplicate = json.loads(event.read_text())
        duplicate["pull_request"]["body"] += "\n" + duplicate["pull_request"]["body"]
        event.write_text(json.dumps(duplicate))
        with self.assertRaises(ValueError):
            stage_encrypted(self.repo, self.head, self.root / "sdk", event, out)
        self.assertFalse(out.exists())

    @unittest.skipUnless(shutil.which("openssl"), "OpenSSL unavailable for synthetic weak-key test")
    def test_weak_rsa_key_is_rejected(self):
        _, _, der = self.recipient(bits=1024)
        out = self.root / "candidate.cms"
        with self.assertRaises(ValueError):
            stage_encrypted(self.repo, self.head, self.root / "sdk", self.event(der), out)
        self.assertFalse(out.exists())

    def test_matching_merge_tree_records_both_revisions(self):
        prepare(self.repo, self.head, self.root / "sdk", self.out)
        metadata = json.loads((self.out / "manifest.json").read_text())
        self.assertEqual(metadata["pr_head_commit"], self.head)
        self.assertEqual(metadata["tested_commit"], self.tested)
        self.assertNotEqual(self.head, self.tested)
        self.assertEqual(metadata["source_tree"], self.git("rev-parse", "HEAD^{tree}"))
        self.assertEqual(metadata["signer_certificate_sha256"], self.cert)
        self.assertTrue(metadata["test_only"])
        self.assertEqual((self.out / self.apk.name).read_bytes(), self.apk.read_bytes())
        self.assertIn(metadata["apk_sha256"], (self.out / "SHA256SUMS").read_text())

    def test_different_source_tree_never_delivers(self):
        (self.repo / "source.txt").write_text("other source")
        self.git("commit", "-qam", "different")
        with self.assertRaises(ValueError):
            prepare(self.repo, self.head, self.root / "sdk", self.out)
        self.assertFalse(self.out.exists())

    def test_two_apks_or_unverified_signer_are_rejected(self):
        additional = self.apkdir / "other.apk"
        additional.write_bytes(b"other")
        with self.assertRaises(ValueError):
            prepare(self.repo, self.head, self.root / "sdk", self.out)
        additional.unlink()
        self.tool("apksigner", "exit 1")
        with self.assertRaises(ValueError):
            prepare(self.repo, self.head, self.root / "sdk", self.out)
        self.assertFalse(self.out.exists())

    def test_wrong_package_or_version_is_rejected(self):
        self.analyzer(package="com.example.other")
        with self.assertRaises(ValueError):
            prepare(self.repo, self.head, self.root / "sdk", self.out)
        self.analyzer(version_code="1")
        with self.assertRaises(ValueError):
            prepare(self.repo, self.head, self.root / "sdk", self.out)
        self.assertFalse(self.out.exists())

    def test_manifest_sdk_values_must_be_exact_and_noncontradictory(self):
        for minimum, target in (("28", "31"), ("29", "32"), ("29\\n30", "31"), ("29", "31\\n32"), ("unknown", "31")):
            self.analyzer(minimum=minimum, target=target)
            with self.assertRaises(ValueError):
                prepare(self.repo, self.head, self.root / "sdk", self.out)
            self.assertFalse(self.out.exists())

    def test_single_verified_pem_digest_ignores_console_labels(self):
        for label in ("Signer #1 certificate:", "Signer (minSdkVersion=24, maxSdkVersion=32) certificate:"):
            self.assertEqual(signer_sha256(label + "\n" + self.signer_pem), self.cert)
        for malformed in (self.signer_pem * 2, self.signer_pem.replace("-----END CERTIFICATE-----", ""),
                          "-----BEGIN CERTIFICATE-----\nYWJj\n-----END CERTIFICATE-----"):
            with self.assertRaises(ValueError):
                signer_sha256(malformed)
        self.assertIsNone(signer_sha256("format without PEM"))

    def test_verified_but_unparseable_format_requires_local_extraction(self):
        self.tool("apksigner", 'if [ "$4" = --print-certs ]; then exit 2; fi')
        prepare(self.repo, self.head, self.root / "sdk", self.out)
        metadata = json.loads((self.out / "manifest.json").read_text())
        self.assertIsNone(metadata["signer_certificate_sha256"])
        self.assertEqual(metadata["signer_verification_status"], "needs_local_cert_extract")

    def test_actual_zip_native_abi_and_single_signer_are_verified(self):
        with zipfile.ZipFile(self.apk, "a") as archive:
            archive.writestr("lib/x86_64/libfixture.so", b"wrong ABI")
        with self.assertRaises(ValueError):
            prepare(self.repo, self.head, self.root / "sdk", self.out)
        self.assertFalse(self.out.exists())
