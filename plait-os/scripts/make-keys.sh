#!/usr/bin/env bash
# Creates a new PlaitOS key set in GrapheneOS's layout, the way its build guide and development/tools/make_key do,
# without prompts:
#
#   <name>.pk8 + <name>.x509.pem  for every key in script/common.sh signing_keys (RSA 4096, cert valid 10000 days)
#   avb.pem + avb_pkmd.bin         the verified boot key (RSA 4096) and its public key metadata (for avb_custom_key)
#   id_ed25519 + id_ed25519.pub    the release signing key for install zips (ssh-keygen -Y sign, "factory images")
#   keys.pass                      a new random passphrase (mode 600) that encrypts all of the above (scrypt)
#
#   scripts/make-keys.sh DIR [CN] [SIGNER_ID]    e.g. scripts/make-keys.sh ~/plait-keys/husky-public
#
# The passphrase goes to openssl and Python through the environment, never on a command line, and is never printed.
# Nothing unencrypted is written to disk: plain keys exist only in /dev/shm while this runs. Refuses an existing DIR.
set -euo pipefail

SRC="${SRC:-$HOME/grapheneos-2026100600}"
DIR="${1:?usage: make-keys.sh DIR [CN] [SIGNER_ID]}"
CN="${2:-PlaitOS}"
SIGNER_ID="${3:-plaitos-release}"

die() { echo "error: $*" >&2; exit 1; }
[ ! -e "$DIR" ] || die "$DIR already exists: never overwriting keys"
[ -f "$SRC/script/common.sh" ] || die "no GrapheneOS tree at $SRC"
command -v openssl >/dev/null || die "openssl not found"
python3 -c 'import cryptography' 2>/dev/null || die "python3 cryptography module not found"

# The same key list generate-release.sh signs with
# shellcheck disable=SC1091
signing_keys=($(bash -c "source '$SRC/script/common.sh' >/dev/null 2>&1; echo \${signing_keys[@]}"))
[ "${#signing_keys[@]}" -ge 9 ] || die "could not read signing_keys from $SRC/script/common.sh"

umask 077
tmp="$(mktemp -d /dev/shm/plait-make-keys.XXXXXX)"
trap 'rm -rf "$tmp"' EXIT
out="$tmp/out"; mkdir "$out"

password="$(openssl rand -base64 33 | tr -d '\n')"
export password
printf '%s\n' "$password" > "$out/keys.pass"

for key in "${signing_keys[@]}"; do
  openssl genrsa -f4 -out "$tmp/$key.key" 4096 2>/dev/null
  openssl req -new -x509 -sha256 -key "$tmp/$key.key" -out "$out/$key.x509.pem" -days 10000 -subj "/CN=$CN/"
  openssl pkcs8 -in "$tmp/$key.key" -topk8 -outform DER -out "$out/$key.pk8" -passout env:password -scrypt
  echo "made $key"
done

openssl genrsa -out "$tmp/avb.key" 4096 2>/dev/null
python3 "$SRC/external/avb/avbtool.py" extract_public_key --key "$tmp/avb.key" --output "$out/avb_pkmd.bin"
openssl pkcs8 -topk8 -in "$tmp/avb.key" -out "$out/avb.pem" -passout env:password -scrypt
echo "made avb"

python3 -I - "$out" "$SIGNER_ID" <<'PY'
import os, sys
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
from cryptography.hazmat.primitives import serialization as s
out, ident = sys.argv[1], sys.argv[2]
k = Ed25519PrivateKey.generate()
pw = os.environ["password"].encode()
with open(os.path.join(out, "id_ed25519"), "wb") as f:
    f.write(k.private_bytes(s.Encoding.PEM, s.PrivateFormat.OpenSSH, s.BestAvailableEncryption(pw)))
pub = k.public_key().public_bytes(s.Encoding.OpenSSH, s.PublicFormat.OpenSSH).decode()
with open(os.path.join(out, "id_ed25519.pub"), "w") as f:
    f.write(pub + " " + ident + "\n")
PY
echo "made id_ed25519"
unset password

# The new set must open with GrapheneOS's own tool, like build-rom.sh's preflight checks
chk="$tmp/check"; mkdir "$chk"; cp "$out"/* "$chk"/
( password="$(cat "$out/keys.pass")" "$SRC/script/decrypt-keys" "$chk" >/dev/null 2>&1 ) || die "the new keys do not decrypt"

mkdir -p "$(dirname "$DIR")"
mv "$out" "$DIR"
chmod 700 "$DIR"; chmod 600 "$DIR"/*
echo
echo "Key set in $DIR (CN=$CN). Back it up offline: without it you can never update phones that trust it."
echo "AVB key hash (the boot screen ID): $(sha256sum < "$DIR/avb_pkmd.bin" | cut -d' ' -f1)"
echo "allowed_signers line:              $SIGNER_ID $(cut -d' ' -f1-2 "$DIR/id_ed25519.pub")"
