#!/usr/bin/env python3
"""Generate activation codes for the EAD app.

The app validates a code with a two character checksum over its serial, so no
list of codes has to be kept inside the app. Build the app with the same salt
that is used here, for example:

    gradle assembleDebug -PgapgptLicenceSalt=ead-2026

Usage:
    python3 tools/make_codes.py PLUS 10            # ten plus codes
    python3 tools/make_codes.py PRO 1 my-own-salt  # a code with a custom salt
"""
import hashlib
import random
import sys

ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
DEFAULT_SALT = "ead-2026"


def checksum(serial, tier, salt=DEFAULT_SALT):
    digest = hashlib.sha256(f"{salt}|{tier}|{serial}".encode("utf-8")).digest()
    first = ((digest[0] << 8) | digest[1]) % 32
    second = ((digest[2] << 8) | digest[3]) % 32
    return ALPHABET[first] + ALPHABET[second]


def make_codes(tier, count=1, salt=DEFAULT_SALT):
    codes = []
    for _ in range(count):
        serial = "".join(random.choice(ALPHABET) for _ in range(8))
        codes.append(f"EAD-{tier}-{serial}-{checksum(serial, tier, salt)}")
    return codes


def main(argv):
    tier = (argv[1] if len(argv) > 1 else "PRO").upper()
    count = int(argv[2]) if len(argv) > 2 else 1
    salt = argv[3] if len(argv) > 3 else DEFAULT_SALT
    if tier not in ("FREE", "PLUS", "PRO"):
        raise SystemExit("tier must be FREE, PLUS or PRO")
    for code in make_codes(tier, count, salt):
        print(code)


if __name__ == "__main__":
    main(sys.argv)
