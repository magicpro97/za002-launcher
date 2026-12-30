"""Public-only build validator: synthetic keys and constant CLI status."""
from pathlib import Path
import base64
import hashlib
import re
import subprocess
import os
import shutil
import tempfile
import unittest

ROOT = Path(__file__).resolve().parent.parent
VALIDATOR = ROOT / "scripts" / "ValidateUpdatePublisherKey.java"
BUILD = ROOT / "app" / "build.gradle.kts"
PIN_SHA256 = "1552fa100bc8dfbb00c28a76077de3eeda60318cccd8c7d754ae501faf742e1a"

def checked_in_pin():
    source = BUILD.read_text(encoding="utf-8")
    return re.fullmatch(r'[A-Za-z0-9+/]{122}==',
        re.search(r'val pinnedUpdatePublisherPublicSpki = "([^"]+)"', source).group(1)).group(0)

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
    def test_owner_public_pin_exact_der_and_fingerprint(self):
        pin = checked_in_pin()
        raw = base64.b64decode(pin, validate=True)
        self.assertEqual(len(raw), 91)
        self.assertEqual(base64.b64encode(raw).decode("ascii"), pin)
        self.assertTrue(raw.startswith(bytes.fromhex("3059301306072a8648ce3d020106082a8648ce3d03010703420004")))
        self.assertEqual(hashlib.sha256(raw).hexdigest(), PIN_SHA256)
        with tempfile.TemporaryDirectory() as temp:
            der = Path(temp) / "public-pin.der"
            der.write_bytes(raw)
            subprocess.run(["openssl", "pkey", "-pubin", "-inform", "DER", "-in", str(der),
                            "-pubcheck", "-noout"], check=True, capture_output=True, timeout=10)

    def test_gradle_default_pin_and_exact_override_fail_closed(self):
        source = BUILD.read_text(encoding="utf-8")
        # Source wiring checks; actual Gradle execution is a separate Android CI gate.
        self.assertIn('val requestedUpdatePublisherPublicSpki = findProperty("updatePublisherPublicSpki")', source)
        self.assertIn('require(requestedUpdatePublisherPublicSpki == null || requestedUpdatePublisherPublicSpki == pinnedUpdatePublisherPublicSpki)', source)
        self.assertIn('val updatePublisherPublicSpki = validatedPublisherKey(pinnedUpdatePublisherPublicSpki)', source)
        self.assertIn('require(updatePublisherPublicSpki == pinnedUpdatePublisherPublicSpki)', source)
        self.assertIn('buildConfigField("String", "UPDATE_PUBLISHER_PUBLIC_SPKI",', source)
        self.assertNotIn('validatedPublisherKey(findProperty', source)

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
            # Independently exercise the actual public pin through the production JDK validator.
            pinned = subprocess.run(["java", "-cp", dest, "ValidateUpdatePublisherKey"],
                                    input=checked_in_pin().encode("ascii"), check=True,
                                    capture_output=True, timeout=10)
            self.assertEqual(pinned.stdout, b"VALID\n")
            self.assertEqual(pinned.stderr, b"")
            for bad in (b"", b"A" * 122 + b"==", b"x" * 1000):
                result = subprocess.run(["java", "-cp", dest, "ValidateUpdatePublisherKey"],
                                        input=bad, capture_output=True, check=True, timeout=10)
                self.assertEqual(result.stdout, b"INVALID\n")
                self.assertEqual(result.stderr, b"")
