<p align="center"><img src="docs/images/logo.svg" width="440" alt="ON FIRE, LineageOS's three rings with a pixel face in the middle, LINEAGE OS"></p>

<h1 align="center">ON-FireLOS</h1>

<p align="center">
  LineageOS 16 (Android 9) for the <b>Amazon Fire HD 10 (2017)</b>, codename <code>suez</code>.<br>
  Tuned so a tablet from 2017 is a pleasure to use again, nearly 10 years later.
</p>

<p align="center">
  <a href="../../releases/latest"><img src="https://img.shields.io/github/v/release/LL4nc33/ON-FireLOS?label=release&color=167c80" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/Android-9-167c80" alt="Android 9">
  <img src="https://img.shields.io/badge/device-suez-167c80" alt="Device: suez">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-167c80" alt="License: Apache-2.0"></a>
</p>

<p align="center">
  <a href="../../releases/latest"><b>Download</b></a> ·
  <a href="#install">Install</a> ·
  <a href="docs/STATUS.md">What works</a> ·
  <a href="docs/ONFIREAI.md">Assistant</a> ·
  <a href="https://xdaforums.com/t/rom-9-unofficial-on-firelos-lineageos-16-0-for-amazon-fire-hd-10-7th-gen-2017-suez.4811719/">XDA thread</a>
</p>

<p align="center"><img src="docs/images/tour.svg" width="760" alt="A tour of the tablet: home screen, settings, display settings, system updates, the browser"></p>

## What you get

**The system**
- **Android 9** instead of Fire OS 5, with no Amazon apps and no lock screen ads
- **New design:** large titles, cards, light and dark
- **App list** with your most used apps on top, its own swipe apart from the app switcher
- **Music player** in the notifications and on the lock screen: cover, seek bar, large buttons
- **System updates** built in, with what's new and a version history; the browser also updates on its own between releases
- **Fast:** boots in 25s, 1GB compressed RAM
- Game controllers, edge swipes, double tap to wake, battery protection

**Apps without Google**
- **Droid-ify** and **Aurora Store** built in, no Google account needed
- **Browser ON-Jelly (Chromium 138):** passkeys without Google, ad blocking, web apps, reader, picture in picture
- **Clock with weather**, *Today* widget, network location without Google
- **Gallery** with Immich backup
- **Camera** (photo, video), Bluetooth, 5GHz Wi-Fi

**Video**
- **YouTube** smooth up to 1080p
- **H.265** from cameras and files shows a whole picture, also over WebRTC
- Streaming apps with Widevine L3, and **L1 as a switch** in *Settings → Display → HD streaming*

**Assistant (optional)**
- [ON-FireAI](docs/ONFIREAI.md) with wake word, speech recognition on the tablet (German and English), Home Assistant control and a doorbell window

<details>
<summary>What was tuned under the hood</summary>

**CPU**
- Driver bug fixed that kept 2 cores busy
- Apps in front get priority over background work
- Full speed on touch and app start
- Apps start about 20% faster
- Battery saver really slows the CPU down
- Performance profiles: power save, balanced, performance
- System built for this exact CPU

**RAM**
- 1GB extra compressed RAM
- Background apps closed at the right time for 2GB
- Unneeded services removed (telephone, email sync, Google)

