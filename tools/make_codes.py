#!/usr/bin/env python3
"""Generate activation codes for the EAD app.

A code has fifteen characters taken from digits, upper and lower case letters:

    EAD + <3 letters of the plan> + <6 random characters> + <6 signature characters>

The signature is an HMAC-SHA256 over the plan, the device code of the phone and
the random part, so a code only works on the device it was made for and can be
used once.

    python3 tools/make_codes.py PLUS 10 ABCD1234
    python3 tools/make_codes.py PRO 5 ABCD1234 my-own-salt

The salt has to match the one the app was built with
(-PgapgptLicenceSalt=..., default "ead-2026"). The device code is shown inside
the app on the activation screen.
"""
import hashlib
import hmac
import random
import sys

ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
PREFIX = {"FREE": "FRE", "PLUS": "PLS", "PRO": "PRO"}
DEFAULT_SALT = "ead-2026"


def base62(data, length):
    out = "".join(ALPHABET[byte % 62] for byte in data)
    return out[:length].ljust(length, "0")


def device_code(android_id, salt=DEFAULT_SALT):
    digest = hashlib.sha256(f"{salt}|device|{android_id}".encode("utf-8")).digest()
    return base62(digest, 8)


def sign(serial, tier, device, salt=DEFAULT_SALT):
    digest = hmac.new(salt.encode("utf-8"), f"{tier}|{device}|{serial}".encode("utf-8"), hashlib.sha256).digest()
    return base62(digest, 6)


def make_codes(tier, device, count=1, salt=DEFAULT_SALT):
    codes = []
    for _ in range(count):
        serial = "".join(random.choice(ALPHABET) for _ in range(6))
        codes.append(PREFIX[tier] + serial + sign(serial, tier, device, salt))
    return codes


def main(argv):
    tier = (argv[1] if len(argv) > 1 else "PRO").upper()
    count = int(argv[2]) if len(argv) > 2 else 1
    device = argv[3] if len(argv) > 3 else ""
    salt = argv[4] if len(argv) > 4 else DEFAULT_SALT
    if tier not in PREFIX:
        raise SystemExit("tier must be FREE, PLUS or PRO")
    if len(device) != 8:
        raise SystemExit("the device code of the phone (8 characters) is required")
    for code in make_codes(tier, device, count, salt):
        print(code)


if __name__ == "__main__":
    main(sys.argv)
