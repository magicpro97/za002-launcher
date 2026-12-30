#!/usr/bin/env python3
"""Protected non-release publisher key correspondence proof; fixed challenge only."""
from __future__ import annotations

import base64
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
REPOSITORY = "magicpro97/za002-launcher"
WORKFLOW_REF = REPOSITORY + "/.github/workflows/protected-update-key-proof.yml@refs/heads/main"
PIN_SHA256 = "1552fa100bc8dfbb00c28a76077de3eeda60318cccd8c7d754ae501faf742e1a"
SPKI_PREFIX = bytes.fromhex("3059301306072a8648ce3d020106082a8648ce3d03010703420004")
CHALLENGE = b"ZA002-PUBLISHER-KEY-CORRESPONDENCE-PROOF-V1\x00NON-RELEASE\x00"
SECRET_NAME = "ZA002_UPDATE_SIGNING_KEY_PEM"
TOKEN_NAME = "ZA002_PROOF_GITHUB_TOKEN"
MAX_PEM = 4096
MAX_API = 128 * 1024
MAX_TOOL_OUTPUT = 16 * 1024


class Rejected(ValueError):
    """All messages are generic; never include actual secret, signature, API or path data."""


def require(ok, message):
    if not ok:
        raise Rejected(message)


def hex40(value):
    return isinstance(value, str) and re.fullmatch(r"[a-f0-9]{40}", value) is not None


def run_tool(args, timeout=20):
    # Do not forward any environment token/key/CI credentials to child tools.
    env = {k: os.environ[k] for k in ("PATH",) if k in os.environ}
    env.update({"LC_ALL": "C", "LANG": "C", "GIT_TERMINAL_PROMPT": "0"})
    try:
        r = subprocess.run([str(x) for x in args], stdin=subprocess.DEVNULL,
                           stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                           env=env, timeout=timeout, check=False)
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise Rejected("Local proof tool unavailable or timed out") from exc
    require(r.returncode == 0 and len(r.stdout) <= MAX_TOOL_OUTPUT, "Local proof tool failed")
    return r.stdout


def bounded_regular(path, cap):
    try:
        fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    except OSError as exc:
        raise Rejected("Required local input unavailable") from exc
    with os.fdopen(fd, "rb") as stream:
        info = os.fstat(stream.fileno())
        require(stat.S_ISREG(info.st_mode) and 0 < info.st_size <= cap, "Local input outside bounds")
        data = stream.read(cap+1)
        require(len(data) == info.st_size and stream.read(1) == b"", "Local input changed")
        return data


def read_pin(checkout):
    source = bounded_regular(checkout / "app/build.gradle.kts", 128 * 1024).decode("utf-8")
    lines = re.findall(r'^val pinnedUpdatePublisherPublicSpki = "([A-Za-z0-9+/]{122}==)"$', source, re.M)
    require(len(lines) == 1, "Expected exactly one checked-in public pin")
    validate_pin(lines[0], PIN_SHA256)
    return lines[0]


def validate_pin(pin, fingerprint):
    require(type(pin) is str and re.fullmatch(r"[A-Za-z0-9+/]{122}==", pin) is not None,
            "Invalid public pin syntax")
    try:
        raw = base64.b64decode(pin, validate=True)
    except ValueError as exc:
        raise Rejected("Invalid public pin encoding") from exc
    require(len(raw)==91 and raw.startswith(SPKI_PREFIX) and
            base64.b64encode(raw).decode("ascii")==pin and
            hashlib.sha256(raw).hexdigest()==fingerprint, "Public pin identity mismatch")
    return raw


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise Rejected("Unexpected GitHub API redirect")


def live_api(token):
    require(isinstance(token, str) and 1 <= len(token) <= 1024 and
            re.fullmatch(r"[A-Za-z0-9_-]+", token), "Missing read-only workflow token")
    opener = urllib.request.build_opener(NoRedirect())
    def read(path):
        # The caller can only request these fixed repository identity endpoints.
        require(path == "/git/ref/heads/main" or
                re.fullmatch(r"/git/commits/[a-f0-9]{40}", path), "Unexpected API path")
        url = "https://api.github.com/repos/" + REPOSITORY + path
        request = urllib.request.Request(url, headers={
            "Authorization": "Bearer " + token,
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
            "User-Agent": "ZA002-protected-key-proof",
        })
        try:
            with opener.open(request, timeout=10) as response:
                require(response.status == 200 and response.geturl() == url, "Unexpected GitHub API response")
                data = response.read(MAX_API+1)
                require(0 < len(data) <= MAX_API, "GitHub API response outside bounds")
                return json.loads(data)
        except (OSError, ValueError, urllib.error.URLError) as exc:
            raise Rejected("Cannot verify live canonical main identity") from exc
    return read


