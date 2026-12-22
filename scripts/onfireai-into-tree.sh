#!/usr/bin/env bash
#
# Places ON-FireAI, the assistant (onfireai/ in this repository), into a LineageOS 16 tree
# as packages/apps/ONFireAI. The device's makefile adds it to the ROM when it is there.
#
#   scripts/onfireai-into-tree.sh <los16-root>
#
set -e
if [ $# -ne 1 ] || [ ! -d "$1/packages/apps" ]; then
    echo "usage: $0 <los16-root>" >&2
    exit 2
fi
here=$(cd "$(dirname "$0")/.." && pwd)
mkdir -p "$1/packages/apps/ONFireAI"
# The speech model is loaded by the app, never part of it: files left from when it was
# (assets/asr/*.onnx, tokens.txt) stay out of the tree.
rsync -a --delete --exclude version.txt --exclude 'assets/asr/*.onnx' \
    --exclude assets/asr/tokens.txt "$here/onfireai/" "$1/packages/apps/ONFireAI/"
# The version code (see onfireai/Android.mk): the last commit that changed onfireai/, or now
# when it has changes not yet committed. UTC, yyMMddHHmm.
if [ -n "$(git -C "$here" status --porcelain -- onfireai 2>/dev/null)" ]; then
    when=$(TZ=UTC date +%y%m%d%H%M)
else
    when=$(TZ=UTC git -C "$here" log -1 --date=format-local:%y%m%d%H%M --format=%cd -- onfireai)
fi
echo "$when" > "$1/packages/apps/ONFireAI/version.txt"
echo "ON-FireAI $when -> $1/packages/apps/ONFireAI"
