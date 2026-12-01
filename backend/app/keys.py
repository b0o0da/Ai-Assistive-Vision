"""Per-install API keys (TD-005): format, hashing and a small CLI to issue them.

A key is `avn_` + 32 random bytes in base64url without padding (47 characters). The server
keeps only the SHA-256 hex digest of each key, in APP_API_KEY_HASHES; the raw key is shown
once when issued, entered on the phone and never stored, logged or committed.

    python -m app.keys new          # print a new key and its hash
    python -m app.keys hash         # read a key from stdin, print its hash
"""

import base64
import hashlib
import re
import secrets
import sys

KEY_PREFIX = "avn_"
KEY_PATTERN = re.compile(r"^avn_[A-Za-z0-9_-]{43}$")
HASH_PATTERN = re.compile(r"^[0-9a-f]{64}$")


def new_key() -> str:
    return KEY_PREFIX + base64.urlsafe_b64encode(secrets.token_bytes(32)).rstrip(b"=").decode()


def is_well_formed(key: str) -> bool:
    return bool(KEY_PATTERN.match(key))


def hash_key(key: str) -> str:
    return hashlib.sha256(key.encode("utf-8")).hexdigest()


def key_id(digest: str) -> str:
    """Short, non-secret id for logs: the first 8 hex chars of the hash, never the key."""
    return digest[:8]


def main(argv: list[str]) -> int:
    command = argv[1] if len(argv) > 1 else ""
    if command == "new":
        key = new_key()
        print(f"key (enter it on the phone, then forget it): {key}")
        print(f"hash (append to APP_API_KEY_HASHES):          {hash_key(key)}")
        return 0
    if command == "hash":
        key = sys.stdin.readline().strip()
        if not is_well_formed(key):
            print("Not an AVN key (expected avn_ + 43 base64url characters).", file=sys.stderr)
            return 1
        print(hash_key(key))
        return 0
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
