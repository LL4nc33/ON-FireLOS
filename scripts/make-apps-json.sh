#!/usr/bin/env bash
# Writes the app list the updater's "Apps" section reads (apps.json).
#
#   scripts/make-apps-json.sh <app.apk>[=<Name>] [<app.apk>[=<Name>] ...] > apps.json
#
# Package, version code and version name come from each APK's manifest; size
# and SHA-256 from the file. The url is the APK's file name, which the updater
# resolves against the address of apps.json, so attach the APKs to the same
# release as the list. What's new comes from <app.apk>.de.txt and
# <app.apk>.en.txt next to the APK if they exist (plain text, may be empty).
#
# Without "=<Name>" the updater shows the app's own label. Format and rules:
# docs/INSTALLATION.md, "App updates".
set -euo pipefail

if [ $# -lt 1 ]; then
    echo "usage: $0 <app.apk>[=<Name>] ..." >&2
    exit 2
fi
PY=$(command -v python3 || command -v python || true)
[ -n "$PY" ] || { echo "python3 is needed" >&2; exit 1; }
exec "$PY" - "$@" <<'PYEOF'
import hashlib, json, os, struct, sys, urllib.parse, zipfile

def manifest(apk):
    """Package, versionCode and versionName from the binary AndroidManifest.xml."""
    buf = zipfile.ZipFile(apk).read('AndroidManifest.xml')
    off, pool = 8, []
    while off < len(buf):
        kind, _, size = struct.unpack_from('<HHI', buf, off)
        if kind == 0x0001:  # string pool
            _, hsz, _, n, _, flags, so, _ = struct.unpack_from('<HHIIIIII', buf, off)
            for i in range(n):
                p = off + so + struct.unpack_from('<I', buf, off + hsz + 4 * i)[0]
                if flags & 0x100:  # UTF-8: char count, byte count, bytes
                    p += 2 if buf[p] & 0x80 else 1
                    ln = buf[p]
                    if ln & 0x80:
                        ln = ((ln & 0x7f) << 8) | buf[p + 1]; p += 2
                    else:
                        p += 1
                    pool.append(buf[p:p + ln].decode('utf-8'))
                else:
                    ln = struct.unpack_from('<H', buf, p)[0]; p += 2
                    if ln & 0x8000:
                        ln = ((ln & 0x7fff) << 16) | struct.unpack_from('<H', buf, p)[0]; p += 2
                    pool.append(buf[p:p + 2 * ln].decode('utf-16le'))
        elif kind == 0x0102 and pool[struct.unpack_from('<I', buf, off + 20)[0]] == 'manifest':
            attrs = {}
            for i in range(struct.unpack_from('<H', buf, off + 28)[0]):
                _, name, raw, _, _, dtype, data = struct.unpack_from('<IIIHBBI', buf, off + 36 + 20 * i)
                attrs[pool[name]] = pool[raw] if raw != 0xffffffff else (pool[data] if dtype == 3 else data)
            return attrs['package'], int(attrs['versionCode']), str(attrs.get('versionName', ''))
        off += size
    raise SystemExit('%s: no <manifest> element' % apk)

def text(path):
    return open(path, encoding='utf-8').read().strip() if os.path.exists(path) else ''

apps = []
for arg in sys.argv[1:]:
    apk, _, name = arg.partition('=')
    package, code, version = manifest(apk)
    data = open(apk, 'rb').read()
    entry = {'package': package}
    if name:
        entry['name'] = name
    entry.update({
        'versionCode': code,
        'versionName': version,
        'url': urllib.parse.quote(os.path.basename(apk)),
        'sha256': hashlib.sha256(data).hexdigest(),
        'size': len(data),
    })
    changelog = {'de': text(apk + '.de.txt'), 'en': text(apk + '.en.txt')}
    if changelog['de'] or changelog['en']:
        entry['changelog'] = changelog
    apps.append(entry)
sys.stdout.reconfigure(encoding='utf-8')  # the list is UTF-8 on every system
print(json.dumps({'apps': apps}, ensure_ascii=False, indent=2))
PYEOF
