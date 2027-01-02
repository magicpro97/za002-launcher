"""Offline stable publisher fixtures. Synthetic APK metadata and ephemeral EC keys only."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

import stable_update_publisher as pub


class StablePublisherTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.source = self.root / "source"
        self.source.mkdir()
        self.git("init", "-q")
        self.git("config", "user.email", "fixture@example.invalid")
        self.git("config", "user.name", "fixture")
        (self.source / "source.txt").write_text("fixture")
        self.git("add", "source.txt")
        self.git("commit", "-qm", "fixture")
        rev = self.git("rev-parse", "HEAD")
        tree = self.git("rev-parse", "HEAD^{tree}")
        self.git("remote", "add", "origin", "https://github.com/magicpro97/za002-launcher.git")
        self.git("update-ref", "refs/remotes/origin/main", rev)
        self.apk = self.root / "fixture.apk"
        self.apk.write_bytes(b"PKsynthetic fixture, NOT an Android package")
        self.receipt = {
            "schema": 2, "repository": pub.REPOSITORY, "ref": "refs/heads/main", "event": "push",
            "revision": rev, "sourceTree": tree, "reviewedRevision": rev, "reviewedSourceTree": tree,
            "ciRevision": rev, "ciSourceTree": tree, "ciRun": 12345, "ciAttempt": 1, "ciConclusion": "success",
            "crossReview": "PASS", "reviewReference": "fixture-review-1",
            "physicalRelease": "PASS", "physicalReference": "fixture-physical-1",
            "physicalInstallationObserved": False,
            "ownerApproval": "fixture-owner-1", "package": pub.PACKAGE, "versionCode": 450,
            "versionName": "0.3.0", "minSdk": 29, "targetSdk": 31, "abi": "arm64-v8a",
            "size": self.apk.stat().st_size, "sha256": hashlib.sha256(self.apk.read_bytes()).hexdigest(),
            "signerSha256": pub.APK_SIGNER, "apkVerification": "apksigner-api29",
        }
        self.receipt["physicalArtifact"] = self.prior_artifact(evidenceReference=self.receipt["physicalReference"])
        self.ledger = {"schema": 2, "channel": "stable", "versionCode": 430,
                       "maxDeliveredVersion": 449, "maxInstalledVersion": 448, "releaseSequence": 12,
                       "maxDeliveredArtifact": None, "maxInstalledArtifact": None}
        self.tools = self.root / "build-tools"
        self.tools.mkdir()
        self.signer_report = "Signer #1 certificate SHA-256 digest: " + pub.APK_SIGNER + "\n"
        self.badging = ("package: name='com.magicpro97.za002launcher' versionCode='450' versionName='0.3.0'\n"
                        "sdkVersion:'29'\ntargetSdkVersion:'31'\nnative-code: 'arm64-v8a'\n")
        self.stub("apksigner", self.signer_report, expected="verify --min-sdk-version 29 --print-certs")
        self.stub("aapt", self.badging, expected="dump badging")
        self.key = self.root / "fixture-key.pem"
        self.pubkey = self.root / "fixture-public.der"
        self.make_key("prime256v1", self.key, self.pubkey)
        self.out = self.root / "stage"
        self.now = 1_000_000

    def git(self, *args):
        return subprocess.check_output(["git", "-C", str(self.source), *args], text=True).strip()

    def make_key(self, curve, key, public):
        subprocess.run(["openssl", "ecparam", "-name", curve, "-genkey", "-noout", "-out", str(key)],
                       check=True, capture_output=True)
        key.chmod(0o600)
        subprocess.run(["openssl", "pkey", "-in", str(key), "-pubout", "-outform", "DER", "-out", str(public)],
                       check=True, capture_output=True)

    def stub(self, name, output, expected="", fail=False):
        # Never executes an SDK or accesses a real signing key. The stub asserts argument shape.
        import shlex
        p = self.tools / name
        p.write_text("#!/bin/sh\n" +
                     (f'case "$*" in "{expected} "*) ;; *) exit 91;; esac\n' if expected else "") +
                     f"printf '%s' {shlex.quote(output)}\n" + ("exit 3\n" if fail else ""))
        p.chmod(0o700)

    def stage(self, **kwargs):
        args = dict(apk=self.apk, receipt=self.receipt, ledger=self.ledger, source_checkout=self.source,
                    build_tools=self.tools, private_key=self.key, public_spki=self.pubkey,
                    output=self.out, release_sequence=13, expires_at=self.now + 600, now=self.now)
        args.update(kwargs)
        return pub.stage_release(**args)

    def verify(self, **kwargs):
        args = dict(bundle=self.out, receipt=self.receipt, ledger=self.ledger, source_checkout=self.source,
                    build_tools=self.tools, public_spki=self.pubkey, now=self.now)
        args.update(kwargs)
        return pub.validate_bundle(**args)

    def test_canonical_signed_bundle_and_independent_readback(self):
        self.stage()
        expected = f"za002-update-{self.receipt['sha256']}.apk"
        self.assertEqual({pub.MANIFEST_NAME, pub.SIGNATURE_NAME, expected}, {p.name for p in self.out.iterdir()})
        data = (self.out / pub.MANIFEST_NAME).read_bytes()
        expected_text = ("schema=1\nchannel=stable\npackage=com.magicpro97.za002launcher\n"
                         "versionCode=450\nreleaseSequence=13\nversionName=0.3.0\nminSdk=29\n"
                         "targetSdk=31\nabi=arm64-v8a\n"
                         f"size={self.receipt['size']}\nsha256={self.receipt['sha256']}\n"
                         f"signerSha256={pub.APK_SIGNER}\nrevision={self.receipt['revision']}\n"
                         f"sourceTree={self.receipt['sourceTree']}\nciRun=12345\napkVerification=apksigner-api29\n"
                         f"expiresAt={self.now+600}\nobject={expected}\n")
        self.assertEqual(expected_text.encode("ascii"), data)
        verified = self.verify()
        self.assertEqual("13", verified["releaseSequence"])
        sig = (self.out / pub.SIGNATURE_NAME).read_bytes()
        self.assertTrue(pub.strict_p256_signature(sig))
        self.assertFalse(pub.strict_p256_signature(sig+b"\x00"))
        self.assertFalse(pub.strict_p256_signature(b"\x30\x06\x02\x01\x00\x02\x01\x01"))

    def test_monotonicity_and_expiry(self):
        for kw in ({"release_sequence": 12}, {"release_sequence": 0},
                   {"ledger": {**self.ledger, "maxDeliveredVersion": 450}},
                   {"ledger": {**self.ledger, "versionCode": 450, "maxDeliveredVersion": 450}},
                   {"expires_at": self.now}, {"expires_at": self.now-1},
                   {"expires_at": self.now+30*86400+1}, {"release_sequence": True}):
            with self.subTest(kw=kw), self.assertRaises(pub.Rejected):
                self.stage(**kw)
        self.assertFalse(self.out.exists())

    def prior_artifact(self, **overrides):
        keys = ("package", "versionCode", "versionName", "minSdk", "targetSdk", "abi",
                "size", "sha256", "signerSha256", "revision", "sourceTree", "ciRun",
                "ciAttempt", "apkVerification")
        return {**{key: self.receipt[key] for key in keys},
                "evidenceReference": "fixture-exact-observation", **overrides}

    def test_promote_same_exact_tested_apk_at_both_high_water_marks(self):
        prior = self.prior_artifact()
        ledger = {**self.ledger, "maxDeliveredVersion": 450, "maxInstalledVersion": 450,
                  "maxDeliveredArtifact": prior, "maxInstalledArtifact": prior}
        receipt = {**self.receipt, "physicalInstallationObserved": True}
        self.stage(ledger=ledger, receipt=receipt)
        self.assertEqual("450", self.verify(ledger=ledger, receipt=receipt)["versionCode"])
        # The actual manifest has not changed schema or added CI attempt.
        data = (self.out / pub.MANIFEST_NAME).read_bytes()
        self.assertNotIn(b"ciAttempt=", data)
        with self.assertRaises(pub.Rejected):
            pub.parse_manifest(data, ledger, self.now)
        with self.assertRaises(pub.Rejected):
            self.verify(ledger={**ledger, "releaseSequence": 13})
        with self.assertRaises(pub.Rejected):
            self.verify(ledger={**ledger, "versionCode": 450})

    def test_equal_floor_requires_every_matching_authoritative_identity(self):
        prior = self.prior_artifact()
        base = {**self.ledger, "maxDeliveredVersion": 450, "maxInstalledVersion": 450,
                "maxDeliveredArtifact": prior, "maxInstalledArtifact": prior}
        for kind in ("maxDeliveredArtifact", "maxInstalledArtifact"):
            for change in (None, {**prior, "sha256": "a"*64}, {**prior, "size": prior["size"]+1},
                           {**prior, "signerSha256": "b"*64}, {**prior, "package": "other"},
                           {**prior, "versionName": "0.4.0"}, {**prior, "revision": "a"*40},
                           {**prior, "sourceTree": "b"*40}, {**prior, "ciRun": 12346},
                           {**prior, "ciAttempt": 2}, {**prior, "evidenceReference": ""}):
                with self.subTest(kind=kind, change=change), self.assertRaises(pub.Rejected):
                    self.stage(ledger={**base, kind: change})
        for higher in ("maxDeliveredVersion", "maxInstalledVersion"):
            with self.subTest(higher=higher), self.assertRaises(pub.Rejected):
                self.stage(ledger={**base, higher: 451,
                    ("maxDeliveredArtifact" if higher == "maxDeliveredVersion" else "maxInstalledArtifact"): None})
        with self.assertRaises(pub.Rejected):
            self.stage(ledger=base, receipt={**self.receipt, "ciAttempt": 2})
        self.assertFalse(self.out.exists())

    def test_equal_only_delivered_or_installed_floor_allowed_with_exact_identity(self):
        prior = self.prior_artifact()
        delivered = {**self.ledger, "maxDeliveredVersion": 450, "maxDeliveredArtifact": prior}
        installed = {**self.ledger, "maxInstalledVersion": 450, "maxInstalledArtifact": prior}
        for ledger in (delivered, installed):
            data, fields = pub.build_manifest(self.receipt, ledger, 13, self.now+600, self.now)
            self.assertEqual("450", fields["versionCode"])
            self.assertEqual(fields, pub.parse_manifest(data, ledger, self.now, receipt=self.receipt))

    def test_physical_receipt_binds_exact_artifact_and_cannot_hide_observed_install(self):
        for physical in (None, {**self.receipt["physicalArtifact"], "sha256": "a"*64},
                         {**self.receipt["physicalArtifact"], "ciAttempt": 2},
                         {**self.receipt["physicalArtifact"], "evidenceReference": "unrelated"}):
            with self.subTest(physical=physical), self.assertRaises(pub.Rejected):
                self.stage(receipt={**self.receipt, "physicalArtifact": physical})
        with self.assertRaises(pub.Rejected):
            self.stage(receipt={**self.receipt, "physicalInstallationObserved": True})
        self.assertFalse(self.out.exists())

    def test_legacy_ledger_or_receipt_without_installed_attempt_evidence_fails_closed(self):
        legacy = {"schema": 1, "channel": "stable", "versionCode": 430,
                  "maxDeliveredVersion": 449, "releaseSequence": 12}
        with self.assertRaises(pub.Rejected):
            self.stage(ledger=legacy)
        old_receipt = {k:v for k,v in self.receipt.items() if k != "ciAttempt"}
        old_receipt["schema"] = 1
        with self.assertRaises(pub.Rejected):
            self.stage(receipt=old_receipt)

    def test_receipt_and_checkout_must_match_exact_protected_main_review(self):
        for key, value in (("repository","other/repo"), ("ref","refs/heads/pr"), ("event","pull_request"),
                           ("reviewedRevision","a"*40), ("reviewedSourceTree","a"*40),
                           ("ciRevision","a"*40), ("ciSourceTree","a"*40), ("ciConclusion","failure"),
                           ("crossReview","HOLD"), ("physicalRelease","DEFERRED"), ("ownerApproval",""),
                           ("ciRun",True), ("ciAttempt",True), ("sha256","a"*64), ("package","other"),
                           ("versionName","0.3.0\nextra=x"), ("abi","x86"), ("signerSha256","b"*64),
                           ("apkVerification","archive-only"), ("size",1)):
            with self.subTest(key=key), self.assertRaises(pub.Rejected):
                self.stage(receipt={**self.receipt,key:value})
        with self.assertRaises(pub.Rejected):
            self.stage(receipt={**self.receipt,"unknown":1})
        (self.source / "source.txt").write_text("dirty")
        with self.assertRaises(pub.Rejected):
            self.stage()
        self.assertFalse(self.out.exists())

    def test_unrelated_checkout_and_nonprivate_stage_rejected(self):
        first = self.receipt["revision"]
        (self.source / "source.txt").write_text("unrelated next main")
        self.git("add", "source.txt")
        self.git("commit", "-qm", "new unsupported checkout")
        with self.assertRaises(pub.Rejected):
            self.stage()
        self.git("checkout", "--detach", first)
        shared = self.root / "shared"
        shared.mkdir(mode=0o755)
        with self.assertRaises(pub.Rejected):
            self.stage(output=shared / "new-bundle")
        self.assertFalse((shared / "new-bundle").exists())

    def test_independent_apksigner_and_aapt_rejection(self):
        for report in ("", self.signer_report+self.signer_report,
                       self.signer_report.replace(pub.APK_SIGNER,"b"*64),
                       self.signer_report+"Signer #2 certificate SHA-256 digest: "+pub.APK_SIGNER+"\n"):
            self.stub("apksigner", report)
            with self.assertRaises(pub.Rejected):
                self.stage()
        self.stub("apksigner", self.signer_report, fail=True)
        with self.assertRaises(pub.Rejected):
            self.stage()
        self.stub("apksigner", self.signer_report)
        for badging in (self.badging.replace("'29'","'28'"), self.badging.replace("'31'","'32'"),
                        self.badging.replace("'450'","'451'"), self.badging.replace("arm64-v8a","x86"),
                        self.badging+"native-code: 'arm64-v8a'\n", self.badging.replace("0.3.0","0.4.0")):
            self.stub("aapt", badging)
            with self.assertRaises(pub.Rejected):
                self.stage()
        self.assertFalse(self.out.exists())

    def test_malformed_manifest_signature_and_object_readback(self):
        self.stage()
        m = self.out / pub.MANIFEST_NAME
        sig = self.out / pub.SIGNATURE_NAME
        original = m.read_bytes()
        original_sig = sig.read_bytes()
        for changed in (original+b"extra=x\n", original.replace(b"channel=stable",b"channel=latest"),
                        original.replace(b"versionCode=450",b"versionCode=0450"),
                        original.replace(b"object=za002-update-",b"object=../za002-update-"),
                        original.replace(b"\n", b"\r\n"), original[:-1], original.replace(b"versionName=0.3.0",b"versionName=0.3.0\x00")):
            with self.subTest(changed=changed[:35]), self.assertRaises(pub.Rejected):
                pub.parse_manifest(changed, self.ledger, self.now)
        sig.write_bytes(original_sig+b"\0")
        with self.assertRaises(pub.Rejected):
            self.verify()
        sig.write_bytes(original_sig)
        m.write_bytes(original.replace(b"releaseSequence=13",b"releaseSequence=14"))
        with self.assertRaises(pub.Rejected):
            self.verify()
        m.write_bytes(original)
        obj = self.out / f"za002-update-{self.receipt['sha256']}.apk"
        obj.write_bytes(b"PKdifferent")
        with self.assertRaises(pub.Rejected):
            self.verify()
        obj.write_bytes(self.apk.read_bytes())
        (self.out / "extra.apk").write_bytes(b"unrelated")
        with self.assertRaises(pub.Rejected):
            self.verify()

    def test_paths_and_key_identity(self):
        # Never overwrite existing output or follow artifact symlinks.
        self.out.mkdir()
        sentinel = self.out / "unrelated"
        sentinel.write_text("untouched")
        with self.assertRaises(pub.Rejected):
            self.stage()
        self.assertEqual("untouched",sentinel.read_text())
        sentinel.unlink()
        self.out.rmdir()
        link = self.root / "link.apk"
        link.symlink_to(self.apk)
        with self.assertRaises(pub.Rejected):
            self.stage(apk=link)
        other_key = self.root / "other-key.pem"
        other_public = self.root / "other-public.der"
        self.make_key("prime256v1", other_key, other_public)
        with self.assertRaises(pub.Rejected):
            self.stage(public_spki=other_public)
        self.make_key("secp384r1", other_key, other_public)
        with self.assertRaises(pub.Rejected):
            self.stage(private_key=other_key, public_spki=other_public)
        self.key.chmod(0o644)
        with self.assertRaises(pub.Rejected):
            self.stage()
        self.assertFalse(self.out.exists())

    def test_ignored_private_key_inside_source_checkout_is_rejected(self):
        key = self.source / "ignored-publisher-key.pem"
        key.write_bytes(self.key.read_bytes())
        key.chmod(0o600)
        with (self.source / ".git/info/exclude").open("a") as exclude:
            exclude.write("\nignored-publisher-key.pem\n")
        self.assertEqual("", self.git("status", "--porcelain=v1", "--untracked-files=normal"))
        with self.assertRaises(pub.Rejected):
            self.stage(private_key=key)
        self.assertFalse(self.out.exists())
        alias = self.root / "private-parent-alias"
        alias.symlink_to(self.root, target_is_directory=True)
        with self.assertRaises(pub.Rejected):
            self.stage(private_key=alias / self.key.name)
        self.assertFalse(self.out.exists())

    def test_readback_rejects_symlink_bundle_member(self):
        self.stage()
        obj = self.out / f"za002-update-{self.receipt['sha256']}.apk"
        obj.unlink()
        obj.symlink_to(self.apk)
        with self.assertRaises(pub.Rejected):
            self.verify()

    def test_receipt_json_duplicate_and_trailing_bytes(self):
        receipt_file = self.root / "receipt.json"
        receipt_file.write_text('{"schema":1,"schema":1}')
        with self.assertRaises(pub.Rejected):
            pub.load_json(receipt_file)
        receipt_file.write_text(json.dumps(self.receipt)+" garbage")
        with self.assertRaises(pub.Rejected):
            pub.load_json(receipt_file)


if __name__ == "__main__":
    unittest.main()
