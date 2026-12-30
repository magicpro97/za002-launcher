"""Synthetic protected key-proof tests only: no API calls, production key or release."""
import base64
import hashlib
import json
import os
import sys
from unittest.mock import patch
from pathlib import Path
import subprocess
import tempfile
import unittest

import protected_update_key_proof as proof


class KeyProofTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.checkout = self.root / "checkout"
        self.checkout.mkdir()
        self.git("init", "-q")
        self.git("config", "user.email", "fixture@example.invalid")
        self.git("config", "user.name", "fixture")
        (self.checkout / "file").write_text("fixture")
        self.git("add", "file")
        self.git("commit", "-qm", "fixture")
        self.sha = self.git("rev-parse", "HEAD")
        self.tree = self.git("rev-parse", "HEAD^{tree}")
        self.event = self.root / "event.json"
        self.event.write_text(json.dumps({"ref": "main", "inputs": None,
                           "repository": {"full_name": proof.REPOSITORY, "default_branch": "main"}}))
        self.env = {"GITHUB_REPOSITORY": proof.REPOSITORY, "GITHUB_REF": "refs/heads/main",
                    "GITHUB_EVENT_NAME": "workflow_dispatch", "GITHUB_SHA": self.sha,
                    "GITHUB_WORKFLOW_SHA": self.sha, "GITHUB_WORKFLOW_REF": proof.WORKFLOW_REF,
                    "GITHUB_EVENT_PATH": str(self.event)}
        self.key, self.pin, self.fingerprint = self.make_key("prime256v1", "one")
        self.stage = self.root / "work"
        self.stage.mkdir(mode=0o700)

    def git(self, *args):
        return subprocess.check_output(["git", "-C", str(self.checkout), *args], text=True).strip()

    def make_key(self, curve, name):
        path = self.root / (name+".pem")
        subprocess.run(["openssl", "ecparam", "-name", curve, "-genkey", "-noout", "-out", str(path)],
                       check=True, capture_output=True)
        der = subprocess.check_output(["openssl", "pkey", "-in", str(path), "-pubout", "-outform", "DER"])
        return path.read_text(), base64.b64encode(der).decode("ascii"), hashlib.sha256(der).hexdigest()

    def api(self, path):
        if path == "/git/ref/heads/main":
            return {"ref": "refs/heads/main", "object": {"type": "commit", "sha": self.sha}}
        self.assertEqual(path, "/git/commits/"+self.sha)
        return {"sha": self.sha, "tree": {"sha": self.tree}}

    def test_guard_exact_current_canonical_main(self):
        self.assertEqual(self.sha, proof.verify_guard(self.env, self.checkout, self.api))

    def test_guard_rejects_stale_ref_fork_caller_inputs_dirty_checkout(self):
        for key, val in (("GITHUB_REPOSITORY", "fork/repo"), ("GITHUB_REF", "refs/heads/feature"),
                         ("GITHUB_EVENT_NAME", "push"), ("GITHUB_SHA", "a"*40),
                         ("GITHUB_WORKFLOW_SHA", "a"*40), ("GITHUB_WORKFLOW_REF", "other")):
            with self.subTest(key=key), self.assertRaises(proof.Rejected):
                proof.verify_guard({**self.env, key: val}, self.checkout, self.api)
        self.event.write_text(json.dumps({"ref":"main","inputs":{"challenge":"caller"},"repository":{
            "full_name":proof.REPOSITORY,"default_branch":"main"}}))
        with self.assertRaises(proof.Rejected):
            proof.verify_guard(self.env, self.checkout, self.api)
        self.event.write_text(json.dumps({"ref":"main","inputs":{},"repository":{
            "full_name":proof.REPOSITORY,"default_branch":"main"}}))
        with self.assertRaises(proof.Rejected):
            proof.verify_guard(self.env, self.checkout, lambda _: {"ref":"refs/heads/main","object":{"type":"commit","sha":"b"*40}})
        def wrong_tree(path):
            if path == "/git/ref/heads/main":
                return self.api(path)
            return {"sha":self.sha, "tree":{"sha":"c"*40}}
        with self.assertRaises(proof.Rejected):
            proof.verify_guard(self.env, self.checkout, wrong_tree)
        reads = 0
        def moved_during_guard(path):
            nonlocal reads
            if path == "/git/ref/heads/main":
                reads += 1
                if reads > 1:
                    return {"ref":"refs/heads/main","object":{"type":"commit","sha":"b"*40}}
            return self.api(path)
        with self.assertRaises(proof.Rejected):
            proof.verify_guard(self.env, self.checkout, moved_during_guard)
        (self.checkout / "file").write_text("dirty")
        with self.assertRaises(proof.Rejected):
            proof.verify_guard(self.env, self.checkout, self.api)

    def test_matching_synthetic_key_proves_only_fixed_nonmanifest_challenge_and_cleans(self):
        calls = []
        def runner(args, timeout=20):
            calls.append([str(x) for x in args])
            if "-sign" in calls[-1] or "-verify" in calls[-1]:
                challenge = Path(args[-1]).read_bytes()
                self.assertEqual(challenge, proof.CHALLENGE)
                self.assertIn(b"NON-RELEASE", challenge)
                self.assertNotIn(b"schema=", challenge)
            return proof.run_tool(args, timeout)
        self.assertEqual(self.fingerprint, proof.prove_key(self.key, self.pin, self.fingerprint,
                                                          self.checkout, self.stage, runner=runner))
        self.assertEqual([], list(self.stage.iterdir()))
        self.assertTrue(any("-sign" in c for c in calls))
        self.assertTrue(any("-verify" in c for c in calls))
        self.assertFalse(any(self.key in " ".join(c) for c in calls))

    def test_rejects_wrong_key_curve_bad_pin_malformed_and_cleans(self):
        wrong, _, _ = self.make_key("prime256v1", "wrong")
        p384, p384pin, p384fp = self.make_key("secp384r1", "other")
        for key, pin, fingerprint in (
                (wrong,self.pin,self.fingerprint), (p384,p384pin,p384fp),
                (self.key,self.pin+"\n",self.fingerprint), (self.key,self.pin,"a"*64),
                ("",self.pin,self.fingerprint), (self.key+self.key,self.pin,self.fingerprint),
                (self.key+"extra",self.pin,self.fingerprint),
                (self.key.replace("EC PRIVATE KEY","ENCRYPTED PRIVATE KEY"),self.pin,self.fingerprint),
                ("x"*5000,self.pin,self.fingerprint)):
            with self.subTest(fingerprint=fingerprint[:8]), self.assertRaises(proof.Rejected):
                proof.prove_key(key,pin,fingerprint,self.checkout,self.stage)
            self.assertEqual([],list(self.stage.iterdir()))

    def test_tool_failure_cleans_private_stage(self):
        seen=[]
        def failure(args, timeout=20):
            for value in map(str,args):
                if value.endswith("private.pem"):
                    seen.append(Path(value))
            raise proof.Rejected("local tool failed")
        with self.assertRaises(proof.Rejected):
            proof.prove_key(self.key,self.pin,self.fingerprint,self.checkout,self.stage,runner=failure)
        self.assertEqual([],list(self.stage.iterdir()))
        self.assertTrue(all(not p.exists() for p in seen))

    def test_subprocess_environment_and_timeout_do_not_expose_credentials(self):
        with patch.dict(os.environ, {proof.SECRET_NAME:"synthetic-secret-marker",
                                    proof.TOKEN_NAME:"synthetic-token-marker",
                                    "RCLONE_CONF_B64":"synthetic-unrelated-marker"}):
            command = [sys.executable, "-c",
                       "import os; assert all(k not in os.environ for k in "
                       "('ZA002_UPDATE_SIGNING_KEY_PEM','ZA002_PROOF_GITHUB_TOKEN','RCLONE_CONF_B64')); print('clean')"]
            self.assertEqual(b"clean\n", proof.run_tool(command))
        with patch("protected_update_key_proof.subprocess.run",
                   side_effect=subprocess.TimeoutExpired(["synthetic-private-marker"],1)):
            with self.assertRaisesRegex(proof.Rejected, "^Local proof tool unavailable or timed out$"):
                proof.run_tool(["synthetic-private-marker"],1)

    def test_checked_in_pin_and_workflow_scope(self):
        root = Path(__file__).resolve().parents[1]
        pin = proof.read_pin(root)
        self.assertEqual(proof.PIN_SHA256,hashlib.sha256(base64.b64decode(pin)).hexdigest())
        wf = (root / ".github/workflows/protected-update-key-proof.yml").read_text()
        self.assertIn("workflow_dispatch:",wf)
        self.assertNotIn("pull_request:",wf)
        self.assertNotIn("inputs:",wf)
        self.assertIn("contents: read",wf)
        self.assertIn("environment: za002-stable-release",wf)
        self.assertEqual(wf.count("persist-credentials: false"),2)
        self.assertEqual(wf.count("secrets.ZA002_UPDATE_SIGNING_KEY_PEM"),1)
        self.assertEqual(wf.count("protected_update_key_proof.py guard"),2)
        self.assertEqual(wf.count("protected_update_key_proof.py prove"),1)
        self.assertNotIn("upload-artifact",wf)
        self.assertNotIn("rclone",wf)
        self.assertNotIn("publish",wf)


if __name__ == "__main__":
    unittest.main()
