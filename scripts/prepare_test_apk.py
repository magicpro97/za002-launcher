#!/usr/bin/env python3
"""Encrypt the APK from a successfully built, exact-source PR test candidate."""
import argparse
import base64
import binascii
import hashlib
import json
import re
import shutil
import subprocess
import tempfile
import zipfile
from pathlib import Path

PACKAGE = "com.magicpro97.za002launcher"


def checked_output(command, cwd):
    return subprocess.check_output([str(arg) for arg in command], cwd=cwd, text=True).strip()


def git(repo, *args):
    return checked_output(["git", *args], repo)


def sdk_tools(sdk):
    root = sdk / "build-tools"
    candidates = [
        path for path in root.iterdir()
        if re.fullmatch(r"\d+(?:\.\d+)+", path.name)
        and (path / "apksigner").is_file()
    ]
    if not candidates:
        raise ValueError("No complete installed Android SDK build-tools directory")
    return max(candidates, key=lambda path: tuple(map(int, path.name.split("."))))


def apk_analyzer(sdk):
    root = sdk / "cmdline-tools"
    latest = root / "latest" / "bin" / "apkanalyzer"
    if latest.is_file():
        return latest
    candidates = [
        path for path in root.iterdir()
        if re.fullmatch(r"\d+(?:\.\d+)*", path.name)
        and (path / "bin" / "apkanalyzer").is_file()
    ] if root.is_dir() else []
    if not candidates:
        raise ValueError("Android SDK command-line APK Analyzer is unavailable")
    return max(candidates, key=lambda path: tuple(map(int, path.name.split(".")))) / "bin" / "apkanalyzer"


def sdk_output(command, cwd, label):
    try:
        return subprocess.check_output([str(arg) for arg in command], cwd=cwd,
                                       text=True, stderr=subprocess.PIPE).strip()
    except (OSError, subprocess.CalledProcessError) as exc:
        raise ValueError(f"Android SDK {label} command failed") from exc


def manifest_metadata(sdk, apk, repo):
    analyzer = apk_analyzer(sdk)
    values = {}
    validators = {
        "application-id": r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+",
        "version-code": r"[0-9]{1,10}",
        "version-name": r"[0-9]+(?:\.[0-9]+){1,3}",
        "min-sdk": r"[0-9]{1,3}",
        "target-sdk": r"[0-9]{1,3}",
    }
    for attribute, pattern in validators.items():
        value = sdk_output([analyzer, "manifest", attribute, apk], repo, attribute)
        # Official manifest subcommands return a single scalar. Do not accept multiple
        # or conflicting values, arbitrary diagnostics, or a guessed SDK default.
        if len(value) > 128 or not re.fullmatch(pattern, value):
            raise ValueError(f"APK Analyzer {attribute}: missing, ambiguous or invalid scalar")
        values[attribute] = value
    # All values above are bounded, public build metadata; no manifest dump or keys.
    print("Verified APK metadata: " + " ".join(f"{key}={value}" for key, value in values.items()))
    return values


def native_abis(apk):
    # APK is a ZIP. Inspect actual packaged native entries, not a variable human badging line.
    try:
        with zipfile.ZipFile(apk) as archive:
            entries = archive.infolist()
            if len(entries) > 100_000:
                raise ValueError("APK contains too many entries to validate native ABI")
            abis = set()
            for entry in entries:
                if not entry.filename.startswith("lib/") or entry.is_dir():
                    continue
                parts = entry.filename.split("/")
                if (len(parts) < 3 or not re.fullmatch(r"[A-Za-z0-9_-]{1,32}", parts[1])
                        or any(part in {"", ".", ".."} or "\\" in part for part in parts[2:])):
                    raise ValueError("APK native ABI path is malformed")
                abis.add(parts[1])
            return abis
    except zipfile.BadZipFile as exc:
        raise ValueError("APK has invalid ZIP structure") from exc


