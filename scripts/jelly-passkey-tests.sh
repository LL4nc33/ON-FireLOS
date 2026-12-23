#!/bin/bash
# Host tests for the passkey classes of the Jelly browser (plain Java, no Android).
#
# Runs inside the build environment (JELLY and JDK below can be overridden):
#   bash jelly-passkey-tests.sh
#
# Compiles every file in app/src/main/java/org/lineageos/jelly/passkeys/ without
# "import android." plus app/src/test/java/** and runs main() of every *Test class.
# The working directory is the Jelly root ($JELLY). Stops at the first failure (exit != 0).
set -u

JELLY="${JELLY:-$(cd "$(dirname "$0")/.." && pwd)/jelly}"
JDK="${JDK:-/root/los16/prebuilts/jdk/jdk9/linux-x86/bin}"
MAIN="$JELLY/app/src/main/java/org/lineageos/jelly/passkeys"
TEST="$JELLY/app/src/test/java"

# Tests read files relative to the Jelly root (e.g. app/src/main/res/raw/...).
cd "$JELLY" || exit 1

OUT="$(mktemp -d /tmp/jelly-passkeys.XXXXXX)"
trap 'rm -rf "$OUT"' EXIT

SRC="$OUT/sources.txt"
: > "$SRC"
if [ -d "$MAIN" ]; then
    for f in "$MAIN"/*.java; do
        [ -e "$f" ] || continue
        if ! grep -q '^import android\.' "$f"; then
            echo "$f" >> "$SRC"
        fi
    done
fi
if [ -d "$TEST" ]; then
    find "$TEST" -name '*.java' >> "$SRC"
fi

if [ ! -s "$SRC" ]; then
    echo "no source files found" >&2
    exit 1
fi

echo "== javac =="
"$JDK/javac" -source 8 -target 8 -Xlint:-options -d "$OUT/classes" -encoding UTF-8 @"$SRC" || exit 1

fails=0
count=0
while IFS= read -r t; do
    case "$t" in *Test.java) ;; *) continue ;; esac
    rel="${t#$TEST/}"
    cls="$(echo "${rel%.java}" | tr / .)"
    echo "== $cls =="
    if ! "$JDK/java" -cp "$OUT/classes" "$cls"; then
        echo "FAILED: $cls" >&2
        exit 1
    fi
    count=$((count + 1))
done < <(sort "$SRC")

echo "ALL OK ($count test classes)"
exit 0
