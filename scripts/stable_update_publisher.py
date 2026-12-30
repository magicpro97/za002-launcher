#!/usr/bin/env python3
"""Offline stable-release staging/validation only. No network or publication capability.

The supplied receipt and monotonic ledger are protected operator inputs, not
authenticated GitHub evidence. The promotion authority must independently
verify the actual CI/review/physical/owner receipts before signing.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import tempfile
import time

REPOSITORY = "magicpro97/za002-launcher"
PACKAGE = "com.magicpro97.za002launcher"
APK_SIGNER = "a70c71dc06ad28257e902db918f26cd9f66b42f24af63a1221686b6398edcce0"
MANIFEST_NAME = "za002-stable-manifest-v1.txt"
SIGNATURE_NAME = "za002-stable-manifest-v1.sig"
MAX_APK = 128 * 1024 * 1024
MAX_METADATA = 32 * 1024
MAX_JSON = 64 * 1024
MAX_TOOL_OUTPUT = 256 * 1024
MAX_LONG = 2**63 - 1
MAX_VERSION = 2**31 - 1
EXPIRY_LIMIT = 30 * 24 * 3600
MIN_DELIVERED_FLOOR = 419
ROOT = Path(__file__).resolve().parents[1]
KEYS = (
    "schema", "channel", "package", "versionCode", "releaseSequence", "versionName",
    "minSdk", "targetSdk", "abi", "size", "sha256", "signerSha256", "revision",
    "sourceTree", "ciRun", "apkVerification", "expiresAt", "object",
)
RECEIPT_KEYS = {
    "schema", "repository", "ref", "event", "revision", "sourceTree", "reviewedRevision",
    "reviewedSourceTree", "ciRevision", "ciSourceTree", "ciRun", "ciAttempt", "ciConclusion",
    "crossReview", "reviewReference", "physicalRelease", "physicalReference", "physicalArtifact",
    "physicalInstallationObserved", "ownerApproval",
    "package", "versionCode", "versionName", "minSdk", "targetSdk", "abi", "size",
    "sha256", "signerSha256", "apkVerification",
}
LEDGER_KEYS = {"schema", "channel", "versionCode", "maxDeliveredVersion", "maxInstalledVersion",
               "releaseSequence", "maxDeliveredArtifact", "maxInstalledArtifact"}
ARTIFACT_KEYS = {"package", "versionCode", "versionName", "minSdk", "targetSdk", "abi", "size",
                 "sha256", "signerSha256", "revision", "sourceTree", "ciRun", "ciAttempt", "apkVerification"}

SPKI_PREFIX = bytes.fromhex("3059301306072a8648ce3d020106082a8648ce3d03010703420004")
P256_ORDER = int("FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551", 16)
ORIGINS = {
    "https://github.com/magicpro97/za002-launcher",
    "https://github.com/magicpro97/za002-launcher.git",
    "git@github.com:magicpro97/za002-launcher.git",
    "ssh://git@github.com/magicpro97/za002-launcher.git",
}


class Rejected(ValueError):
    """Safe failure message; never includes tool output, paths, keys or receipt values."""


def require(condition, message):
    if not condition:
        raise Rejected(message)


def integer(value, low=1, high=MAX_LONG):
    return type(value) is int and low <= value <= high


def lowercase_hex(value, length):
    return isinstance(value, str) and re.fullmatch(f"[a-f0-9]{{{length}}}", value) is not None


def version_name(value):
    return isinstance(value, str) and re.fullmatch(r"[0-9]{1,5}(?:\.[0-9]{1,5}){1,3}", value) is not None


def evidence_reference(value):
    return isinstance(value, str) and re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._:/#-]{0,199}", value) is not None


def strict_directory(path):
    try:
        observed = path.lstat()
        require(stat.S_ISDIR(observed.st_mode) and not path.is_symlink(), "Expected real local directory")
    except OSError as exc:
        raise Rejected("Expected readable local directory") from exc


def private_directory(path):
    strict_directory(path)
    info = path.lstat()
    require(info.st_uid == os.geteuid() and info.st_mode & 0o077 == 0,
            "Staging directory must be owner-only")


def open_regular(path):
    try:
        fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    except (OSError, AttributeError) as exc:
        raise Rejected("Expected accessible non-symlink regular file") from exc
    try:
        info = os.fstat(fd)
        require(stat.S_ISREG(info.st_mode), "Expected regular file")
        return os.fdopen(fd, "rb"), info
    except BaseException:
        os.close(fd)
        raise


def read_regular(path, cap):
    stream, info = open_regular(path)
    with stream:
        require(1 <= info.st_size <= cap, "Input size outside bounds")
        data = stream.read(cap + 1)
        require(len(data) == info.st_size and stream.read(1) == b"", "File changed during read")
        return data


def _pairs(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, "Duplicate JSON field")
        result[key] = value
    return result


def load_json(path):
    try:
        value = json.loads(read_regular(path, MAX_JSON).decode("utf-8"),
                           object_pairs_hook=_pairs,
                           parse_constant=lambda _: (_ for _ in ()).throw(Rejected("Invalid JSON constant")))
    except Rejected:
        raise
    except (UnicodeError, ValueError, RecursionError) as exc:
        raise Rejected("Invalid protected JSON input") from exc
    require(type(value) is dict, "Expected JSON object")
    return value


def validate_artifact(artifact):
    require(type(artifact) is dict and set(artifact) == ARTIFACT_KEYS | {"evidenceReference"},
            "Unexpected prior artifact identity fields")
    require(artifact["package"] == PACKAGE and integer(artifact["versionCode"], 1, MAX_VERSION) and
            version_name(artifact["versionName"]) and integer(artifact["minSdk"], 29, 29) and
            integer(artifact["targetSdk"], 31, 31) and artifact["abi"] == "arm64-v8a" and
            integer(artifact["size"], 1, MAX_APK) and lowercase_hex(artifact["sha256"], 64) and
            artifact["signerSha256"] == APK_SIGNER and artifact["apkVerification"] == "apksigner-api29" and
            lowercase_hex(artifact["revision"], 40) and lowercase_hex(artifact["sourceTree"], 40) and
            integer(artifact["ciRun"]) and integer(artifact["ciAttempt"]) and
            evidence_reference(artifact["evidenceReference"]), "Invalid verified artifact identity")


def matches_artifact(artifact, receipt):
    return artifact is not None and all(artifact[key] == receipt[key] for key in ARTIFACT_KEYS)


def validate_ledger(ledger):
    require(type(ledger) is dict and set(ledger) == LEDGER_KEYS, "Unexpected ledger fields")
    require(integer(ledger["schema"], 2, 2) and ledger["channel"] == "stable", "Invalid release ledger schema")
    require(integer(ledger["versionCode"], 1, MAX_VERSION) and
            integer(ledger["maxDeliveredVersion"], MIN_DELIVERED_FLOOR, MAX_VERSION) and
            integer(ledger["maxInstalledVersion"], 0, MAX_VERSION) and
            ledger["maxDeliveredVersion"] >= ledger["versionCode"] and
            integer(ledger["releaseSequence"], 0), "Invalid protected release high-water marks")
    for floor in ("maxDelivered", "maxInstalled"):
        artifact = ledger[floor + "Artifact"]
        if artifact is not None:
            validate_artifact(artifact)
            require(artifact["versionCode"] == ledger[floor + "Version"],
                    "Prior artifact does not match its high-water mark")


def admit_version(version, ledger, receipt):
    delivered, installed = ledger["maxDeliveredVersion"], ledger["maxInstalledVersion"]
    require(ledger["versionCode"] < version <= MAX_VERSION and version >= max(delivered, installed),
            "Version below observed or stable high-water")
    if receipt is not None:
        require(not receipt["physicalInstallationObserved"] or installed >= version,
                "Ledger omits observed physical installation")
    # The caller must independently authenticate both observations; the tool
    # validates complete typed identity but cannot prove their authenticity.
    for floor in ("maxDelivered", "maxInstalled"):
        if ledger[floor + "Version"] == version:
            require(receipt is not None and matches_artifact(ledger[floor + "Artifact"], receipt),
                    "Equal-version promotion requires exact verified prior artifact identity")


def validate_receipt(receipt):
    require(type(receipt) is dict and set(receipt) == RECEIPT_KEYS, "Unexpected receipt fields")
    r = receipt
    require(integer(r["schema"], 2, 2) and r["repository"] == REPOSITORY and
            r["ref"] == "refs/heads/main" and r["event"] == "push", "Not a canonical main-push receipt")
    require(lowercase_hex(r["revision"], 40) and lowercase_hex(r["sourceTree"], 40) and
            r["reviewedRevision"] == r["ciRevision"] == r["revision"] and
            r["reviewedSourceTree"] == r["ciSourceTree"] == r["sourceTree"] and
            integer(r["ciRun"]) and integer(r["ciAttempt"]) and r["ciConclusion"] == "success" and r["crossReview"] == "PASS" and
            r["physicalRelease"] == "PASS" and all(evidence_reference(r[x]) for x in
                ("reviewReference", "physicalReference", "ownerApproval")), "Review/CI/release receipts do not match")
    require(r["package"] == PACKAGE and integer(r["versionCode"], 1, MAX_VERSION) and
            version_name(r["versionName"]) and integer(r["minSdk"], 29, 29) and
            integer(r["targetSdk"], 31, 31) and r["abi"] == "arm64-v8a" and
            integer(r["size"], 1, MAX_APK) and lowercase_hex(r["sha256"], 64) and
            r["signerSha256"] == APK_SIGNER and r["apkVerification"] == "apksigner-api29",
            "Invalid APK attestation fields")
    validate_artifact(r["physicalArtifact"])
    require(type(r["physicalInstallationObserved"]) is bool and
            matches_artifact(r["physicalArtifact"], r) and
            r["physicalArtifact"]["evidenceReference"] == r["physicalReference"],
            "Physical release evidence does not bind exact candidate artifact")


def tool(args, timeout=120):
    # No shell, no remote command, and never forward API tokens or key variables.
    env = {k: os.environ[k] for k in ("PATH", "JAVA_HOME") if k in os.environ}
    env.update({"LC_ALL": "C", "LANG": "C", "GIT_TERMINAL_PROMPT": "0"})
    try:
        completed = subprocess.run([str(x) for x in args], stdin=subprocess.DEVNULL,
                                   stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                   env=env, timeout=timeout, check=False)
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise Rejected("Local verification tool unavailable or timed out") from exc
    require(completed.returncode == 0 and len(completed.stdout) <= MAX_TOOL_OUTPUT,
            "Local verification tool failed or oversized output")
    return completed.stdout


def verify_checkout(checkout, receipt):
    strict_directory(checkout)
    def git(*args):
        return tool(["git", "-C", checkout, *args], timeout=30)
    require(git("rev-parse", "HEAD").strip() == receipt["revision"].encode("ascii") and
            git("rev-parse", "HEAD^{tree}").strip() == receipt["sourceTree"].encode("ascii"),
            "Checkout does not match receipt revision/tree")
    require(git("remote", "get-url", "origin").strip().decode("utf-8", errors="replace") in ORIGINS,
            "Unexpected local origin")
    git("merge-base", "--is-ancestor", receipt["revision"], "refs/remotes/origin/main")
    require(not git("status", "--porcelain=v1", "--untracked-files=normal"),
            "Source checkout is not clean")


def private_write(path, data):
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600)
    with os.fdopen(fd, "wb") as stream:
        stream.write(data)
        stream.flush()
        os.fsync(stream.fileno())


def copy_apk(source, destination):
    stream, observed = open_regular(source)
    with stream:
        require(source.suffix == ".apk" and 1 <= observed.st_size <= MAX_APK, "APK size or filename invalid")
        digest = hashlib.sha256()
        total = 0
        fd = os.open(destination, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600)
        with os.fdopen(fd, "wb") as output:
            while total < observed.st_size:
                chunk = stream.read(min(64 * 1024, observed.st_size - total))
                require(bool(chunk), "APK truncated while copying")
                if total == 0:
                    require(chunk.startswith(b"PK"), "APK lacks archive signature")
                digest.update(chunk)
                output.write(chunk)
                total += len(chunk)
            require(stream.read(1) == b"", "APK grew while copying")
            output.flush()
            os.fsync(output.fileno())
        require(os.fstat(stream.fileno()).st_size == observed.st_size, "APK changed while copying")
    return total, digest.hexdigest()


def single_line(report, prefix, pattern):
    lines = [line for line in report.splitlines() if line.startswith(prefix)]
    require(len(lines) == 1, "Missing or duplicate APK metadata")
    match = re.fullmatch(pattern, lines[0])
    require(match is not None, "Malformed APK metadata")
    return match.groups()


def verify_apk(apk, receipt, build_tools, copied_size, copied_hash):
    require(copied_size == receipt["size"] and copied_hash == receipt["sha256"],
            "APK does not match main CI receipt size/hash")
    strict_directory(build_tools)
    signer = build_tools / "apksigner"
    aapt = build_tools / "aapt"
    for executable in (signer, aapt):
        try:
            require(stat.S_ISREG(executable.stat().st_mode) and os.access(executable, os.X_OK),
                    "Required Android build tool unavailable")
        except OSError as exc:
            raise Rejected("Required Android build tool unavailable") from exc
    report = tool([signer, "verify", "--min-sdk-version", "29", "--print-certs", apk]).decode("utf-8", errors="replace")
    # Count all signer certificate digest fields, including ambiguous scheme-prefixed ones.
    lines = [line for line in report.splitlines() if "certificate SHA-256 digest:" in line]
    require(len(lines) == 1, "Expected exactly one verified APK signer")
    match = re.fullmatch(r"(?:V[0-9.]+ +)?Signer(?: #1)?:? +certificate SHA-256 digest: +([0-9a-fA-F]{64})[ \t]*", lines[0])
    require(match is not None and match.group(1).lower() == receipt["signerSha256"] == APK_SIGNER,
            "APK signer did not match expected lineage")
    badging = tool([aapt, "dump", "badging", apk]).decode("utf-8", errors="replace")
    package, code, name = single_line(badging, "package:",
        r"package: name='([^']+)' versionCode='([1-9][0-9]{0,9})' versionName='([^']+)'(?: .*)?")
    (sdk,) = single_line(badging, "sdkVersion:", r"sdkVersion:'([0-9]+)'[ \t]*")
    (target,) = single_line(badging, "targetSdkVersion:", r"targetSdkVersion:'([0-9]+)'[ \t]*")
    (abi,) = single_line(badging, "native-code:", r"native-code: '([^']+)'[ \t]*")
    require((package, code, name, sdk, target, abi) ==
            (receipt["package"], str(receipt["versionCode"]), receipt["versionName"],
             str(receipt["minSdk"]), str(receipt["targetSdk"]), receipt["abi"]),
            "APK package/version/API/ABI mismatch")


def parse_manifest(data, ledger, now, receipt=None):
    validate_ledger(ledger)
    if receipt is not None:
        validate_receipt(receipt)
    require(integer(now) and 1 <= len(data) <= MAX_METADATA and
            all(x == 10 or 32 <= x <= 126 for x in data), "Invalid canonical manifest bytes")
    lines = data.decode("ascii").split("\n")
    require(len(lines) == len(KEYS)+1 and lines[-1] == "", "Invalid manifest line count")
    fields = {}
    for key, line in zip(KEYS, lines):
        require(line.startswith(key + "="), "Wrong canonical field order")
        fields[key] = line[len(key)+1:]
    def number(key):
        value = fields[key]
        require(re.fullmatch(r"[1-9][0-9]{0,18}", value) is not None, "Invalid canonical integer")
        n = int(value)
        require(n <= MAX_LONG, "Integer overflow")
        return n
    require(fields["schema"] == "1" and fields["channel"] == "stable" and
            fields["package"] == PACKAGE and fields["minSdk"] == "29" and fields["targetSdk"] == "31" and
            fields["abi"] == "arm64-v8a" and fields["apkVerification"] == "apksigner-api29",
            "Manifest fixed fields mismatch")
    version, seq, size, expiry = [number(k) for k in ("versionCode", "releaseSequence", "size", "expiresAt")]
    number("ciRun")
    require(seq > ledger["releaseSequence"] and size <= MAX_APK and 0 < expiry-now <= EXPIRY_LIMIT,
            "Manifest version, sequence, size or expiry rejected")
    require(version_name(fields["versionName"]) and lowercase_hex(fields["sha256"], 64) and
            fields["signerSha256"] == APK_SIGNER and lowercase_hex(fields["revision"], 40) and
            lowercase_hex(fields["sourceTree"], 40) and fields["object"] == f"za002-update-{fields['sha256']}.apk",
            "Manifest identity or immutable object mismatch")
    if receipt is not None:
        require(all(fields[key] == str(receipt[key]) for key in ARTIFACT_KEYS if key != "ciAttempt"),
                "Manifest does not match verified artifact receipt")
    admit_version(version, ledger, receipt)
    return fields


def build_manifest(receipt, ledger, release_sequence, expires_at, now):
    validate_receipt(receipt)
    require(integer(release_sequence) and integer(expires_at), "Invalid release allocation")
    values = {
        **receipt, "schema": 1, "channel": "stable", "releaseSequence": release_sequence,
        "expiresAt": expires_at, "object": f"za002-update-{receipt['sha256']}.apk",
    }
    data = "".join(f"{k}={values[k]}\n" for k in KEYS).encode("ascii")
    return data, parse_manifest(data, ledger, now, receipt=receipt)


def strict_p256_signature(data):
    # DER SEQUENCE of exactly two minimal positive P-256 INTEGERs, no trailing bytes.
    if not isinstance(data, bytes) or not 8 <= len(data) <= 72 or data[:1] != b"\x30" or data[1] != len(data)-2:
        return False
    at = 2
    for _ in range(2):
        if at+2 > len(data) or data[at] != 2:
            return False
        length = data[at+1]
        at += 2
        if not 1 <= length <= 33 or at+length > len(data):
            return False
        raw = data[at:at+length]
        if raw[0] & 0x80 or (len(raw)>1 and raw[0]==0 and not raw[1]&0x80):
            return False
        if not 1 <= int.from_bytes(raw, "big") < P256_ORDER:
            return False
        at += length
    return at == len(data)


def prepare_public(public_spki, work):
    data = read_regular(public_spki, 91)
    require(len(data)==91 and data.startswith(SPKI_PREFIX), "Expected canonical named P-256 SPKI")
    der = work / "trusted-public.der"
    private_write(der, data)
    pem = work / "trusted-public.pem"
    # Parse actual EC point, not just prefix, through the trusted local OpenSSL.
    private_write(pem, tool(["openssl", "pkey", "-pubin", "-inform", "DER", "-in", der, "-pubout"]))
    return data, pem


def verify_signature(manifest, signature, public_pem, work):
    require(strict_p256_signature(signature), "Malformed detached ECDSA signature")
    m = work / "verify-manifest.txt"
    sig = work / "verify-manifest.sig"
    private_write(m, manifest)
    private_write(sig, signature)
    tool(["openssl", "dgst", "-sha256", "-verify", public_pem, "-signature", sig, m], timeout=30)


def sign_manifest(private_key, source_checkout, trusted_der, public_pem, manifest, work):
    try:
        # A clean git status ignores excluded files. Check the actual supplied
        # source checkout as well as the script checkout before opening a key.
        lexical = Path(os.path.abspath(private_key))
        resolved = private_key.resolve(strict=True)
        checkout_roots = (ROOT, source_checkout.resolve(strict=True),
                          Path(os.path.abspath(source_checkout)))
        info = private_key.lstat()
        require(resolved == lexical and stat.S_ISREG(info.st_mode) and
                info.st_uid == os.geteuid() and info.st_nlink == 1 and
                info.st_mode & 0o077 == 0 and
                not any(lexical.is_relative_to(root) or resolved.is_relative_to(root)
                        for root in checkout_roots),
                "Private signing input must be outside both checkouts, unaliased and owner-only")
    except (OSError, RuntimeError) as exc:
        raise Rejected("Private signing input unavailable") from exc
    derived = tool(["openssl", "pkey", "-in", resolved, "-passin", "pass:", "-pubout", "-outform", "DER"])
    require(derived == trusted_der, "Publisher key does not match independently trusted SPKI")
    m = work / "sign-manifest.txt"
    private_write(m, manifest)
    signature = tool(["openssl", "dgst", "-sha256", "-sign", resolved, "-passin", "pass:", m], timeout=30)
    verify_signature(manifest, signature, public_pem, work)
    return signature


def expected_names(bundle, object_name):
    strict_directory(bundle)
    with os.scandir(bundle) as entries:
        names = set()
        for entry in entries:
            require(len(names) < 3, "Unexpected bundle entries")
            require(entry.is_file(follow_symlinks=False), "Unexpected nonregular bundle entry")
            names.add(entry.name)
    require(names == {MANIFEST_NAME, SIGNATURE_NAME, object_name}, "Bundle is not exactly the canonical trio")


def validate_bundle(*, bundle, receipt, ledger, source_checkout, build_tools, public_spki, now):
    validate_receipt(receipt)
    validate_ledger(ledger)
    verify_checkout(source_checkout, receipt)
    private_directory(bundle)
    manifest = read_regular(bundle / MANIFEST_NAME, MAX_METADATA)
    signature = read_regular(bundle / SIGNATURE_NAME, 256)
    fields = parse_manifest(manifest, ledger, now, receipt=receipt)
    expected, _ = build_manifest(receipt, ledger, int(fields["releaseSequence"]), int(fields["expiresAt"]), now)
    require(manifest == expected, "Manifest does not match independently verified receipt")
    expected_names(bundle, fields["object"])
    with tempfile.TemporaryDirectory(prefix="za002-publisher-verify-") as tmp:
        work = Path(tmp)
        _, pem = prepare_public(public_spki, work)
        verify_signature(manifest, signature, pem, work)
        copy = work / "verified.apk"
        size, digest = copy_apk(bundle / fields["object"], copy)
        verify_apk(copy, receipt, build_tools, size, digest)
        # Re-read the original object after verification to detect changes during
        # the operation; the app still verifies signed hash on every download.
        final_size, final_digest = copy_apk(bundle / fields["object"], work / "readback-again.apk")
        require((final_size, final_digest) == (size, digest), "Bundle object changed during verification")
    expected_names(bundle, fields["object"])
    require(read_regular(bundle / MANIFEST_NAME, MAX_METADATA) == manifest and
            read_regular(bundle / SIGNATURE_NAME, 256) == signature, "Metadata changed during readback")
    return fields


def stage_release(*, apk, receipt, ledger, source_checkout, build_tools, private_key,
                  public_spki, output, release_sequence, expires_at, now):
    manifest, fields = build_manifest(receipt, ledger, release_sequence, expires_at, now)
    verify_checkout(source_checkout, receipt)
    private_directory(output.parent)
    require(re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}", output.name) is not None and
            not output.resolve().is_relative_to(ROOT) and
            not output.resolve().is_relative_to(source_checkout.resolve()) and
            not os.path.lexists(output), "Output must be a new private staging directory outside checkout")
    with tempfile.TemporaryDirectory(prefix="za002-publisher-stage-", dir=output.parent) as tmp:
        work = Path(tmp)
        copied = work / "verified.apk"
        size, digest = copy_apk(apk, copied)
        verify_apk(copied, receipt, build_tools, size, digest)
        trusted_der, pem = prepare_public(public_spki, work)
        signature = sign_manifest(private_key, source_checkout, trusted_der, pem, manifest, work)
        # Exclusive directory and file creation; no overwriting or public sharing.
        # A crash/ordinary failure may leave an incomplete private stage; never publish it.
        try:
            output.mkdir(mode=0o700)
            size_out, hash_out = copy_apk(copied, output / fields["object"])
            require((size_out, hash_out) == (size, digest), "Stage object differs from verified APK")
            private_write(output / MANIFEST_NAME, manifest)
            private_write(output / SIGNATURE_NAME, signature)
        except OSError as exc:
            raise Rejected("Cannot create exclusive local stable stage") from exc
    return validate_bundle(bundle=output, receipt=receipt, ledger=ledger, source_checkout=source_checkout,
                           build_tools=build_tools, public_spki=public_spki, now=now)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="operation", required=True)
    for name in ("stage", "validate"):
        p = sub.add_parser(name)
        for arg in ("receipt", "ledger", "source-checkout", "build-tools", "public-spki"):
            p.add_argument("--"+arg, required=True, type=Path)
        if name == "stage":
            for arg in ("apk", "private-key", "output"):
                p.add_argument("--"+arg, required=True, type=Path)
            p.add_argument("--release-sequence", required=True, type=int)
            p.add_argument("--expires-at", required=True, type=int)
        else:
            p.add_argument("--bundle", required=True, type=Path)
    args = vars(parser.parse_args())
    operation = args.pop("operation")
    try:
        args["receipt"] = load_json(args["receipt"])
        args["ledger"] = load_json(args["ledger"])
        args["now"] = int(time.time())
        fields = (stage_release if operation == "stage" else validate_bundle)(**args)
        require(0 < int(fields["expiresAt"]) - int(time.time()) <= EXPIRY_LIMIT,
                "Manifest no longer fresh at completion")
    except (Rejected, OSError) as exc:
        # Do not print OS errors (paths), subprocess output, approval references or key details.
        print(f"Stable release rejected: {exc if isinstance(exc, Rejected) else 'local I/O failure'}",
              file=__import__("sys").stderr)
        return 1
    print("Offline stable bundle verified; no publication or authorization implied.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
