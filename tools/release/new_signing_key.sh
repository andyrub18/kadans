#!/usr/bin/env bash
# Makes the key that signs Kadans' apt and dnf repositories, and gives it to GitHub (docs/DEPLOYMENT.md → The Linux
# update channels). Run by the owner, on their computer, in a terminal:
#
#     bash tools/release/new_signing_key.sh
#
# The passphrase is made here and has to be pasted back from where it was saved; the backup file is then opened with it,
# as a release will, before anything reaches GitHub or the repository. A key made earlier is set aside, never deleted.
set -euo pipefail

repo=$(cd "$(dirname "$0")/../.." && pwd)
folder="${KADANS_KEYS:-$HOME/.kadans}"
home="$folder/linux-signing"
backup="$folder/linux-signing-key.asc"
public="${KADANS_PUBLIC_KEY:-$repo/clients/app/desktopApp/linux/kadans.asc}"
umask 077

cd "$repo"
gh secret list --env release >/dev/null || { echo "GitHub's 'release' environment does not answer: gh auth status"; exit 1; }

scratch=$(mktemp -d)
trap 'gpgconf --homedir "$scratch" --kill all 2>/dev/null || true
      [ ! -d "$home" ] || gpgconf --homedir "$home" --kill all 2>/dev/null || true
      rm -r -- "$scratch"' EXIT

passphrase=$(LC_ALL=C tr -dc 'A-HJ-NP-Za-km-z2-9' < <(head -c 4096 /dev/urandom) | head -c 32 || true)
[ "${#passphrase}" = 32 ] || { echo "no passphrase could be made"; exit 1; }
echo
echo "The new key's passphrase. Save it in your password manager now, it is not shown again:"
echo
echo "    $passphrase"
echo
while true; do
    read -rsp "Paste it back from the password manager (nothing shows): " pasted
    echo
    [ "$pasted" != "$passphrase" ] || break
    echo "Not the same. Check what was saved, and paste it again."
done
echo "The same. Making the key…"

aside=$(date +%Y%m%d-%H%M%S)
[ ! -e "$home" ] || mv "$home" "$home.$aside"
[ ! -e "$backup" ] || mv "$backup" "$backup.$aside"
mkdir -p "$home"
secretly() { gpg --batch --quiet --pinentry-mode loopback --passphrase-file <(printf %s "$passphrase") "$@"; }
secretly --homedir "$home" --quick-gen-key "Kadans (Linux packages) <support@kadansplanning.com>" rsa4096 sign never
secretly --homedir "$home" --armor --export-secret-keys > "$backup"
gpg --homedir "$home" --batch --armor --export > "$scratch/public.asc"

# What the release does with it: from the backup file alone, in a folder that knows nothing.
mkdir "$scratch/release"
gpg --homedir "$scratch/release" --batch --quiet --import "$backup"
echo test | secretly --homedir "$scratch/release" --clearsign > "$scratch/signed"
gpg --homedir "$scratch/release" --batch --dearmor -o "$scratch/public.gpg" "$scratch/public.asc"
gpgv --quiet --keyring "$scratch/public.gpg" "$scratch/signed" 2>/dev/null
gpgconf --homedir "$scratch/release" --kill all
echo "The backup opens with that passphrase and signs."

gh secret set LINUX_SIGNING_KEY --env release < "$backup"
printf %s "$passphrase" | gh secret set LINUX_SIGNING_PASSPHRASE --env release
cat "$scratch/public.asc" > "$public"
chmod 644 "$public"

echo
echo "Done. GitHub has the key and its passphrase, and the public key is in ${public#"$repo"/}."
echo "Now copy $backup to a USB stick kept away from this computer."