def signer_sha256(cert_info):
    """Derive exactly one signer fingerprint from verified apksigner PEM output."""
    if len(cert_info) > 128 * 1024:
        raise ValueError("APK signer output exceeds size bound")
    begin = "-----BEGIN CERTIFICATE-----"
    end = "-----END CERTIFICATE-----"
    # Zero PEM blocks is an output-format limitation, not proof of an unsigned APK.
    # The caller already performed mandatory cryptographic verification.
    if begin not in cert_info and end not in cert_info:
        return None
    blocks = re.findall(
        r"-----BEGIN CERTIFICATE-----\s+([A-Za-z0-9+/=\s]+?)\s+-----END CERTIFICATE-----",
        cert_info,
    )
    if len(blocks) != 1 or cert_info.count(begin) != 1 or cert_info.count(end) != 1:
        raise ValueError("Expected exactly one complete verified APK signer PEM certificate")
    encoded = "".join(blocks[0].split())
    try:
        der = base64.b64decode(encoded, validate=True)
    except binascii.Error as exc:
        raise ValueError("Malformed APK signer PEM base64") from exc
    if not der or len(der) > MAX_CERT_BYTES or base64.b64encode(der).decode("ascii") != encoded:
        raise ValueError("APK signer certificate encoding or size mismatch")
    with tempfile.TemporaryDirectory(prefix="za002-signer-") as temporary:
        path = Path(temporary) / "signer.der"
        path.write_bytes(der)
        if openssl("x509", "-inform", "DER", "-in", path, "-outform", "DER") != der:
            raise ValueError("APK signer must be exactly one canonical DER certificate")
    return hashlib.sha256(der).hexdigest()


def prepare(repo, head, sdk, out, minimum_version_code=1):
    if not re.fullmatch(r"[0-9a-f]{40}", head):
        raise ValueError("Expected exact PR head SHA")
    tested = git(repo, "rev-parse", "HEAD")
    tested_tree = git(repo, "rev-parse", "HEAD^{tree}")
    head_tree = git(repo, "rev-parse", f"{head}^{{tree}}")
    if tested_tree != head_tree:
        raise ValueError("Tested merge tree does not match exact PR head; no APK delivered")
    try:
        git(repo, "merge-base", "--is-ancestor", head, tested)
    except subprocess.CalledProcessError as exc:
        raise ValueError("PR head is not an ancestor of the tested checkout") from exc
    if git(repo, "status", "--porcelain", "--untracked-files=no"):
        raise ValueError("Tracked source changed during build")
    short = git(repo, "rev-parse", "--short=7", "HEAD")
    version_code = git(repo, "rev-list", "--count", "HEAD")
    if not isinstance(minimum_version_code, int) or not 1 <= minimum_version_code <= 2_100_000_000 or int(version_code) < minimum_version_code:
        raise ValueError("APK source below minimum test delivery version")

    apks = sorted((repo / "app/build/outputs/apk/release").glob("*.apk"))
    if len(apks) != 1:
        raise ValueError("Expected exactly one optimized release-variant candidate APK")
    apk = apks[0]
    if apk.is_symlink() or not apk.is_file() or not apk.name.endswith(f"-arm64-v8a-release-{short}.apk"):
        raise ValueError("APK name does not match tested revision and expected variant")

    package = manifest_metadata(sdk, apk, repo)
    if package["application-id"] != PACKAGE or package["version-code"] != version_code:
        raise ValueError("APK package/versionCode does not match tested source")
    if apk.name != f"za002-launcher-v{package['version-name']}-arm64-v8a-release-{short}.apk":
        raise ValueError("APK filename/versionName mismatch")
    if package["min-sdk"] != "29" or package["target-sdk"] != "31":
        raise ValueError(f"APK SDK mismatch: min-sdk={package['min-sdk']} target-sdk={package['target-sdk']}; expected 29/31")
    abis = native_abis(apk)
    if abis != {"arm64-v8a"}:
        raise ValueError(f"APK native ABI mismatch: found {', '.join(sorted(abis)[:8]) or 'none'}; expected arm64-v8a")
    print("Verified APK native ABI: arm64-v8a")

    tools = sdk_tools(sdk)
    # Mandatory API29 signature verification must pass independently of output format.
    verify = [tools / "apksigner", "verify", "--min-sdk-version", "29"]
    sdk_output([*verify, apk], repo, "apksigner verify")
    try:
        cert_info = sdk_output([*verify, "--print-certs", "--print-certs-pem", apk],
                               repo, "apksigner PEM")
    except ValueError:
        # Older CLI versions may lack PEM mode. No digest is guessed from console labels.
        # Only the encrypted intermediate may be staged; release/delivery requires a
        # separate local extraction and successful single-signer verification.
        cert_info = ""
    signer = signer_sha256(cert_info)
    status = "verified_single_pem" if signer else "needs_local_cert_extract"
    print(f"Verified APK cryptographic signature for API29; signer metadata: {status}")
    with apk.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()

    # No output is staged until all provenance/signature checks pass.
    out.mkdir(parents=True, exist_ok=False)
    shutil.copyfile(apk, out / apk.name)
    with (out / apk.name).open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != digest:
            raise ValueError("Staged APK SHA-256 mismatch")
    metadata = {
        "test_only": True,
        "pr_head_commit": head,
        "tested_commit": tested,
        "source_tree": tested_tree,
        "apk_filename": apk.name,
        "apk_sha256": digest,
        "package": PACKAGE,
        "version_code": int(version_code),
        "version_name": package["version-name"],
        "min_sdk": int(package["min-sdk"]),
        "target_sdk": int(package["target-sdk"]),
        "native_abis": sorted(abis),
        "signer_certificate_sha256": signer,
        "signer_verification_status": status,
        "signing": "Existing project debug signing configuration on ephemeral CI runner; upgrade compatibility unverified.",
        "variant": "arm64-v8a optimized release-variant test candidate",
        "physical_evidence": "Not established by CI. Not a release or installation authorization.",
    }
    (out / "manifest.json").write_text(json.dumps(metadata, indent=2) + "\n")
    (out / "SHA256SUMS").write_text(f"{digest}  {apk.name}\n")


