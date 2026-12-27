<p align="center"><img src="screenshots/bootanimation.png" width="320" alt="ON FIRE, logo, LINEAGE OS"></p>

# ON-FireLOS

A custom ROM for the **Amazon FireHD10 (2017)**, codename `suez`, based on
LineageOS 16 (Android 9).
Tuned so a tablet from 2017 is a pleasure to use again - nearly 10 years
later.

- **Android 9** instead of Fire OS 5
- **New design:** large titles, cards, light and dark
- **App list** with your most used apps on top, its own swipe apart from the app switcher
- **Camera** (photo, video), Bluetooth, 5GHz Wi-Fi
- **Browser ON-Jelly (Chromium 138):** passkeys without Google, ad blocking, web apps, reader, picture in picture
- **YouTube** smooth up to 1080p, streaming apps with Widevine L3 and **L1 as a switch** in Settings
- **Clock with weather**, *Today* widget, network location without Google
- **Gallery** with Immich backup
- **No Google needed:** Droid-ify, Aurora Store
- **No Amazon:** no apps, no lock screen ads
- **System updates** built in with what's new and a version history, tested on a Fire HD 10 (2017); the browser also updates on its own between releases
- **Fast:** boots in 25s, 1GB compressed RAM
- **Assistant (optional):** [ON-FireAI](docs/ONFIREAI.md) with wake word, speech recognition on the tablet (German and English), Home Assistant control and a doorbell window
- Game controllers, edge swipes, double tap to wake, battery protection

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

**Wi-Fi and standby**
- Stays connected when the router misses a few replies
- Wi-Fi no longer wakes the tablet every 1.6s in standby
- Battery apps see the real charge and discharge current

**Storage and boot**
- Boots in 25s instead of 55s
- Faster storage access

**Measured on a Fire HD 10 (2017):** scrolling at 73c with 1.88% janky frames.
</details>

<p align="center">
  <img src="screenshots/home.png" width="240" alt="Home screen: the long-press menu with system usage open, the Today widget with weather, time and date">
  <img src="screenshots/settings.png" width="240" alt="Settings with a large title and cards">
  <img src="screenshots/display.png" width="240" alt="Display settings: light, dark or automatic, brightness slider">
</p>
<p align="center">
  <img src="screenshots/quick-settings.png" width="500" alt="Quick settings: tiles, brightness slider and the light/dark button">
</p>
<p align="center">
  <img src="screenshots/tablet-about.png" width="300" alt="About tablet: Android 9, LineageOS 16.0, build of 2026-11-08">
</p>

## Requirements

- FireHD10 2017 (KFSUWI), **unlocked with TWRP** via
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
- Untested: USB OTG.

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

[LineageOS](https://github.com/LineageOS), the
[lineage16-suez](https://github.com/lineage16-suez) device tree and kernel,
[amonet](https://github.com/chaosmaster/amonet) (xyzz, chaosmaster and
contributors), TWRP, [OpenGApps](https://opengapps.org). Weather data by
[Open-Meteo.com](https://open-meteo.com) (CC BY 4.0), ad blocking with
[StevenBlack's hosts](https://github.com/StevenBlack/hosts) (MIT). Built in:
[Droid-ify](https://github.com/Droid-ify/client),
[Aurora Store](https://gitlab.com/AuroraOSS/AuroraStore) and
[eSpeak NG](https://github.com/espeak-ng/espeak-ng), each under its own licence
(GPL-3.0), as published on F-Droid.

Own code Apache-2.0 ([LICENSE](LICENSE)), kernel patches GPL-2.0. This
repository holds no proprietary binaries; a build pulls the drivers from your
own tablet. The ROM zip, like any ROM for this device, contains Amazon's and
MediaTek's drivers.
