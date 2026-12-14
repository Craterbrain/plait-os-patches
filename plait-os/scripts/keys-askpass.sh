#!/bin/sh
# SSH_ASKPASS helper: hands ssh-keygen the passphrase of the release signing key (id_ed25519, encrypted with the same
# passphrase as the other keys) from keys.pass, so signing the install zip needs no terminal. Never prints it anywhere
# else: ssh-keygen reads it from this program's stdout.
exec cat "${KEYS:-$HOME/plait-keys/husky}/keys.pass"