MAX_CERT_BYTES = 16 * 1024
MAX_ARCHIVE_BYTES = 256 * 1024 * 1024
OPT_IN = "<!-- Test APK artifact: YES -->"
RECIPIENT_PREFIX = "<!-- Test APK recipient:"
RECIPIENT = re.compile(r"<!-- Test APK recipient: ([0-9a-f]{64}) ([A-Za-z0-9+/]+={0,2}) -->")


def read_recipient(event_path, head):
    event = json.loads(event_path.read_text())
    pr = event["pull_request"]
    if pr["head"]["sha"] != head or pr["head"]["repo"]["full_name"] != event["repository"]["full_name"]:
        raise ValueError("Recipient requires the exact same-repository PR context")
    body = pr.get("body") or ""
    if len(body) > 65_536 or body.count("<!-- Test APK artifact:") != 1 or body.count(RECIPIENT_PREFIX) != 1:
        raise ValueError("Expected one explicit artifact opt-in and one recipient marker")
    lines = body.splitlines()
    if OPT_IN not in lines:
        raise ValueError("Missing explicit artifact opt-in")
    markers = [RECIPIENT.fullmatch(line) for line in lines if line.startswith(RECIPIENT_PREFIX)]
    if len(markers) != 1 or markers[0] is None:
        raise ValueError("Malformed recipient marker")
    fingerprint, encoded = markers[0].groups()
    if len(encoded) > 4 * ((MAX_CERT_BYTES + 2) // 3):
        raise ValueError("Recipient certificate exceeds size bound")
    try:
        cert = base64.b64decode(encoded, validate=True)
    except binascii.Error as exc:
        raise ValueError("Invalid recipient certificate base64") from exc
    if (not cert or len(cert) > MAX_CERT_BYTES
            or base64.b64encode(cert).decode("ascii") != encoded
            or hashlib.sha256(cert).hexdigest() != fingerprint):
        raise ValueError("Recipient certificate fingerprint or encoding mismatch")
    return cert


def openssl(*args):
    # Captured output only, no shell, no recipient certificate/subject/error text in CI logs.
    try:
        result = subprocess.run(["openssl", *map(str, args)], check=True, capture_output=True)
    except (subprocess.CalledProcessError, OSError) as exc:
        raise ValueError("OpenSSL recipient validation or archive encryption failed") from exc
    return result.stdout


def validate_recipient(cert, work):
    der_path = work / "recipient.der"
    der_path.write_bytes(cert)
    if openssl("x509", "-inform", "DER", "-in", der_path, "-outform", "DER") != cert:
        raise ValueError("Recipient must be exactly one canonical DER certificate")
    cert_text = openssl("x509", "-inform", "DER", "-in", der_path, "-noout", "-text").decode("ascii", "replace")
    algorithm = re.search(r"^\s*Public Key Algorithm: (.+)$", cert_text, re.MULTILINE)
    bits = re.search(r"^\s*Public-Key: \((\d+) bit\)$", cert_text, re.MULTILINE)
    if not algorithm or algorithm.group(1) != "rsaEncryption" or not bits or int(bits.group(1)) < 2048:
        raise ValueError("Recipient must use RSA encryption with at least 2048 bits")
    pem_path = work / "recipient.pem"
    pem_path.write_bytes(openssl("x509", "-inform", "DER", "-in", der_path, "-outform", "PEM"))
    # Explicit offline trust only in the opt-in fingerprint-pinned self-signed certificate.
    # verify checks validity (both notBefore/notAfter) and its self signature.
    openssl("verify", "-check_ss_sig", "-purpose", "any", "-CAfile", pem_path,
            "-no-CApath", "-no-CAstore", pem_path)
    return pem_path


def make_zip(stage, archive):
    files = sorted(stage.iterdir())
    if len(files) != 3 or {p.name for p in files if p.suffix != ".apk"} != {"manifest.json", "SHA256SUMS"}:
        raise ValueError("Unexpected files in staged artifact")
    if any(p.is_symlink() or not p.is_file() for p in files) or sum(p.stat().st_size for p in files) > MAX_ARCHIVE_BYTES:
        raise ValueError("Artifact input is not a bounded set of regular files")
    with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_STORED) as output:
        for file in files:
            info = zipfile.ZipInfo(file.name, date_time=(1980, 1, 1, 0, 0, 0))
            info.create_system = 3
            info.external_attr = 0o100600 << 16
            with file.open("rb") as source, output.open(info, "w") as member:
                shutil.copyfileobj(source, member)


