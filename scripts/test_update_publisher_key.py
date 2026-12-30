"""Public-only build validator: synthetic keys and constant CLI status."""
from pathlib import Path
import subprocess
import os
import shutil
import tempfile
import unittest

ROOT = Path(__file__).resolve().parent.parent
VALIDATOR = ROOT / "scripts" / "ValidateUpdatePublisherKey.java"
HARNESS = """
import java.security.*;
import java.security.spec.*;
import java.util.*;
public class PublicKeyFixture {
    static void require(boolean result) {
        if (!result) throw new AssertionError("validator fixture failed");
    }
    public static void main(String[] args) throws Exception {
        var gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"));
        var pair = gen.generateKeyPair();
        var enc = Base64.getEncoder();
        String publicKey = enc.encodeToString(pair.getPublic().getEncoded());
        require(ValidateUpdatePublisherKey.valid(publicKey));
        require(!ValidateUpdatePublisherKey.valid(""));
        require(!ValidateUpdatePublisherKey.valid(publicKey + "\\n"));
        require(!ValidateUpdatePublisherKey.valid(publicKey.substring(0, 122)));
        require(!ValidateUpdatePublisherKey.valid(enc.encodeToString(new byte[91])));
        require(!ValidateUpdatePublisherKey.valid(enc.encodeToString(pair.getPrivate().getEncoded())));
        byte[] point = pair.getPublic().getEncoded();
        Arrays.fill(point, 27, point.length, (byte) 0);
        require(!ValidateUpdatePublisherKey.valid(enc.encodeToString(point)));
        gen.initialize(new ECGenParameterSpec("secp384r1"));
        require(!ValidateUpdatePublisherKey.valid(enc.encodeToString(gen.generateKeyPair().getPublic().getEncoded())));
        System.out.print(publicKey); // synthetic fixture only
    }
}
"""


class UpdatePublisherKeyTest(unittest.TestCase):
    def test_validator_real_synthetic_public_private_and_malformed(self):
        if shutil.which("javac") is None:
            if os.environ.get("CI"):
                self.fail("JDK compiler required for publisher-key verification fixture")
            self.skipTest("local environment has no JDK compiler")
        with tempfile.TemporaryDirectory() as dest:
            harness = Path(dest) / "PublicKeyFixture.java"
            harness.write_text(HARNESS, encoding="utf-8")
            subprocess.run(["javac", "-d", dest, str(VALIDATOR), str(harness)],
                           check=True, capture_output=True, timeout=20)
            generated = subprocess.run(["java", "-cp", dest, "PublicKeyFixture"],
                                       check=True, capture_output=True, timeout=10)
            accepted = subprocess.run(["java", "-cp", dest, "ValidateUpdatePublisherKey"],
                                      input=generated.stdout, check=True, capture_output=True, timeout=10)
            self.assertEqual(accepted.stdout, b"VALID\n")
            self.assertEqual(accepted.stderr, b"")
            for bad in (b"", b"A" * 122 + b"==", b"x" * 1000):
                result = subprocess.run(["java", "-cp", dest, "ValidateUpdatePublisherKey"],
                                        input=bad, capture_output=True, check=True, timeout=10)
                self.assertEqual(result.stdout, b"INVALID\n")
                self.assertEqual(result.stderr, b"")
