# scripts/

Every script explains itself in its first lines. This is the map.

**Build** (order and details in [BUILDING.md](../docs/BUILDING.md))

| Script | Does |
|---|---|
| `setup-buildenv.sh` | Packages, ccache, git-lfs on the build host |
| `sync-sources.sh` | Shallow LineageOS 16 sync |
| `apply-patches.sh` | This project's patches onto the tree |
| `apply-device-patches.sh` | The device tree's own patches, idempotent (two broad microG signature-spoofing patches are deliberately left out) |
| `extract-blobs.sh` | Vendor blobs from your own device |
| `build-skia-stub.sh` | The 2 libskia stubs the camera blobs need |
| `fetch-androidx-webkit.sh`, `fetch-exoplayer.sh`, `fetch-store-apps.sh`, `fetch-onfireai-kws.sh` | Third-party parts, each checked against a pinned SHA-256 |
| `strip-type-annotations.py` | Strips the Java 8 attributes from ExoPlayer and Guava that Gallery2's jarjar fails on |
| `onfireai-into-tree.sh` | Puts `onfireai/` into the tree as packages/apps/ONFireAI, with its version (`version.txt`) |
| `jelly-into-tree.sh` | Puts `jelly/`, the browser, into the tree in place of LineageOS' packages/apps/Jelly, with its version (`version.txt`) |
| `make-ota-json.sh` | The updater's JSON for a finished ZIP |
| `make-apps-json.sh` | The list for the updater's *Apps* section (`apps.json`) |
| `fetch-public-suffix-list.sh` | Refreshes the Public Suffix List bundled for Jelly's passkeys |
| `jelly-passkey-tests.sh` | Host tests of Jelly's passkey classes (plain Java) |

**Install and check the device**

| Script | Does |
|---|---|
| `suez_unlock.py` | Bootloader unlock (see [INSTALLATION.md](../docs/INSTALLATION.md)) |
| `flash-rom.sh` | Flashes a ZIP and checks that the new build really booted |
| `verify-device.sh` | Acceptance check after every flash |
| `verify-camera.sh`, `check-jpeg.py` | Camera end to end: takes a photo and proves it is a real image |
| `set-mode.sh` | Performance mode at runtime |

**Measure** (results in [PERFORMANCE.md](../docs/PERFORMANCE.md))

| Script | Does |
|---|---|
| `measure-performance.sh`, `compare-measurements.py` | Snapshot of the device state; diff of 2 snapshots |
| `measure-overclock.sh` | Which clock holds after 3 minutes of load (only for kernels built with `ONFIRELOS_CPU_OVERCLOCK`, which releases are not) |
| `memory-stress.sh` | Repeatable app round, counts what the system killed |

**Porting analysis** (how the camera stack was brought over; see [CAMERA.md](../docs/CAMERA.md))

| Script | Does |
|---|---|
| `sdat2img.py` | system.img from a stock OTA |
| `analyze-deps.py` | DT_NEEDED closure of the camera blobs |
| `find-dlopen.py` | Libraries the blobs load at runtime |
| `symbol-diff.py` | Symbols the Android 5.1 blobs import that Android 9 no longer exports: the shim list |
| `rom-gap-check.py` | What an unpacked ROM still lacks for the camera stack |