**GPU and video**
- Videos decoded in hardware: 1080p60 at 11% CPU
- Web page graphics drawn on the GPU
- A web page that hangs the GPU only closes that page, not the system
- Videos no longer stop after 18 minutes (a leak in Android's media code)
- H.265 with small coding blocks: the tile rows of MediaTek's decoder are put where they belong
- Video apps switch the panel to its video backlight mode: 0.6W less at full brightness

**Wi-Fi and standby**
- Stays connected when the router misses a few replies
- Wi-Fi no longer wakes the tablet every 1.6s in standby
- Battery apps see the real charge and discharge current

**Storage and boot**
- Boots in 25s instead of 55s
- Faster storage access

**Measured on a Fire HD 10 (2017):** scrolling at 73c with 1.88% janky frames.
</details>

## Requirements

- Fire HD 10 2017 (KFSUWI), **unlocked with TWRP** via
  [amonet](https://xdaforums.com/t/unlock-root-twrp-unbrick-fire-hd-10-2017-suez.3913639/).
  Newer Fire OS versions are above what the unlock can do: check the 3 bootloader
  versions in [docs/INSTALLATION.md](docs/INSTALLATION.md) first
- A computer with [`adb`](https://developer.android.com/tools/releases/platform-tools)

## Install

1. Download the ROM from [Releases](../../releases).
2. TWRP: *Wipe → Advanced Wipe → Data* (erases everything). TWRP leaves an
   ext4 there; from 1.27 on the ROM starts with it. For f2fs, which the ROM
   sets up on an empty partition, empty its start after the wipe:
   `adb shell "umount /sdcard /data; dd if=/dev/zero of=/dev/block/platform/mtk-msdc.0/by-name/userdata bs=4096 count=256"`
3. `adb push ON-FireLOS-<version>-suez.zip /tmp/`, then *Install* it.
4. Reboot. The first start takes 5–10min.

Apps come from **Droid-ify** (F-Droid catalogue) and **Aurora Store** (Play
catalogue, anonymously), both built in. No Google account needed.

**Updates:** *Settings → System → System updates* downloads, checks the
signature and installs; apps and data stay. GApps you added are kept; from
1.31 on the update stops before changing anything if they no longer fit.
From a build before 2026-11-08: install the new zip in TWRP, no wipe.

<details>
<summary>Optional: Play Store</summary>

Flash [OpenGApps pico](https://sourceforge.net/projects/opengapps/files/arm64/20220503/)
(`open_gapps-arm64-9.0-pico-20220503.zip`) right after the ROM, before the
first start. Push a `gapps-config.txt` containing `GoogleTTS` to `/tmp/`
first, otherwise it doesn't fit. Then register the device once on Google's
*Uncertified device* page.

**Note:** Google's apps and services need a lot of RAM - about 490MB of
the tablet's 2GB right after a start (measured). Without them
that memory stays free for your apps.
</details>

## Known limits

- No security updates from Google: Android 9, LineageOS 16 and the 3.18 kernel are no longer maintained.
- Chromium 138 is the last WebView for Android 9: no newer engine yet.
- Heavy WebGL pages can freeze the GPU driver;
  large `backdrop-filter: blur` areas make scrolling stutter. Both are limits of
  the PowerVR driver, not fixable in the ROM.
- USB OTG: reported working on XDA with a USB guitar amp (the first detection can hang, replugging helps); not tested here.

## Documentation

| | |
|---|---|
| [Status](docs/STATUS.md) | What works, part by part, and what was tested |
| [Installation](docs/INSTALLATION.md) | The long version: unlock limits, wipe, GApps, updates |
| [ON-FireAI](docs/ONFIREAI.md) | The assistant: setup, servers, wake word, Home Assistant |
| [Defects](docs/DEFECTS.md) | Every fault found on the way, its cause and its fix |
| [Performance](docs/PERFORMANCE.md) | What was measured and tuned |
| [Camera](docs/CAMERA.md) | How the camera was brought back |
| [Design](docs/DESIGN.md) | The rules behind the look |
| [Kernel CVEs](docs/KERNEL-CVES.md) | The security fixes backported to the 3.18 kernel |
| [Building](docs/BUILDING.md) | Building the ROM yourself, step by step |

## Discussion

Questions, feedback and bug reports: [XDA thread](https://xdaforums.com/t/rom-9-unofficial-on-firelos-lineageos-16-0-for-amazon-fire-hd-10-7th-gen-2017-suez.4811719/) or a GitHub issue.

## Build it yourself

Ubuntu 22.04, as root, source tree at `/root/los16`. Create your own signing
keys first (LineageOS wiki: *Signing builds*).

```sh
scripts/setup-buildenv.sh
scripts/sync-sources.sh
scripts/apply-patches.sh
scripts/apply-device-patches.sh
scripts/extract-blobs.sh proprietary-files.txt   # tablet still on Fire OS
device/amazon/suez/extract-files.sh /path/to/stock-dump
scripts/apply-patches.sh
scripts/build-skia-stub.sh
scripts/fetch-androidx-webkit.sh
scripts/jelly-into-tree.sh /root/los16      # the browser
scripts/fetch-exoplayer.sh
scripts/fetch-store-apps.sh
scripts/fetch-onfireai-kws.sh    # optional: ON-FireAI's wake word and speech models
scripts/onfireai-into-tree.sh /root/los16
cd /root/los16 && source build/envsetup.sh && breakfast suez && mka bacon
```

## Credits and licence

**Base:** [LineageOS](https://github.com/LineageOS), the
[lineage16-suez](https://github.com/lineage16-suez) device tree and kernel,
[amonet](https://github.com/chaosmaster/amonet) (xyzz, chaosmaster and
contributors), TWRP, [OpenGApps](https://opengapps.org). The kernel's security
fixes are upstream Linux commits as collected by
[DivestOS Kernel_Patches](https://github.com/Divested-Mobile/Kernel_Patches).

**Built in, each under its own licence:**
[Droid-ify](https://github.com/Droid-ify/client),
[Aurora Store](https://gitlab.com/AuroraOSS/AuroraStore) and
[eSpeak NG](https://github.com/espeak-ng/espeak-ng) (GPL-3.0, as published on
F-Droid). ON-Jelly is based on LineageOS's Jelly and uses
[Readability](https://github.com/mozilla/readability) (Apache-2.0), the
[Public Suffix List](https://publicsuffix.org) (MPL-2.0), androidx.webkit
(Apache-2.0) and [StevenBlack's hosts](https://github.com/StevenBlack/hosts)
(MIT). The gallery plays video with
[ExoPlayer](https://github.com/google/ExoPlayer) (Apache-2.0).

**ON-FireAI:** [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)
(Apache-2.0) with ONNX Runtime (MIT), its keyword model (Apache-2.0),
[Silero VAD](https://github.com/snakers4/silero-vad) (MIT) and
[Speex](https://www.speex.org)'s echo canceller (BSD). The speech recognition
models are NVIDIA's
[stt_de_fastconformer_hybrid_large_pc](https://huggingface.co/nvidia/stt_de_fastconformer_hybrid_large_pc)
and [parakeet-tdt_ctc-110m](https://huggingface.co/nvidia/parakeet-tdt_ctc-110m)
(CC BY 4.0), converted by the sherpa-onnx project.

**Data and services:** weather by [Open-Meteo.com](https://open-meteo.com)
(CC BY 4.0), network location by [beaconDB](https://beacondb.net), weather
warnings by [Bright Sky](https://brightsky.dev) (DWD) and GeoSphere Austria,
exchange rates by [Frankfurter](https://frankfurter.dev), public holidays by
[Nager.Date](https://date.nager.at), radio stations by
[radio-browser.info](https://www.radio-browser.info), pictures from Wikipedia
and Wikimedia Commons. The setup's time zone map follows Natural Earth.

**Thanks** to the people on XDA whose findings went into the ROM: madwiz92
(Passpoint), psi78 (video rescaling), kyd12345 (GPU power lock), Haraldo654 (H.265 tile
rows), and to calvinpn, Harakiri23, Darkdusk, dave9621 and smartypantsuk for
their reports and tests.

Own code Apache-2.0 ([LICENSE](LICENSE)), kernel patches GPL-2.0. Third-party
code in this repository keeps its own licence: Speex (BSD), Readability and
the sherpa-onnx Java classes (Apache-2.0), the Public Suffix List (MPL-2.0).
This repository holds no proprietary binaries; a build pulls the drivers from
your own tablet. The ROM zip, like any ROM for this device, contains Amazon's
and MediaTek's drivers.
