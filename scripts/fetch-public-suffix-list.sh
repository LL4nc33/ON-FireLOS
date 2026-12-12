#!/bin/bash
# Fetches the Public Suffix List for Jelly's passkey rpId check.
#
# Why: a site may only create or use a passkey for its own registrable domain,
# never for a public suffix such as "com", "co.uk" or "github.io". The list
# (ICANN and PRIVATE sections) is bundled as res/raw/public_suffix_list.dat and
# kept byte for byte as downloaded. It is part of the Jelly patch; run this
# script only to refresh it, then re-export the patch.
#
# MPL 2.0, from publicsuffix.org. Prints the sha256 and the download date
# (UTC) for the commit message.
set -eu
W=${W:-/root/los16}
TARGET=$W/packages/apps/Jelly/app/src/main/res/raw/public_suffix_list.dat
URL=https://publicsuffix.org/list/public_suffix_list.dat

mkdir -p "$(dirname "$TARGET")"
curl -fsSL -o "$TARGET.tmp" "$URL"
# Sanity check: both sections must be there.
grep -q '===BEGIN ICANN DOMAINS===' "$TARGET.tmp" && grep -q '===BEGIN PRIVATE DOMAINS===' "$TARGET.tmp" \
    || { rm -f "$TARGET.tmp"; echo "  not a Public Suffix List"; exit 1; }
mv "$TARGET.tmp" "$TARGET"
echo "  fetched: $TARGET"
echo "  date:    $(date -u +%Y-%m-%dT%H:%M:%SZ)"
echo "  sha256:  $(sha256sum "$TARGET" | cut -d' ' -f1)"
echo "  size:    $(wc -c < "$TARGET") bytes"
