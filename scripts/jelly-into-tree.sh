#!/usr/bin/env bash
#
# Places ON-Jelly, the browser (jelly/ in this repository), into a LineageOS 16 tree in
# place of LineageOS' own packages/apps/Jelly.
#
#   scripts/jelly-into-tree.sh <los16-root>
#
set -e
if [ $# -ne 1 ] || [ ! -d "$1/packages/apps" ]; then
    echo "usage: $0 <los16-root>" >&2
    exit 2
fi
here=$(cd "$(dirname "$0")/.." && pwd)
if [ ! -f "$here/jelly/app/libs/androidx-webkit-1.10.0.aar" ]; then
    echo "androidx.webkit is missing; run scripts/fetch-androidx-webkit.sh first" >&2
    exit 1
fi
# The version code (see jelly/app/src/main/Android.mk): the last commit that changed jelly/,
# or now when it has changes not yet committed. UTC, yyMMddHHmm. First, so that a failure
# here leaves the tree as it was.
if [ -n "$(git -C "$here" status --porcelain -- jelly 2>/dev/null)" ]; then
    when=$(TZ=UTC date +%y%m%d%H%M)
else
    when=$(TZ=UTC git -C "$here" log -1 --date=format-local:%y%m%d%H%M --format=%cd -- jelly 2>/dev/null || true)
fi
case "$when" in
    [0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]) ;;
    *) echo "no version: it comes from the last commit of jelly/, so this needs a git clone (not a ZIP)" >&2; exit 1 ;;
esac
mkdir -p "$1/packages/apps/Jelly"
# .git is the checkout repo sync made; it stays, so that a later sync finds its project.
rsync -a --delete --exclude /.git --exclude /version.txt "$here/jelly/" "$1/packages/apps/Jelly/"
echo "$when" > "$1/packages/apps/Jelly/version.txt"
echo "ON-Jelly $when -> $1/packages/apps/Jelly"