def stage_encrypted(repo, head, sdk, event_path, out, minimum_version_code=1):
    if out.suffix != ".cms" or out.exists() or out.is_symlink():
        raise ValueError("Expected a new ciphertext-only .cms output path")
    cert = read_recipient(event_path, head)
    # Plaintext staging and ZIP live only in this private temporary directory and are removed
    # on success or exception. The original Gradle build product stays in its normal directory.
    with tempfile.TemporaryDirectory(prefix="za002-test-plain-", dir=out.parent) as temporary:
        work = Path(temporary)
        recipient = validate_recipient(cert, work)
        stage = work / "stage"
        prepare(repo, head, sdk, stage, minimum_version_code=minimum_version_code)
        metadata_path = stage / "manifest.json"
        metadata = json.loads(metadata_path.read_text())
        metadata["recipient_certificate_sha256"] = hashlib.sha256(cert).hexdigest()
        metadata_path.write_text(json.dumps(metadata, indent=2) + "\n")
        archive = work / "candidate.zip"
        make_zip(stage, archive)
        ciphertext = work / "candidate.cms"
        openssl("cms", "-encrypt", "-binary", "-aes-256-gcm", "-in", archive,
                "-outform", "DER", "-out", ciphertext, recipient)
        if not ciphertext.is_file() or ciphertext.stat().st_size <= 0:
            raise ValueError("No encrypted artifact produced")
        ciphertext.replace(out)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--head-sha", required=True)
    parser.add_argument("--sdk", type=Path, required=True)
    parser.add_argument("--event", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--minimum-version-code", type=int, default=1)
    args = parser.parse_args()
    stage_encrypted(Path.cwd(), args.head_sha, args.sdk, args.event, args.out, args.minimum_version_code)


if __name__ == "__main__":
    main()
