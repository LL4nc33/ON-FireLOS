# Installation


## Read this first

This erases everything on the tablet and is not undone with two clicks.

- **All your data is gone.** Apps, accounts, photos, settings. Back up first.
- **Amazon's services are gone afterwards.** Prime Video, Alexa, FreeTime, the
  Appstore and anything you bought there. Kindle and Prime Video exist as apps
  in the Play catalogue, which the built-in Aurora Store reaches; whether they
  run without Google's services was not tested here. What streaming apps need
  from the tablet is in [Status](STATUS.md), *Streaming: Widevine L1*.
- **Unlocking touches the preloader.** If power is lost while that happens, the
  device cannot be recovered without a serial cable and a Linux machine. So:
  battery above 30%, cable straight into the computer, not through a hub.
- **Warranty and Amazon support end here.**

## Is this the right device?

Only the **7th generation Fire HD 10 from 2017**, model KFSUWI, codename
`suez`. On any other device this ROM will not boot.

```sh
adb shell getprop ro.product.device   # must print "suez"
```

The bootloader versions also have to be below the limits of the unlock path.
Above them the exploit no longer works, and only the BootROM path with a
deliberately destroyed preloader remains, which needs Linux and a serial cable.

```sh
adb shell getprop ro.boot.pl_version    # at most 5
adb shell getprop ro.boot.lk_version    # at most 2
adb shell getprop ro.boot.tee_version   # at most 263
```

If any of them is higher, stop here.
The limits come from amonet; above them its exploit no longer applies.

## Turn on USB debugging

1. Connect the tablet with the supplied USB cable. Directly, not through a hub
   or a keyboard.
2. On the tablet: open Settings.
3. Scroll down to **Device Options** and tap it.
4. There is a **Serial Number** entry. Tap it 7 times. From the 4th tap
   the tablet counts along.
5. Back in Device Options there is now **Developer Options**. Open it.
6. Switch **Developer options** on at the top, then **USB debugging** further
   down.
7. A dialog *Allow USB debugging?* appears. Tick **Always allow from this
   computer** and confirm with OK. If no dialog shows up, unlock the screen —
   it only appears on an unlocked display.

## Download and verify

