#!/usr/bin/env python3
"""CI only: turn the API-key secrets into the local.properties that app/build.gradle.kts reads.

A missing secret becomes an empty property, which is the documented keyless build. Only names are
printed, never values.
"""
from __future__ import annotations

import os
import pathlib
import re
import sys

# Repository secret / BuildConfig field -> local.properties name.
KEYS = {
    "VIETMAP_APIKEY": "vietmap.apikey",
    "GOONG_APIKEY": "goong.apikey",
    "TOMTOM_APIKEY": "tomtom.apikey",
}
# The value lands in a .properties file, a Kotlin/Java string literal and a URL query unescaped.
SAFE_VALUE = re.compile(r"[A-Za-z0-9._~-]*")


def main(env, path: pathlib.Path) -> int:
    values = {name: env.get(name, "").strip() for name in KEYS}
    bad = [name for name, value in values.items() if not SAFE_VALUE.fullmatch(value)]
    if bad:
        print(f"Unexpected characters in secret: {', '.join(bad)}. Re-enter the key alone.", file=sys.stderr)
        return 1
    try:
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    except FileExistsError:
        print(f"{path.name} already exists; refusing to overwrite it.", file=sys.stderr)
        return 1
    with os.fdopen(fd, "w") as output:
        output.writelines(f"{prop}={values[name]}\n" for name, prop in KEYS.items())
    for name, value in values.items():
        print(f"{name}: {'set' if value else 'not set'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(os.environ, pathlib.Path(__file__).resolve().parents[1] / "local.properties"))