def verify_guard(env, checkout, api):
    sha = env.get("GITHUB_SHA")
    require(env.get("GITHUB_REPOSITORY")==REPOSITORY and env.get("GITHUB_REF")=="refs/heads/main" and
            env.get("GITHUB_EVENT_NAME")=="workflow_dispatch" and hex40(sha) and
            env.get("GITHUB_WORKFLOW_SHA")==sha and env.get("GITHUB_WORKFLOW_REF")==WORKFLOW_REF,
            "Not a canonical main proof dispatch")
    try:
        event_path = Path(env["GITHUB_EVENT_PATH"])
        event = json.loads(bounded_regular(event_path, MAX_API))
        require(type(event) is dict and event.get("ref") in ("main","refs/heads/main") and
                event.get("inputs") in (None,{}) and
                event.get("repository",{}).get("full_name")==REPOSITORY and
                event.get("repository",{}).get("default_branch")=="main", "Unexpected dispatch context")
    except (KeyError, AttributeError, TypeError, ValueError) as exc:
        raise Rejected("Invalid dispatch context") from exc
    def git(*args):
        return run_tool(["git","-C",checkout,*args], timeout=20).strip()
    require(git("rev-parse","HEAD").decode("ascii")==sha and
            not git("status","--porcelain=v1","--untracked-files=normal"), "Checkout is not exact and clean")
    tree = git("rev-parse","HEAD^{tree}").decode("ascii")
    require(hex40(tree), "Invalid local source tree")
    def current_ref(ref):
        return type(ref) is dict and ref.get("ref")=="refs/heads/main" and type(ref.get("object")) is dict and \
            ref["object"].get("type")=="commit" and ref["object"].get("sha")==sha
    require(current_ref(api("/git/ref/heads/main")), "Live main changed")
    commit = api("/git/commits/"+sha)
    require(type(commit) is dict and commit.get("sha")==sha and type(commit.get("tree")) is dict and
            commit["tree"].get("sha")==tree, "Live source tree changed")
    require(current_ref(api("/git/ref/heads/main")), "Live main changed during verification")
    return sha


def validate_pem(pem):
    require(type(pem) is str and 0 < len(pem) <= MAX_PEM and "\r" not in pem,
            "Invalid protected PEM shape")
    m = re.fullmatch(r"-----BEGIN (EC PRIVATE KEY|PRIVATE KEY)-----\n([A-Za-z0-9+/=\n]+)\n-----END \1-----\n?", pem)
    require(m is not None, "Expected exactly one unencrypted private PEM block")
    lines = m.group(2).split("\n")
    require(all(len(line)==64 and "=" not in line for line in lines[:-1]) and
            0 < len(lines[-1]) <= 64, "Invalid protected PEM body")
    encoded = "".join(lines)
    try:
        decoded = base64.b64decode(encoded,validate=True)
    except ValueError as exc:
        raise Rejected("Invalid protected PEM encoding") from exc
    require(bool(decoded) and base64.b64encode(decoded).decode("ascii")==encoded, "Invalid protected PEM encoding")
    # No decoded/private bytes are printed, copied outside work or returned.
    return pem.encode("ascii")


def write_private(path, data):
    fd = os.open(path, os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW, 0o600)
    with os.fdopen(fd,"wb") as stream:
        stream.write(data)
        stream.flush()


def prove_key(pem, pin, fingerprint, checkout, temp_parent, runner=run_tool):
    der = validate_pin(pin,fingerprint)
    private = validate_pem(pem)
    parent = temp_parent.resolve(strict=True)
    require(parent.is_dir() and not parent.is_relative_to(checkout.resolve(strict=True)),
            "Proof temporary parent must be outside checkout")
    with tempfile.TemporaryDirectory(prefix="za002-key-proof-", dir=parent) as temp:
        work = Path(temp)
        require(stat.S_IMODE(work.stat().st_mode)&0o077==0, "Proof work directory not private")
        private_path = work/"private.pem"
        pin_path = work/"public.der"
        public_pem = work/"public.pem"
        challenge = work/"challenge.bin"
        sig = work/"challenge.sig"
        write_private(private_path,private)
        write_private(pin_path,der)
        runner(["openssl","pkey","-pubin","-inform","DER","-in",pin_path,"-pubcheck","-noout"])
        runner(["openssl","pkey","-in",private_path,"-passin","pass:","-check","-noout"])
        derived = runner(["openssl","pkey","-in",private_path,"-passin","pass:","-pubout","-outform","DER"])
        require(derived==der, "Protected key does not correspond to approved public pin")
        write_private(public_pem,runner(["openssl","pkey","-pubin","-inform","DER","-in",pin_path,"-pubout"]))
        write_private(challenge,CHALLENGE)
        # Fixed binary nonmanifest challenge only; detached response never leaves private work.
        signature = runner(["openssl","dgst","-sha256","-sign",private_path,"-passin","pass:",challenge])
        require(8 <= len(signature) <= 72, "Unexpected proof signature")
        write_private(sig,signature)
        runner(["openssl","dgst","-sha256","-verify",public_pem,"-signature",sig,challenge])
    return fingerprint


def main():
    try:
        require(len(sys.argv)==2 and sys.argv[1] in ("guard","prove"), "Unexpected proof command")
        mode = sys.argv[1]
        # Consume only the read-only workflow token for guard. The private PEM is
        # not accessed until guard has freshly succeeded in the final proof step.
        token = os.environ.pop(TOKEN_NAME,None)
        verify_guard(os.environ,ROOT,live_api(token))
        if mode == "guard":
            print("PASS canonical current main")
            return 0
        pin = read_pin(ROOT)
        pem = os.environ.pop(SECRET_NAME,None)
        fingerprint = prove_key(pem,pin,PIN_SHA256,ROOT,Path(tempfile.gettempdir()))
        print("PASS public fingerprint "+fingerprint)
        return 0
    except (Rejected, OSError, UnicodeError, ValueError, AttributeError, TypeError, RuntimeError):
        # Never print exceptions, paths, tool output, tokens, PEM or signatures.
        os.environ.pop(SECRET_NAME,None)
        print("REJECTED protected key proof",file=sys.stderr)
        return 1


if __name__=="__main__":
    raise SystemExit(main())