Each release on GitHub carries 3 files: the ROM
(`ON-FireLOS-16.0-YYYYMMDD-UNOFFICIAL-suez.zip`), its checksum (`.sha256`)
and `suez.json`, the list the system updater reads. Download the zip and its
`.sha256` from the [latest release](https://github.com/LL4nc33/ON-FireLOS/releases/latest),
or build the ROM yourself, see [Building](BUILDING.md). For the Play Store, optionally, also
[OpenGApps](https://opengapps.org) in `arm64` / `9.0` / `pico` (step 4).

Compare the checksum against the release's `.sha256` - or, for your own
build, against the zip as it left the build host - before any of it reaches
the tablet:

```sh
sha256sum ON-FireLOS-16.0-*-UNOFFICIAL-suez.zip
```

If it does not match, the copy is incomplete. A half-copied ROM often has a
valid header and a plausible size, and TWRP will start flashing it.

## Flashing

### 1. Unlock the bootloader

With [amonet](https://github.com/chaosmaster/amonet). On Windows
`scripts/suez_unlock.py` from this repository also works, as long as the
versions above are within limits.

amonet needs root first. A tablet that was rooted before already has `su`; a
factory-fresh one needs `mtk-su` (a temporary root for MediaTek chips,
distributed on XDA, not by this project). Only the first case was walked
through here: the development tablet had carried `/system/xbin/su` since
2019.

There are 2 steps with a factory reset between them: step 1 makes room for
2 new partitions and resets the device, step 2 replaces preloader, bootloader
and trust zone and writes TWRP. After the reset, developer options and USB
authorisation are gone and have to be enabled again.

### 2. Boot into TWRP

Step 2 of amonet installs it.

### 3. Wipe `/data`

*Wipe → Advanced Wipe → Data*

Do **not** try *Change File System → F2FS*. TWRP 3.2.3 for this device has no
f2fs support in its kernel — `/proc/filesystems` does not list it — so the
option either fails or is not offered. That is also why TWRP cannot mount
`/data` at all once the ROM is installed.

It does not need to. The ROM's fstab marks the data partition as formattable
with f2fs, and Android formats it on first boot, but only when the partition is
really empty: its first 4096 bytes all zero. TWRP never leaves it like that.
Its wipe and its *Format Data* both write a fresh ext4 at once.

So after this step `/data` is ext4. The ROM mounts that as well (since 1.27;
before, Android asked for a password that does not exist,
see the table at the end), it just stays ext4. For f2fs, which is faster on this
eMMC, empty the start of the partition from TWRP's shell instead (`adb shell`
while TWRP runs). This erases everything on the tablet:

```
umount /sdcard /data
dd if=/dev/zero of=/dev/block/platform/mtk-msdc.0/by-name/userdata bs=4096 count=256
```

The `umount` matters: TWRP keeps the partition mounted under `/sdcard`, and it
would write its ext4 back over the zeros. `scripts/flash-rom.sh --f2fs` (below)
does all of this and checks it.

### 4. Flash the ROM (and GApps, if you want them)

The ROM first, GApps after it, either through *Install* or with
`adb sideload`.

The ROM runs without any Google services and brings its own way to apps, as
system apps: **Droid-ify** for free apps from the F-Droid catalogue,
**Aurora Store** for apps from the Play catalogue, anonymously, and
**eSpeak NG** for text-to-speech. Droid-ify and Aurora may install apps from
the first start on, without the "install unknown apps" question.

GApps are optional. If you want the Play Store: OpenGApps pico 20220503
(`open_gapps-arm64-9.0-pico-20220503.zip`, the last build OpenGApps
published) does **not fit** as it is - it stops with error 70, insufficient
storage on `/system`. Put a text file named `gapps-config.txt` containing the
single line `GoogleTTS` in the same folder as the zip; without Google's
speech engine it fits. eSpeak NG remains the speech engine.

Keep in mind that Google's apps and services need a lot of RAM - about
490MB of the tablet's 2GB shortly after a start, measured on the test device -
which your apps then lack.

### 5. Reboot

The first boot takes longer than usual, 5–10min is normal. The
device is building the cache for all apps.

Then the setup wizard runs, in light or dark as the system is set: welcome
with the language, Wi-Fi, the time zone picked on a world map (region, then
country, then city where a country has several zones), location, screen lock,
and a last page.

## With the script

`scripts/flash-rom.sh` installs the ROM through TWRP and reboots - steps 3 to
5 without GApps, which stay a manual step. It keeps `/data` unless given
`--wipe-data` or `--f2fs`; the first install over Fire OS needs one of them.
It runs in Git Bash and uses `./tools/platform-tools/adb.exe` from the current
folder (Google's platform tools, not part of this repository); `ADB=/path/to/adb`
overrides that. Along the way it checks that the target device is right and,
when wiping, that `/data` really is empty. The latter is not
a given: TWRP mounts the data partition as `/sdcard`, so `umount /data` does
nothing while the mounted filesystem writes its cached superblock back over
freshly zeroed sectors.

```sh
scripts/flash-rom.sh --f2fs ON-FireLOS-16.0-20261108-UNOFFICIAL-suez.zip
```

## Updating

**Settings > System > System updates.** The updater reads
`https://github.com/LL4nc33/ON-FireLOS/releases/latest/download/suez.json`
and offers a release newer than the installed build. It checks the zip's
signature against the release key the installed build carries, then reboots
into TWRP, which installs it. Apps and data stay. Only full zips exist, no
incremental updates.

2 details of this device sit behind that. Android normally hands the
recovery its command through `/misc`, which no fstab here names; the updater
writes `/cache/recovery/command` instead. And since TWRP cannot mount the
f2fs `/data` where the download lies, it reads the zip through a block map
that the shutdown writes for it, straight from the partition.

**With GApps** the update saves them, writes the new system and copies them
back. From 1.31 on it first checks that they fit: the updater says so before
the download and the restart, and the zip checks again in TWRP (`E3010`) before
it writes anything. If they do not fit, nothing is changed: TWRP goes back to its
menu (the message is in its log), and after *Reboot → System* the tablet starts as
before. 1.31 leaves about 370MB for them, the versions before it about 235MB.
OpenGApps lists pico at about 270MB without Google's speech engine and about 335MB
with it. Its installer wants more room than that and stopped with it even on a
/system emptier than that of 1.31, so the `GoogleTTS` line of step 4 stays
necessary. If a larger package is
installed, flash the ROM and pico by hand (step 4).

**By hand:** install the new zip in TWRP over the old one, without wiping -
or `scripts/flash-rom.sh` without `--wipe-data` and `--f2fs`. GApps flashed
earlier survive either way: the ROM's backup script keeps them.

A ROM you built yourself is signed with your own keys, a release with the
project's. The updater only installs zips signed with the key of the
installed build, and switching between the two by hand needs a `/data` wipe
([Building](BUILDING.md#signing-keys)).

### App updates

Some apps can update on their own, without a new ROM: ON-Jelly (the browser),
ON-FireAI (the assistant; its update is built as `ONFireAIUpdate`, which carries its
libraries, see [Building](BUILDING.md)), later the WebView. Since 1.30 they show up in
the same window under **Apps**, one card each with
the installed and the available version. *Update* downloads, checks and
installs the app in the background; if the app is open, Android closes it,
its data stays. The window looks on opening and with its pill, and the
updater's periodic check looks too: it only notifies (*App updates
available*), it never installs on its own and sets no alarm of its own.

The list is an `apps.json`. Its address comes from
`persist.onfirelos.updater.apps.uri` (for testing), else from
`ro.onfirelos.updater.apps.uri`; without either the section stays hidden. From
1.30 the ROM sets it to the `apps.json` of this project's latest GitHub release,
so every release carries one; an app update between ROM releases replaces
`apps.json` and the APK on the latest release.
`scripts/make-apps-json.sh <app.apk>[=<Name>] ...` writes the list from the
APKs (package, versions, size and SHA-256 from each file, what's new from
`<app.apk>.de.txt` and `.en.txt` beside it); attach the APKs to the same
release as the list.

```json
{"apps": [{
  "package": "org.lineageos.jelly",
  "name": "ON-Jelly",
  "versionCode": 612111332,
  "versionName": "2026.12.11-1332",
  "url": "ON-Jelly-612111332.apk",
  "sha256": "<64 hex digits>",
  "size": 2503480,
  "changelog": {"de": "...", "en": "..."}
}]}
```

`package`, `versionCode`, `url`, `sha256` and `size` are required, `name`
falls back to the app's label, `versionName` is what the card shows (else
the code), `changelog` shows in the system's language
(German or English, the other one if that is empty). A relative `url` is
resolved against the address of `apps.json`.

**Version rule.** ON-Jelly's `versionCode` is the time of the last commit that
changed `jelly/`, in UTC to the minute, with the year counted from 2020: `yyMMddHHmm` minus
2000000000, so 612111332 is 11 December 2026, 13:32 (this stays within 32 bits
until 2041). Its `versionName` is the same time as people read it,
`2026.12.11-1332`. The code rises with every change, whether the app comes
with the ROM or on its own, so Android keeps whichever copy is newer: an
update survives a ROM with an older ON-Jelly, a ROM with a newer one replaces
it. The updater offers an app only if the list's `versionCode` is higher than
the installed one. (Until 2026-12-11 Jelly always had the code 28, the
Android version, so no update could ever have been offered.)

**Safety rules.**

- Only apps that are already installed are updated; an entry for anything
  else is ignored, so no new app gets in through the list.
- One invalid entry (no 64-digit SHA-256, no size, a `url` that is not
  HTTP(S)) rejects the whole list.
- The download must have exactly the listed size and SHA-256, and must be
  that package in that `versionCode`. Otherwise it is deleted and nothing is
  installed.
- Android checks the signature itself: an update must be signed with the
  same key as the installed app (the ROM's release key for its apps). A
  mismatch (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`) is shown on the card in
  plain words, the app stays as it is.
- Plain HTTP is allowed only to the tablet itself (`127.0.0.1`,
  `localhost`), for a list served over `adb reverse` while testing;
  everything else is HTTPS only.

## Afterwards

- **Play certification** (only with GApps). Until the device ID is registered
  with Google, the Play Store reports the device as uncertified and some apps
  do not show up at all. A one-time step through the *Uncertified device* page
  in Play Store help.
- **Going back to Fire OS** is possible but not a two-click path. Amazon
  publishes the factory images; they are flashed through TWRP or the BootROM
  path.

## If something does not work

| Symptom | Cause |
|---|---|
| `adb devices` shows nothing | USB driver missing. Open Device Manager, find the unknown device, update driver, pick *ADB Composite Device* |
| `unauthorized` | the prompt on the tablet is still open. Unlock the screen, *Always allow* |
| TWRP: *Failed to mount '/data' (No such device)* | expected. This TWRP has no f2fs support, so it cannot mount a data partition that Android formatted as f2fs. It does not stop the install: push the zip to `/tmp` instead, which is RAM |
| First boot hangs past 15 minutes | `/data` was not empty. Wipe Data in TWRP and flash again |
| At start: *Enter password to start Android*, and no password works | up to 1.26, with a `/data` that TWRP wiped or formatted: that is ext4, the ROM only knew f2fs, the mount failed, and Android took the partition for encrypted. Nothing is encrypted. From 1.27 on the ROM mounts the ext4. On 1.26 or older: empty the start of the partition as in [step 3](#3-wipe-data) (this erases the tablet) and boot again, and Android creates f2fs |
| Camera app has no icon in the app list | leftover state in `/data` from an earlier ROM: `adb shell pm enable com.android.camera2/com.android.camera.CameraLauncher`. See [CAMERA.md](CAMERA.md), defect 7 |
| `avc: denied ... /cache/recovery ... unlabeled` in the log after flashing | TWRP creates that directory without an SELinux label. The ROM relabels `/cache/recovery` and the files TWRP leaves there at every boot, from a system init script (`onfirelos-cache.rc`; the vendor init scripts may not relabel `/cache`). If a denial still shows, it is harmless; `adb root` and `adb shell restorecon -RF /cache` clear it |
| *System updates* finds nothing | the installed build is already the newest: the updater only offers a newer build of the same Android version and type (16.0, UNOFFICIAL). Without a connection to github.com it finds nothing either |
