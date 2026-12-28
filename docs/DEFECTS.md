# Defects

Found while building and measuring this ROM, on the test device. Each entry says
what the evidence was, what was done, and — where nothing was done — why not.

Camera defects are in [CAMERA.md](CAMERA.md). The two that cost whole CPU
cores are in [PERFORMANCE.md](PERFORMANCE.md).

## Fixed

### Video zoomed in after a resolution switch

The most reported video fault on the LineageOS 16 thread on XDA: YouTube,
Twitch, Hulu and Disney+ showed only part of the picture once the stream
moved to a higher quality (14 users, 2022 to 2025, e.g.
[one](https://xdaforums.com/posts/86507863/),
[two](https://xdaforums.com/posts/88400825/)), and again on this ROM's thread
for 1.27 (post #2). On 1.18 a fixed 1080p test picture showed its frame on all
4 sides, so the fault was filed under "looked wrong, was not". That test
missed the trigger: the switch, not the size.

Reproduced with a test video that changes resolution mid-stream (360p, 720p,
360p and 480p, 1080p, 720p, 480p, each with a red frame and corner marks),
played through ExoPlayer in the Gallery. After the step to 720p only the top
left quarter showed; the GPU log had `1280x736, crop to (0,0)-(640,368)`.

Streaming apps keep one decoder for all qualities (adaptive playback, which
the MediaTek decoders offer). On a size change the decoder reports new port
settings, and ACodec asks for the output crop right away, before the port is
reconfigured. MediaTek's crop query fails when the stream carries no crop in
its SPS (720p does not need one), so ACodec falls back to the frame size of
the port definition, which is still the old one. That stale crop then stays
for the rest of the stream.

`TARGET_OMX_LEGACY_RESCALING` (suggested by psi78 on the old thread,
[post](https://xdaforums.com/posts/87820493/)) makes ACodec read the format
and crop again once the output port is enabled with the new size. With it
all 6 switches of that video show the whole picture. Screen recording (encoder) and
the camera were checked on the same build.

### "There's an internal problem with your device"

The dialog kept coming back. It is not generic: Android shows it when a
**system app** reports a fatal-class error. The dropbox entry names it:

```
Process: com.android.systemui   Subject: KeyguardBouncer
TerribleFailure: onFullyShown when view was null
  KeyguardBouncer.onFullyShown(KeyguardBouncer.java:190)
  KeyguardBouncer.setExpansion(KeyguardBouncer.java:368)
  ... KeyguardViewMediator.handleShow(KeyguardViewMediator.java:1860)
```

With no secure lock set — `locksettings` reports no password type — the
bouncer is never inflated and `mKeyguardView` stays null. The notification
panel still reports full expansion when the lock screen appears, so
`setExpansion()` calls `onFullyShown()`, and AOSP asserts there that null
cannot happen. **Every single lock screen produced one of these**, and with
it a dropbox write and the dialog.

Behaviour is unchanged by the fix: the else-branch already did nothing when
the view was null, and there is nothing to do — without a view there is
nothing to resume. Only the claim that it cannot happen is gone.

### AppOps: `Operation not started`

```
TerribleFailure: Operation not started: uid=1000 pkg=android op=SYSTEM_ALERT_WINDOW
  AppOpsService.finishOperation(AppOpsService.java:2072)
  WindowState.resetAppOpsState(WindowState.java:2708)
```

LineageOS rewrote `AppOpsService.startOperation()` for Privacy Guard and lost
`MODE_DEFAULT` on the way: the string does not occur anywhere in the file,
and the `startIfModeDefault` parameter appears only in the signature. Since
`sOpDefaultMode[OP_SYSTEM_ALERT_WINDOW]` *is* `MODE_DEFAULT`, every system
alert window fell into the gap:

```
WindowState.initAppOpsState()  → startOpNoThrow(…, true)
    service treats MODE_DEFAULT as a rejection, registers nothing
WindowState checks "!= MODE_ALLOWED && != MODE_DEFAULT" → counts as success
window removed → resetAppOpsState() → finishOp() → not registered → wtf
```

AOSP treats `MODE_DEFAULT` as allowed when `startIfModeDefault` is set and
returns `MODE_ALLOWED`. That is restored.

### No SELinux denial was ever logged

The one that cost the most time, because it quietly invalidated every other
measurement.

`kernel/Makefile`, line 10:

```make
subdir-ccflags-y += -DCONFIG_DISABLE_AUDIT
```

The define is hard-wired as a compiler flag. It appears in no `Kconfig`
and in no `.config`, so it is invisible to any normal search — the generated
config says `CONFIG_AUDIT=y` and `CONFIG_AUDITSYSCALL=y`, and both are simply
without effect.

It is not Amazon's and not MediaTek's: Amazon's kernel import does not have
it. The community LineageOS 16 kernel added it in 2022 (commit `fa3143493f`,
*"disable audit since proc/ged ioctl still continues to spam"*), after an
earlier attempt through a Kconfig option `DISABLE_AUDIT_LOGGING` did nothing
— the code tests `CONFIG_DISABLE_AUDIT`, a different name. That tree runs
permissive, where every denial is logged and nothing is enforced, so the
spam was the only visible cost. Under enforcing the trade is the other way
round. And the spam does not come back here: with the policy below, 13
minutes after boot the kernel log holds **zero** audit lines.

What follows: `kernel/audit.c` sets `audit_initialized = AUDIT_DISABLED`,
`audit_init()` returns immediately, the `NETLINK_AUDIT` socket is never
created — family 9 is missing from `/proc/net/netlink` — `logd` never starts
its `logd.auditd` thread, and **not one kernel denial is ever logged.**

The trap is that the log does not look empty. Userspace object managers do
their own logging, so denials from `hwservicemanager` and from init's
property service appeared normally. A clean-looking log with dozens of
invisible denials per boot is worse than no log at all: 3 separate
conclusions in this project were drawn from "zero denials", and all 3
were wrong.

Removing the flag turned up **79 denials on the first boot**. Working through
them took 9 rounds:

| round | what came out |
|---|---|
| 1 | the gralloc subchannel pipe (below), battery and `/data/SecureTD` unlabelled, memtrack's ION statistics, `audiofix`'s uevent socket |
| 2 | backlight and `wlan0` unlabelled, 5 MediaTek `/proc` nodes, SafetyNet fingerprinting the device, 2 `mknod` calls |
| 3 | the audio HAL's NVRAM calibration, `/dev/ampc0` pointing at a driver that does not exist |
| 4 | 4 more `mknod` calls, Amazon's provisioning tools, `pvrsrvctl` |
| 5 | `msensord`, `/proc/idme`, `/proc/hps` |
| 6 | directories for GPS and NFC hardware this device does not have |
| 7 | the amonet partition symlink script, running in the `su` domain |
| 8 | PowerVR probing `debugfs` from every process that loads it |
| 9 | `CAP_SYS_ADMIN` for `pvrsrvctl` — see the asymmetry below |

**Capability denials are invisible in permissive mode.** The kernel asks
first through `ns_capable_noaudit()`; in permissive the capability is granted
and the logging branch is never reached. They surface only on the first
enforcing boot. That is why the first enforcing attempt still stopped at 27
services: `pvrsrvctl` needs `CAP_SYS_ADMIN` to bring the PowerVR driver up,
and nothing had ever said so.

**The gralloc subchannel.** The find that explains the camera. PowerVR's
subchannel is a pipe the allocator creates and hands to each client over
hwbinder, so it carries the *allocator's* label. While the allocator lived
inside SurfaceFlinger the pipe was `surfaceflinger`, which apps have been
allowed to use forever. As a standalone service it is
`hal_graphics_allocator_default`, and no rule covered that. Enforcing, the
chain ran:

```
gralloc_subchannel_set_buffer_format: Compositor subchannel write() failed
  → the buffer gets no format
  → dequeueBuffer fails, DequeueBufferWrapper -12
  → KEGLGetDrawableParameters: Native window is invalid
  → eglMakeCurrent → EGL_BAD_ALLOC
  → "Could not connect to camera"
```

One `allow` on the client attribute covers apps, `system_server`, the boot
animation and the compositor at once.

**What was deliberately not allowed.** 3 things stay denied and are only
silenced:

- `com.google.android.gms.unstable` reading `/proc/interrupts`,
  `/proc/modules`, `/dev` and `/sys/block` — SafetyNet fingerprinting the
  device. AOSP blocks this on purpose.
- PowerVR probing `/sys/kernel/debug/ion` and `.../gpu_img` from every
  process that loads it. It had been blocked all along, invisibly, with
  nothing the worse for it.
- `system_server` opening `.vdex` files in the dalvik cache for writing.
  AOSP forbids it in 2 separate `neverallow` rules and ART falls back to
  read-only. Normal on every Android 9 device.

**6 `mknod` calls removed from `init.mt8173.rc`**, each a process per boot
for nothing, and each one a denial under enforcing because AOSP grants
`CAP_MKNOD` only to `kernel`, `init`, `ueventd`, `vold` and `recovery`:

| node | why it had to go |
|---|---|
| `/dev/wmtWifi` | the driver creates it via uevent; `ueventd.mt8173.rc` already sets its mode |
| `/dev/ampc0` | major 151 is not registered at all, and no process ever had it open |
| `/dev/m4u` | major 188 is `ttyUSB` on this device, not M4U — the node pointed at the USB serial driver |
| `/dev/fm` | major 193 unregistered; this device has no FM radio |
| `/dev/Vcodec`, `/dev/devmap` | both drivers register a class, so uevent creates the nodes |

**5 more services now run confined** instead of as `init`: `pvrsrvctl`,
`msensord`, `amzn_drmprov_check`, `amzn_dha_hmac`, and the amonet symlink
script. That last one was starting in the `su` domain — which does not exist
in a `user` build, where the line would have been silently ineffective and
left `boot` and `recovery` pointing at the partitions amonet swaps.

**The mistake this cost, twice.** 4 domains asked for `CAP_DAC_OVERRIDE`: `amzn_prov` (Amazon's `amzn_drmprov_check` and `amzn_dha_hmac`), `kisd`, `wmt_loader` and the kernel thread `mtk_wmtd`.
None of them can be granted it — `domain.te` restricts the capability by
`neverallow` to a list that only accepts types from the public policy, and a
device domain is not one. They were silenced with `dontaudit` and the comment
said they "work without it anyway, measured".

That measurement was taken in permissive mode, where the capability is
granted — and, worse, where it is not even logged, because the kernel asks
first through `ns_capable_noaudit()`. "It works and there is no denial" means
nothing there.

Enforcing, 2 of the 4 broke:

- `amzn_prov`: `amzn_drmprov_check` and `amzn_dha_hmac` exited with status 255.
- `wmt_loader`: it could not open `/dev/wmtdetect` and spun in
  `Can't open device node(/dev/wmtdetect) count(639)`. The whole combo chip
  never came up: `6620_launcher` waited forever on
  `service.wcn.driver.ready`, the driver never registered `/dev/stpbt` or
  `/dev/wmtWifi`, Bluetooth crash-looped in
  `hci_layer_android.cc(78): Check failed: status == Status::SUCCESS`, and
  **Wi-Fi was simply off**. 6 tombstones in 30s.

The pattern was the same in the 3 domains that touch device nodes (`kisd` included, which had not visibly failed), and so was the fix — the one
AOSP writes directly above its own list: *"Instead of granting them it is
usually better to add the domain to a Unix group or change the permissions of
a file."*

| service | runs as | wants | owner of the node | fix |
|---|---|---|---|---|
| `amzn_drmprov_check`, `amzn_dha_hmac` | root, group `system` | `/dev/trustzone` | `system:drmrpc` 0660 | add group `drmrpc` |
| `kisd` | root, group `system` | `/dev/trustzone` | `system:drmrpc` 0660 | add group `drmrpc` |
| `wmt_loader` | root, group `root` | `/dev/wmtdetect`, `/dev/stpwmt` | `system:system` 0660 | add group `system` |

Root does not bypass file modes without the capability, and `uid 0` is not
the owner when the owner is `system`.

The fourth, the kernel thread `mtk_wmtd`, really is harmless — but that is now
established by a functional test rather than by assumption: `/dev/wmtdetect`,
`/dev/stpwmt`, `/dev/wmtWifi` and `/dev/stpbt` all present, Wi-Fi with an
address, Bluetooth on and not crashing.

Every deployment since then runs that test. "Zero denials" is not evidence
that anything works.

### The entire device SELinux policy was silently dropped

**Fixed.** The policy builds, it loads, and the ROM runs **enforcing**. The
claim of zero denials made here first was wrong: one denial, repeated every
second, kept `guiext-server` from finding `SurfaceFlinger` and with it
stopped all hardware video decoding - see *`guiext-server` crashed at
every hardware-decoded video* below. The whole chain, because every link was its own defect:

`BoardConfig.mk` sets `DEVICE := device/amazon/suez` and then uses
`$(DEVICE_PATH)` for every `BOARD_SEPOLICY_DIRS` entry. The variable is
defined nowhere — the same file uses `$(DEVICE)/include` correctly. The paths
expanded to `/sepolicy`, `/sepolicy-mtk/...` from the filesystem root, and
`system/sepolicy/Android.mk` filters non-existent paths through `$(wildcard)`
**without a single warning**. 422 files, 16,804 lines, gone.

Defining the variable surfaced everything that had never been compiled:

| stage | what came out |
|---|---|
| parse | 3 errors: `debugfs_wakeup_sources` declared twice (AOSP 9 ships it), domain `hostapd` gone in Pie, `vold_socket` gone in Pie |
| `neverallow` | **79 violations** |
| `sepolicy_tests` | 11 `/proc` types missing `proc_type`, 9 `/vendor` types missing `vendor_file_type`, 42 `/data` types missing `core_data_file_type` |
| property contexts | `sys.rpmb.ready` defined twice |

**The 79, worked through one at a time.** 52 of them were one rule:
MediaTek grants `CAP_DAC_OVERRIDE` — the right to ignore file permissions —
to 52 domains, where AOSP keeps an allowlist of 18. Checked against the
device:

- **44 have no binary in the ROM at all.** Almost all telephony (`rild`,
  `mtkrild`, `viarild`, `md_ctrl`, `ppp`, `atcid`, …) — this is the Wi-Fi-only
  model with no modem — plus factory tools and a fingerprint sensor the device
  does not have. Dead weight.
- 6 exist but do not run, among them `surfaceflinger`, which does not even
  hold the capability (`CapEff 0x800000`, only `CAP_SYS_NICE`).
- 2 run as root with the full set: `adbd` and `kisd`. `adbd` was added to
  AOSP's allowlist — on a userdebug build it is root anyway, so removing the
  right wins nothing and could break `adb`. `kisd` could not be: the allowlist
  is also compiled into the platform-only policy, which knows no vendor
  domains.

The remaining 27 were individual, and every one was either dead or a hole
AOSP forbids for good reason:

```
allow untrusted_app mediaserver:file read        any app reading the
                                                 mediaserver's process files
allow untrusted_app_25 proc_stat:file read       /proc/stat, closed to apps
                                                 in Pie
allow isolated_app sysfs_devinfo:file read       the sandbox for foreign code
allow radio ccci_fsd:file read                   modem file service, no modem
allow nfc surfaceflinger:file read               no NFC on this device
allow {init,vendor_init,radio} sysfs_keypad_file:dir create
```

The last one had a cause worth naming: MediaTek declares
`type sysfs_keypad_file, file_type, sysfs_type;`. AOSP never declares a sysfs
type as `file_type` — doing so pulls in AOSP's broad `init` rules over
`file_type` and lets them apply to sysfs. One word, 3 violations.

**5 services were running as `init`.** Found while collecting denials —
the worst case, because `init` may do anything:

| service | why it had no label |
|---|---|
| `android.hardware.drm@1.1-service.clearkey` | AOSP's `file_contexts` matches only `drm@1.0-service` |
| `vendor.lineage.livedisplay@2.0-service-mediatek` | `vendor/lineage/sepolicy/` does not exist in this tree at all |
| `6620_launcher` | MediaTek labels only `/vendor/bin/wmt_launcher`; here the same program has another name |
| `autokd`, `audiofix` | no domain anywhere |

All 5 now run confined. `guiext-server` was a sixth: MediaTek labels it
under `/system/bin`, where it lived before the Treble split; here it is in
`/vendor/bin`, so `init` complained on every boot about a missing domain
transition.

**Result:** 73 MediaTek rules in the loaded policy where there were zero, the
binary policy 384KB → 631KB, the vendor file contexts 7KB → 45KB.

**What actually blocked enforcing.** Not the registration itself, but a line
in `BoardConfig.mk`:

```make
SF_START_GRAPHICS_ALLOCATOR_SERVICE := true
```

Set, it compiles configstore with `-DSTART_GRAPHICS_ALLOCATOR_SERVICE`, and
`main_surfaceflinger.cpp` then loads the graphics allocator *into its own
process* through `registerPassthroughServiceImplementation<IAllocator>()` and
registers it on `hwservicemanager` itself. That was the denial:

```
avc: denied { add } for interface=android.hardware.graphics.allocator::IAllocator
     scontext=u:r:surfaceflinger:s0
```

It cannot be allowed: registering is reserved for
`hal_graphics_allocator_server`, and `surfaceflinger` is `coredomain`. 3
ways around it were tried and all 3 are wrong:

- `dontaudit` only silences the message; the denial remains. **This is what
  broke the boot in the first place** — the log went quiet and looked clean.
- `hal_server_domain(surfaceflinger, …)` makes SurfaceFlinger a
  `halserverdomain`, which may not execute programs (`hal_neverallows.te:54`).
  SurfaceFlinger does.
- the bare `hal_graphics_allocator_server` attribute violates
  `attributes:278`: such a domain may not fork. SurfaceFlinger does.

The flag is meant for devices with no standalone allocator service. This one
has one: `hidl.mk` ships `android.hardware.graphics.allocator@2.0-service`,
the vendor manifest declares `IAllocator` as `hwbinder`, and it runs as
`vendor.gralloc-2-0` in `hal_graphics_allocator_default`. Both were
registering and SurfaceFlinger won the race. Removing the line makes
SurfaceFlinger a plain client — what Treble intends — and the denial is gone.

The test in configstore reads `ifneq ($(SF_START_GRAPHICS_ALLOCATOR_SERVICE),)`.
*Any* non-empty value enables it, `false` included. The line has to be absent,
not wrong.

### Telephony on a device that has none

The FireHD10 2017 in this configuration has no modem and no SIM slot:
`pm list features` lists no `android.hardware.telephony`, and 44 of the 52
MediaTek daemons the vendor policy names have no binary in the ROM at all.
5 packages were shipping anyway.

**What it actually cost**, measured rather than assumed:

| | |
|---|---|
| `com.android.phone` memory | **10.7MB PSS** — not the 59MB that `ps` reports, which counts shared zygote pages |
| its CPU | **1.08 seconds in 4.3 hours** |
| Telecom, TelephonyProvider | never started at all |
| disk on `/system` | **22MB**, on a partition that was then (2026-10-28) **95% full with 90MB left** |

So the honest framing is disk, not speed. A quarter of the remaining
headroom is still worth having.

**Verified before changing the build.** The 5 directories were moved out
of `/system` and the device rebooted: functional test fully green, Settings,
Contacts, Play Store, Spotify, browser, camera, clock and LineageParts all
launch, **zero crashes, zero ANRs**. Contacts logs
`TelecomManager: Telecom Service not found` — a warning, not an error. The
Settings network page shows Wi-Fi and data usage with no mobile entry.

**Why the patch is in `build/make` and not in the device tree.** This is the
part worth writing down. The obvious move is

```make
PRODUCT_PACKAGES := $(filter-out TeleService Telecom ...,$(PRODUCT_PACKAGES))
```

at the end of the device's product makefile, after all the inherits. It does
nothing. In Android 9, `inherit-product` does not append the inherited
*values*:

```make
define inherit-product
  $(foreach v,$(_product_var_list), \
      $(eval $(v) := $($(v)) $(INHERIT_TAG)$(np))) \
  ...
```

It appends an **inheritance tag**, and the graph is resolved later into
`PRODUCTS.<makefile>.PRODUCT_PACKAGES`. At the point the device makefile runs,
`PRODUCT_PACKAGES` holds tags, not names, so there is nothing for
`filter-out` to match.

2 things made this harder to see than it should have been:

- `get_build_var PRODUCT_PACKAGES` returns an **empty** string at that stage.
  A check of the form "is TeleService still in the list" therefore answers
  "no" for every package, including ones that are very much still there. The
  first run of this check reported success and was worthless.
- `out/target/product/<device>/system/` is incremental. The build adds and
  replaces, it does not remove what has dropped out of `PRODUCT_PACKAGES`, so
  the stale APKs keep getting packaged into the image. Even after a correct
  change, the 5 directories have to be deleted from the output tree once.

The names appear literally only in `build/make/target/product/core.mk` and
`core_base.mk`, so that is where they are removed. `Telecom` additionally had
to go from `PRODUCT_SYSTEM_SERVER_APPS` in the same file, or dexpreopt would
prepare a package that no longer exists.

### `dumpsys` kills the audio service

```
#00 pc 00000000  <unknown>
#01 android.hardware.audio@2.0-impl.so (Device::debug(...))
#02 android.hardware.audio@2.0-impl.so (Device::debugDump(...))
#03 android.hardware.audio@2.0-impl.so (PrimaryDevice::debugDump(...))
```

Every `dumpsys media.audio_flinger` - and so every bug report - crashes the
audio HAL: AOSP's wrapper calls the legacy HAL's `dump` function without
checking it, and MediaTek's HAL leaves it unset. 4 crashes in a row, each at
the second of a `dumpsys` call, nothing in between. `init` restarts audio and
playback resumes, but whatever was playing drops out. Fixed with a null check for `dump` in `Device::debug` and `Stream::debug`
(`hardware/interfaces`, carried as a patch in the device tree). Verified: the
HAL keeps its process ID across a `dumpsys`, and no tombstone appears.

The crash had a second victim: every restart of audioserver took AudioFX's
effects with it, and AudioFX never built them again for a session that was
still playing. A change that rebuilt them when a session was reported again
was tried and taken back in the second review round - every playback start is
reported twice in the normal case, so healthy effects were torn down and built
again each time. With the HAL no longer crashing, audioserver restarts are
rare; after one, the next track gets its effects again.

On the built-in speaker AudioFX greyed out bass and virtualizer ("Effekt fuer
Lautsprecher-Modus nicht verfuegbar"): AOSP's effect library switches both off
for speakers, and AudioFX follows it. On a tablet the speakers are what is
listened to, so both stay on there now, in the library and in AudioFX. The
library on the device was not even AOSP's: `proprietary-files.txt` pulled
Amazon's Fire OS 5 copy of `libbundlewrapper.so`, and the blob copy rule
overwrote the one built from source. It is out of the blob list; the build's
own takes its place.

### Screen recording killed the codec service

```
Fatal signal 31 (SIGSYS) ... media.codec
#03 libc.so (tee+8)
#04 /system/vendor/lib/hw/gralloc.mt8173.img.so
```

The first screen recording ended after 3KB, and SystemUI crashed with it.
MediaTek's hardware H.264 encoder cannot read from a surface (it lacks the
`storeANWBufferInMetadata` extension), so recording uses the software encoder,
which reads the frames through PowerVR's gralloc. That calls `tee()`, which the
seccomp policy of `media.codec` did not list, and minijail aborted the whole
codec service. `tee: 1` in `seccomp/mediacodec-seccomp.policy` fixed it. The
recording service also no longer lets an encoder failure escape: it ends the
recording and keeps what was written, instead of taking SystemUI down.

### Video recording: six defects in a row

The camera took photos but never a video. Each fix uncovered the next defect:

1. **Sizes the sensor does not have.** `media_profiles.xml` promised 1080p
   (and CIF, QVGA, 720×480) for a camera whose HAL lists 1280×720 at most.
   `CameraSource` refused the size and recording stopped at once. The
   profiles now carry only what each sensor delivers: rear up to 1280×720,
   front 640×480. Apps read them through Zygote, which preloads them, so a
   change needs a reboot to show.
2. **A constructor that did nothing.** The Fire OS 5 camera blob builds its
   recording buffers with Android 5.1's `GraphicBuffer(w, h, format, usage)`.
   `libshim_ui` stood in for it with an empty function: the object was never
   built, and the camera HAL crashed on the first reference (`incStrong` on
   a null `mRefs`). The shim now builds a real Android 9 `GraphicBuffer`.
3. **Too little memory for it.** The blobs allocate 128 bytes for that object
   (`movs r0, #128` before `operator new`) - Android 5.1's size. Android 9's
   is 144 on 32 bit, so the constructor would have written past the end of the
   allocation. `fix-graphicbuffer-size.py` raises 8 such allocations in
   5 blobs to 144; the shim refuses to build if the object ever outgrows
   that.
4. **A pointer from another process.** Asked for metadata buffers, the HAL
   puts a gralloc handle pointer of its own process into them. In Android 5
   the encoder lived in that process; in Android 9 it does not, and the
   pointer is meaningless there - `mediaserver` even crashed passing it on.
   `ro.camera.recording.yuv_only` makes `CameraSource` ask for real YUV data
   in shared memory instead, which crosses processes. One copy per frame.
5. **Codec parts loaded from the wrong place.** The front camera records
   MPEG-4. MediaTek's driver loads that encoder - and the VP8, VP9 and VC-1
   parts - from `/system/lib`, where Fire OS 5 kept them; here they are in
   `/vendor/lib`. The load failed unchecked, and the driver called through a
   null pointer, killing `media.codec`. `fix-vcodec-paths.py` rewrites the
   5 paths in place. VP9 video in the browser now decodes on MediaTek's
   hardware decoder (checked with a VP9 WebM).

6. **MediaTek's H.264 encoder ignores the bitrate.** In dim light the rear
   camera's files came out at about 50Mbit/s against the 9 asked for,
   roughly 435KB per frame, with P-frames as large as I-frames. Measured
   at night, on an almost black picture, the target made no difference
   either: 2Mbit/s asked gave 4.96Mbit/s, 9Mbit/s asked gave 5.02. The
   encoder runs at a fixed quantisation whatever it is told. Every way in
   was tried and none reached its rate control: the bitrate in the port
   definition (it does arrive - the disassembly shows it copied into the
   driver's settings), the same value again as a runtime change
   (`OMX_IndexConfigVideoBitrate`, which the component turns into the
   driver's "adjust bitrate" call before the next frame), MediaTek's
   debug property `mtk.venc.h264.set.bitrate`, and the normal hardware
   path instead of the secure one (`ro.mtk_sec_video_path_support=0`).
   The fix is the other encoder: MediaTek's H.264 encoder is taken out of
   the codec list, and Android's software encoder takes over. It needed
   2 small changes. It now accepts MediaTek's YV12 - the planar format
   the camera delivers its video frames in, I420 with the two colour
   planes swapped - by swapping the plane pointers, no copy; checked with
   a synthetic red frame through encoder and decoder (Y 82, U 90, V 240
   back for 81, 90, 240 in). And every I-frame is an IDR frame, so a
   recording can be seeked; the AOSP default is one entry point per 1000
   frames. Result: 4.6Mbit/s for the same dark scene at the 9Mbit/s
   target, the bitrate followed when lowered, an IDR frame every 30
   frames, 16.7 frames a second as before, and the CPU three quarters
   idle while recording. Playback still uses MediaTek's hardware decoder.
   The software encoder also takes surface input, which MediaTek's never
   did, so apps that encode from a surface get H.264 now.
   By day, indoors (ISO 570): 30s at 5.0Mbit/s, 16.7 frames a second -
   the exposure, not the encoder, sets that rate - with no frame lost;
   `media.codec` used 124% of one core, about 7.5% per frame. Encoding
   moving, noisy 720p frames flat out reached 66 to 71 frames a second at
   exactly 9Mbit/s, so the 30 a second of bright light leave headroom;
   no faster speed preset needed.
   MediaTek's MPEG-4 encoder, which the front camera records with, does
   keep to its target - 0.32Mbit/s for 0.3 asked, against 0.97 for 3.5 -
   so the front camera stays on it.

Verified on a Fire HD 10 (2017): rear 1280×720 H.264 with AAC, front 640×480 MPEG-4,
both play back; photos still work.

### `guiext-server` crashed at every hardware-decoded video

```
pid: 385, tid: 425, name: Binder:385_1  >>> /vendor/bin/guiext-server <<<
signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x4b0
  #00 libgui.so       BufferQueueConsumer::getReleasedBuffers(unsigned long*)+356
  #01 libgui_ext.so   GuiExtPoolItem::createBufferQueue(…)+152
  #02 libgui_ext.so   GuiExtPoolItem::GuiExtPoolItem(…)+684
  #03 libgui_ext.so   GuiExtPool::alloc(…)+420
```

**Solved, on 2026-10-28.** It was not the camera and not a race: the crash
came at the start of every video MediaTek's decoder played (a VP9 WebM in the
browser, a recording in the gallery), because the decoder asks guiext-server
for a buffer queue pool each time.

The registers gave it away once read against the right binary. The faulting
instruction is `str x25, [x19]` - `*outSlotMask = mask` at the end of
`getReleasedBuffers` - with `x19 = 0x4b0`. The arguments were `x1 = 0x4b0` and
`x2 = 0x780`: 1200 and 1920, the screen. The blob meant
`setDefaultBufferSize(1200, 1920)`. It calls through the virtual table by
slot, laid out as in Android 5.1, and Android 9's table has one entry more
ahead of `acquireBuffer`:

| | Android 5.1 (Fire OS libgui) | Android 9 |
|---|---|---|
| slot 10 | `setDefaultBufferSize` | `getReleasedBuffers` |
| slot 11 | `setDefaultMaxBufferCount` | `setDefaultBufferSize` |

Both tables read from the libraries themselves: the stock `libgui.so` from
the device dump, Android 9's from the linker output before its relocations
are packed.

Correcting that one call would only have reached the next: the pool's
acquire, release and connect are off by the same slot, and would then run
the wrong functions silently. `fix-guiext-pool.py` makes `GuiExtPool::alloc`
return `INVALID_OPERATION` straight away. The decoder has an error path for
exactly that ("GuiExt alloc return error") and took it before too - after the
crash. Verified: a VP9 and an H.264 video play, guiext-server keeps its pid,
no tombstone.

**How it got there.** A null check in `getReleasedBuffers` was first reported
as the fix. It never fired (`no BufferQueueCore` logged zero times): the
"null" was the misplaced size argument, not `mCore`. It stays in the tree as
harmless defensive code. On the first enforcing build the service then looked
healthy only because it was stuck: without
`allow guiext-server surfaceflinger_service:service_manager find` it retried
the `SurfaceFlinger` lookup once a second, and every hardware decode stopped
after the third buffer - black at 0:00, no error. That rule brought video back
and the crash with it, which led to the analysis above.

### The system restarted on every ANR

At 03:22, with nobody using the tablet, the whole system restarted:
`SensorService` had aborted inside `system_server` with *sensor poll failed
(Function not implemented)*. It reproduces on demand: one `kill -3` to
`system_server` - the signal Android sends it for the stack traces of every
app that stops responding - and it goes down within a second.

MediaTek's sensor HAL wrapper (`android.hardware.sensors@1.0-impl-mediatek`,
in the device tree) is also loaded straight into `system_server`. The signal
interrupts the legacy module's `poll()`, which returns `-EINTR`; the wrapper
passes every negative value on as `INVALID_OPERATION`, and `SensorService`
treats any poll error as fatal. Measured with a temporary log line: `poll
returned -4, errno 4`. The wrapper now simply polls again on `-EINTR`.
Verified: 5 `SIGQUIT`s in a row, native stack dumps of `system_server` and
of the sensor HAL - same `system_server`, sensor service registered, both
sensors running. Before, the first `SIGQUIT` was enough. An ANR in any app,
a bug report, or `dumpsys` collecting traces could restart the tablet.

*Correction, 2026-11-01:* the library that is actually loaded - into
`system_server` and into the HAL service - is AOSP's generic
`android.hardware.sensors@1.0-impl` from `hardware/interfaces`; the device
tree's `-impl-mediatek` is built but never loaded (both processes' memory maps
show only the generic one). The fix had been made in the wrong file and the
crash came back with a GPU reset. It now lives in the generic implementation
(`device/amazon/suez/patches/hardware/interfaces/0004-sensors-poll-again-instead-of-failing.patch`,
carried in `patches/device_amazon_suez/`) and polls again after
`-EINTR` and, after a short pause, after any other error. Verified again: 5
`SIGQUIT`s and 4 GPU resets, `system_server` unchanged.

### Review before the full build, round 1

3 independent reviews of everything changed so far - browser; SystemUI,
Settings and launcher; device tree, HALs, blob patchers and scripts - each
finding checked against the code before anything was changed. Fixed:

- **Building from scratch would have gone wrong in 3 places.** The order
  in BUILDING.md applied the device tree's patches before this project's,
  which adds one of them (the audio HAL fix) and changes the list of drivers
  to extract; `apply-patches.sh` lost every blob patcher's failure in a pipe;
  and the `Android.bp` for one vendor blob was never copied. Order, exit
  status and copying are fixed; a patcher now fails on a missing file once
  the drivers are extracted, and says "not extracted yet" before.
- **Downloads handed the site's cookie to whatever host they redirected to.**
  Android's DownloadManager sets every request header again on each hop.
  Fixed in DownloadProvider itself, so it holds for every app: cookie and
  login go to the host the download was started for, not further.
- **3 services could read and write all of sysfs** - LiveDisplay, the
  Wi-Fi calibration `autokd` and `audiofix`. Each needs one node; they now get
  exactly that one (2 new labels, and AOSP's `sysfs_switch` for the
  headset switch). Verified: all 3 run, no denial.
- **A failed screen recording start would have taken SystemUI down** -
  Android kills an app whose service is started for the foreground and never
  gets there. It now gets there first; a failed start leaves no empty file;
  another app's capture stops ours cleanly; an encoder error keeps what was
  recorded.
- **The usage widget kept sampling after it was removed.** Inside
  `onDetachedFromWindow` the view still counts as attached. 4 overrides
  became one (`onVisibilityAggregated`), which also fixes it.
- **The status bar switch wiped Expanded desktop's per-app settings.** It now
  changes only its own entry of the shared policy string.
- **Browser:** one renderer loss counted once per open tab, so 3 tabs
  could halt a page after a single low-memory kill (now only the tab in front
  counts); the chooser's answer was a broadcast every window - and any app -
  could receive (now per window and to the browser only); "Install" could be
  tapped before the app's icon had loaded, leaving the favicon on the home
  screen for good; downloads of manifests and icons had per-read timeouts but
  no deadline; a web app's notification outlived a crashed window; addresses
  still reached the log in 2 places.
- **Edge gestures:** a touch handed on to the app was replayed with one
  timestamp for all its moves, giving flings the wrong speed.
- **Smaller:** the screenshot tile announced itself as a switch; German texts
  for signature spoofing were missing; a client-side spoofing check in
  `Activity.java` that never answered the app is gone (the check that
  matters is in PackageManagerService); the power HAL ended a running touch
  boost with every app start.

Removed as no longer needed, same behaviour: a duplicate aspect-ratio parser,
a dead ProGuard rule, a per-page block counter that only fed a log line and
mixed tabs up, state kept for a renderer loss that a plain field already
held, a flag duplicating `mArrow != null`, a summary set by hand that the
preference shows by itself, and 5 one-off scripts that read archives the
repository does not have - one of them would have made the device patch fail
if run before it.

Looked at and left, with reason: `priv_app` may read `/proc/stat` for the
widget (only preinstalled privileged apps; untrusted apps keep AOSP's ban);
`sysfs_devinfo` stays readable by apps, because MediaTek's GPU driver runs in
every app process and may need the chip identifier.

### Review before the full build, round 2

3 more reviews: the round-1 fixes themselves, the patches not yet looked
at (kernel, frameworks_native, build, sepolicy, lineage-sdk, the MediaTek port
in frameworks_av), and the Windows installer. Fixed:

- **The download fix could be walked around.** A permanent redirect to another
  host was stored as the download's new address, and a resumed download then
  started there - with the credentials. A permanent redirect that leaves the
  host is no longer stored, and https to http on the same host counts as
  leaving it.
- **The status bar switch still removed too much** - every status bar entry
  of the shared policy, Expanded desktop's own per-app ones too. It now
  removes exactly its own.
- **A blob patcher could skip silently**: the patchers tested different
  directories for "extracted", and one layout made a real tree look empty.
  One test for all of them now; checked both ways.
- **Edge gestures:** a cancelled touch during the hand-over left the app with
  a finger down. **Private tabs:** with several of them waiting for their
  renderer, closing one ended the session for the others. **Browser:** the
  renderer-loop halt could expire before it was used; the download deadline
  now covers redirect hops. **Screen recording:** no virtual display counts
  as a failed start.
- **Scripts:** the blob extraction reported `tail`'s exit status instead of
  its own; `flash-rom.sh` took a leading option for the ZIP's name.

Simpler, same behaviour: a fixed long-swipe fraction became a constant, the
gesture preferences no longer keep a second copy of their state, a one-file
loop became an `if`, and the Snap patch is gone - Snap is not built.

Found and deliberately left: in the MediaTek camera port that the device
tree applies to frameworks/av, `lockIfMessageWanted()` returns "locked"
without locking while the stock callbacks still unlock - a possible race in
cameraserver, and `ColorConverter::isValid()` returns an error code as
`true`. Both come from the device tree's own patches, shared by MediaTek
ports of LineageOS; changing them here would make those patches no longer
apply, and the camera works with them as they are. The GPU table's efuse
check was not bypassed by the clock patch: stock code returns before it as
well once the MT6311 driver is built.

The Windows installer review found real dangers in the unlock steps (a
read-back check that reads the wrong place, cancel holes during the
preloader write, a failed TWRP install taken for success). It is not
released; these are fixed before it is.

### Review before the full build, round 3

A last pass over all of this project's code, and the documentation read
against the patches. Fixed:

- **A long press on the screen recording tile took SystemUI down.** The tile
  has no settings page and returned no intent; the default long-press handler
  passes that on unchecked. It now does nothing, as the screenshot tile's
  long press already did something of its own.
- **"Back to the app" in a web app window always started over.** It stepped
  back with `goBack()` and read `getUrl()` at once, but going back is
  asynchronous. It now picks the last in-scope page from the history list.
- **A fresh tree did not build by the instructions.** The device tree's
  camera blob patcher rejects the Fire OS 5.3.6.4 blob and stops
  `extract-files.sh`; its tolerant replacement now ships in the device patch.
  `extract-blobs.sh` pulled whole directories and missed `bin/`, `usr/` and
  firmware; it now pulls exactly the device tree's list. Two of the device
  tree's own patches, already contained in this project's in revised form,
  failed `apply-device-patches.sh`; they are now reported as superseded.
- **Documentation** that no longer matched: Snap still listed as a fix, the
  `guiext-server` crash described as open, the CPU clock table as unlocked,
  the patch size from an early state.

Simpler, same behaviour: a power mode in `set-mode.sh` that duplicated the
standard one is gone (battery saver does that job now), the Skia stub is
built from its source file instead of an empty one written on the fly, a
contradicting second explanation in `init.mt8173.rc` is gone, and unused
imports are removed.

Found and left: uninstalling a web app leaves its record and icon in the
browser's storage. They are skipped before they are read, and removing them
safely would need to tell a cancelled install from one still waiting for the
launcher.

On the test device, after the full build was flashed: the camera test passed 14 of
14 with zero denials and zero crashes, once 2 things were settled. The test
script now starts the camera app explicitly in photo mode - after a video
recording the app reopens in video mode and the shutter records instead of
taking a photo. And MediaTek's camera 3A thread looks up the battery state for
flash limits on every start; suez has no flash, so the lookup is silenced with
a `dontaudit` rule rather than allowed.

### Jelly: what a review of the browser turned up

Jelly is LineageOS 16's browser, frozen with that branch. Read end to end
before building on it, it had these:

| | | |
|---|---|---|
| **Location for every site** | Once the browser held the location permission, `onGeolocationPermissionsShowPrompt` granted it to *any* origin without asking. Now each site asks once; the answer is kept per site and cleared together with the cookies | privacy |
| **App window reachable from outside** | (introduced and fixed here) The web app window was exported. Another app could have opened any address in a window that looks like the installed app, without an address bar. Not exported now - the launcher starts pinned shortcuts on Jelly's behalf, verified - and it only ever navigates within the app's scope | spoofing |
| **Crash from a page** | (introduced and fixed here) A `<link rel="manifest">` pointing at `file:`, `ftp:` or `jar:` handed the manifest loader a connection of another type; the exception on its worker thread would have ended the browser. Only `http(s)` and inline `data:` are fetched now | crash |
| **Pages could reach `file://` and `content://`** | Both default to on for apps targeting API 28. Off | hardening |
| **File upload never worked** | The chooser was started without asking for a result. The page never got its file, and because the callback was never answered, no second chooser would open. Verified: opens, cancels, opens again | bug |
| **Downloads behind a login** | `DownloadManager` fetched without the session's cookies and with its own user agent - anything behind a login came back as the login page | bug |
| **Baidu suggestions over `http://`** | everything typed in the address bar, in clear text | privacy |
| **Renderer loss crashed the browser** | see [Status](STATUS.md): no `onRenderProcessGone` | crash |
| **Every visited address went to the suggestion server** | The address bar is an `AutoCompleteTextView`. Each page load set its text twice - the URL, then the title - and every `setText` starts the completion filter, which asked the search engine for suggestions. Found in the log as a Google suggestion request for a `data:` URL nobody typed. Now set with `setText(text, false)`; only typing asks | privacy |
| **The pull-to-refresh guard never reached Java** | (introduced and fixed here) The page reported inner scrolling through a `@JavascriptInterface` method. ProGuard saw no Java caller and stripped it: `JellyPtr.set is not a function` on every touch. The project's ProGuard file still held the template's placeholder class name. Kept by annotation now | bug |

**A second review**, by an independent reviewer that knew the code but not
the reasoning behind it, read the browser and launcher changes again. Each
finding was checked against the code before anything was changed; one was
not confirmed and left alone.

| | | |
|---|---|---|
| **Any app could start anything as the browser** | (upstream) The "open with" chooser hands its answer back by broadcast, and the browser started whatever intent it found in it. The receiver was registered at run time and so open to every app: one broadcast, and the browser started an intent of the sender's choosing with its own identity, its unexported windows included. All four internal receivers - chooser, picture in picture buttons, web app controls, pinned app - now require a signature permission only the browser holds | security |
| **Page scripts could reach the browser from any frame** | (introduced and fixed here) Three `@JavascriptInterface` objects carried page state to Java. They are injected into every frame, ad iframes too, and cannot tell who called: a frame could fake a playing video and so open a floating window on Home, switch pull-to-refresh off, or lock the screen - and `lock(null)` crashed the browser. Replaced by one `addWebMessageListener` channel, which reports the sending frame: page state only from the main frame, orientation only while the browser itself shows something fullscreen. Tested with a hostile test page: all three attempts without effect, the browser kept running | security |
| **Manifest and icons fetched over plain http, redirects followed blindly** | (introduced and fixed here) The app, not the page, makes these requests, outside mixed content blocking: an https page could make the browser reach a device on the local network. https only now, each redirect checked | security |
| **Web app scope as a text prefix** | (introduced and fixed here) A scope without a path, `https://example.com`, also took in `https://example.com.evil.net/` and hid the bar that shows the user they left the app. Origin compared exactly, then the path - also in link handling | spoofing |
| **Endless reload** | (introduced and fixed here) A page that takes its renderer down every time was reloaded every time. The third loss within 30 seconds stops it; the page stays blank with an offer to try again | bug |
| **Private tab lost its logins on renderer loss** | (introduced and fixed here) The rebuilt tab started a new private session. Now a renderer loss keeps the session, closing the tab ends it at once | bug |
| **Private sites stored and logged** | (introduced and fixed here) The per-site blocker switch stored the host also from a private tab, and the log recorded every visited address. The switch is hidden in private tabs; addresses are no longer logged at all | privacy |
| **Chooser in web app windows did nothing** | (introduced and fixed here) Only the browser window received the chooser's answer. Moved into the base class of both windows | bug |
| **A late manifest landed on the next page** | (introduced and fixed here) The answer can take seconds; if the user had moved on, the install button offered the previous site's app. Ignored unless the page is still the same or in that app's scope | bug |
| **Floating window behind the share sheet** | (introduced and fixed here) Opening the share sheet or file picker counted as leaving the browser and sent a playing video into picture in picture. Only Home and Recents do now | bug |
| **Launcher: a failed query emptied the web apps** | (introduced and fixed here) A failed shortcut query returns an empty list, which read as "all uninstalled". The result is checked now; uninstalling runs off the UI thread; a changed icon is picked up | bug |

Not confirmed: that the launcher's change in `ShortcutsChangedTask` reopens
an upstream race. The removal only acts on shortcuts the system reports as
no longer pinned in a fresh query - the very check upstream's race comment
refers to.

**Private tabs shared cookies with normal ones** - fixed. They were in the
same WebView profile, and the browser only switched cookie acceptance off
globally while a private tab was in front, for every normal tab as well.
With androidx.webkit 1.10.0 each private session gets a profile of its own
(own cookies, storage, cache). A loaded profile counts as "in use" until
the process ends, so deleting it at once fails; instead every session starts
a fresh one and old ones are deleted when free - at the latest with the first
page after the next start. Tested with httpbin.org: normal and private tab
each see only their own cookie, a new private session sees none, and after a
restart both old private profiles were gone.

And not fixable at all: **the engine.** Chromium 138 is the last release for
Android 8 and 9, so security fixes in the engine end there.

### Review round 4

- **Low quality video took `mediaserver` down.** The camera profiles named
  176×144 for `low`, `qcif` and their time lapse variants - what the video
  capture intent records with `videoQuality=0`, as messengers ask for. At
  that width MediaTek's camera pads every row to 192 bytes (chroma 96), so
  a frame holds 41,472 bytes instead of 38,016. `MediaCodecSource` copied
  the frame into the encoder's input buffer without comparing sizes - Android
  10 added that check, Android 9 lacks it - and wrote past its end. The
  recording stood at 00:00 with a 3KB file. Both fixed: the check is in
  (an oversized frame ends the recording with an error instead), and the
  profiles go down to 640×480, which the camera delivers without padding,
  on both cameras. Verified: `videoQuality=0` records 640×480 H.264, colours
  right.
- **MediaTek's YV12 was offered by every software encoder.** Only the H.264
  encoder swaps the chroma planes for it; MPEG-4, H.263 and VP8/VP9 would
  have taken V for U. The format is now offered by the H.264 encoder alone.
- **`mIDRInterval` could become 0** from a client's P-frame count that
  overflows. Falls back to the default now.
- **The power HAL could pin the clock.** Had its timer thread failed to
  start, the first app start would have raised the minimum clock for good.
  Without the thread no boost is applied at all.
- **`flash-rom.sh`** waited forever when TWRP came up in sideload mode,
  reported a size mismatch when the push had been skipped for lack of space,
  and left a partial zip in TWRP's RAM disk before falling back to sideload.
- **The browser's full name** was marked untranslatable while 78 languages
  translated it. The translations ("Navegador ON-FireLOS", …) keep the name
  and read better, so the source now allows them.
- **Apps were never moved between foreground and background.**
  `system_server` sorts every app into the `top-app`, `foreground` or
  `background` cpuset as it changes state. That means writing another uid's
  task into the group, which cgroup v1 only allows root - unless the group
  has an `allow_attach` hook. `cpuctl` had one, `cpuset` did not: every move
  failed with `add_tid_to_cgroup failed ... Permission denied`, apps behind
  the screen kept all 4 cores, and the app in front never reached
  `top-app`. With the hook from Android Common, checked: the browser in
  front is in `top-app`, after Home in `background` (cores 0-1), zero
  failures.
- **The test scripts passed things they had not seen.** `verify-camera.sh`
  counted a second photo as "second camera" even when switching had failed
  and the rear camera took both; it now compares the dimensions (rear
  1600×1200, front 640×480) and retries opening the options menu, whose
  animation the first read could beat. `verify-device.sh` ran on without a
  working `adb`, and 2 checks then printed `[ok]` over the error message.
  `flash-rom.sh` now relabels `/cache` after the boot: TWRP leaves
  `/cache/recovery` unlabelled, one denial after every flash.

On the test device, after the full build was flashed without wiping: device check
all passed, camera check 14 of 14 with both sensors, zero denials, zero new
tombstones, the translations present in the installed packages.

### Security pass

From an inventory of the kernel, the framework changes and the SELinux
policy. The kernel calls itself 3.18.140 but lacks fixes that 3.18 stable
had long carried.

| | | |
|---|---|---|
| **Dirty COW** (CVE-2016-5195) | `__get_user_pages` still dropped `FOLL_WRITE` after a COW fault, the race that writes into read-only files such as setuid programs. Backported `FOLL_COW` as in 3.18.44 | kernel, local root |
| **af_unix garbage collection vs. `MSG_PEEK`** (CVE-2021-0920) | use-after-free, exploited in the wild on Android. Backported | kernel, local root |
| **epoll check list** (CVE-2020-0466) | files on `tfile_check_list` were held without a reference. Backported with the 3.18 equivalent of `get_file_rcu()` | kernel, local root |
| **UVC frame parsing** (CVE-2024-53104) | the USB camera driver is built in; a crafted device on the OTG port wrote past an allocation. Backported | kernel, physical access |
| **Signature spoofing for every app** | the framework patch carried the broad microG patch: any app holding a "dangerous" permission could claim any signature once a developer switch was on. The tree already has LineageOS's narrow version, which spoofs only for microG-signed `com.google.android.gms` and `com.android.vending` and only Google's signature. The broad one is gone: permission, setting, developer option and its strings in 79 languages | framework |
| **Storage permission mapped to raw gids** | `READ`/`WRITE_EXTERNAL_STORAGE` gave apps `sdcard_r`, `sdcard_rw` and `media_rw` - the last is the owner group of `/data/media` itself, past the FUSE layer that enforces per-app folders. Back to AOSP. Checked afterwards: the camera saves, a browser download lands in `Download`, the camera app's groups no longer include either gid | framework |
| **`/dev/mtk_cmdq` for every app** | a MediaTek rule opened the command queue driver to all app domains. The node is `0640 system`, so apps were refused anyway; the rule only widened the policy and is gone. Zero denials since | SELinux |

Left as they are:

- **`/system/xbin/procmem` is setuid root.** LineageOS installs it in every
  userdebug build, its official ones included. Apps run with an empty
  capability bounding set, so the setuid bit gives uid 0 but no
  capabilities.
- **Security patch level.** The build reports 2022-01-05, LineageOS 16's
  last platform level, and 2019-07-01 for the vendor part. Neither says
  anything about the kernel: the fixes above are backports of single
  issues, not a kernel that is current.
- **`/data` is not encrypted.** `encryptable=` lets the user turn on
  encryption under Settings, Security. Not on by default: TWRP 3.2.3 could
  then no longer reach `/data` at all, and it already cannot mount f2fs.

### UI and dark mode review, 2026-10-30

Every settings page and app this ROM touches, screenshotted in dark and in
light mode, plus a review of all patches for UI faults. What it turned up:

| | | |
|---|---|---|
| **Apps stayed light in dark mode** | LineageOS 16 darkens only what runs on the system theme. Camera settings, clock widget settings, Eleven, gallery, contacts, calendar, email, recorder and the permission prompt have light themes of their own | night variants of their themes and colours, as overlays |
| **White notifications at night** | `NotificationColorUtil.shouldUseDark()` treats the default background as white, whatever the theme. A dark card alone would have put dark text on it | the default resolved to the theme's background before the text colour is picked; night colours for card, action row and list; SystemUI refreshes cards already shown when the mode switches (it read their colours once) |
| **Files: green bar at night** | `values-sw720dp` outranks `values-night`, so the tablet's own value won over the night one | `values-sw720dp-night` |
| **Calendar side panel unreadable at night** | the mini month and the calendar list are light Holo nine-patches; with white text on them the numbers vanished | night drawables and a night copy of the layout |
| **Calendar dimmed the wrong days at night** | in the dark theme the past was drawn lighter than what is still to come | the two night colours swapped: the past is darker now, up to the current minute, as in the light theme |
| **Dark green buttons on dark grey** | Settings dialogs use a DeviceDefault theme that takes the light accent even with the dark overlay on | at night the light accent resolves to the dark one |
| **Recorder** | titles and icons on its two coloured halves were 34% black; its notification's *Stop* was coloured `#f8f8f8` and could hardly be read on either background | light text on the halves, the notification in the accent |
| **Contacts at night** | the search's back arrow and *Add contacts* used the toolbar colour, dark grey at night | night copies of the two layouts |
| **Keyboard** | always light, enter key teal | follows the mode while no theme is picked; enter key recoloured |
| **Default accent swatch teal** | LineageParts hard-codes `#167C80` for *Default* | the colour the current mode really uses |
| **"Hide in apps" vs. Expanded desktop** | the switch compared the whole policy entry; Expanded desktop rewrites the setting as one merged filter, after which the switch read *off*, could not switch off, and on switching on added a second filter that overrode per-app choices | the switch edits only its own two tokens |
| **Lock screen rotation switch** | showed *off* while the lock screen rotated (SystemUI defaults to on when the setting is unset) | default *on* in the switch |
| **Edge strips over the keyboard** | they lie above the input method window; a swipe-typed word starting on the outermost column counted as back | the strips end above the keyboard while it is shown |
| **Web apps flashed white** | without a background colour in the manifest the start screen and window were white | the theme's background at night |
| **German leftovers** | two summaries cut short, slang in an error message, `app_name_full` without a German entry, German comments in overlays | fixed |

Checked and found fine: the recorder app's own screen recording. A review
suspected it broken, since it asks for an H.264 encoder and MediaTek's takes
no surface input; with MediaTek's encoder out of the codec list it gets
Android's software encoder, and a 54s recording at 1280×800 played back
complete.

### 5GHz: radar channels and the country

A 5GHz network on channel 56 did not show up; Windows and a phone saw it.
3 locks, in MediaTek's driver and in Android:

- **No country.** Android takes the country from the SIM. A Wi-Fi only
  tablet has none, so the driver stayed on its world domain (36-48 and
  149-165). Now `WifiCountryCode` falls back to the time zone
  (`Europe/Berlin` gives DE, via ICU), then to the region of the system
  language. The language alone would be wrong for anyone running an English
  system in Europe, and would cost them the 2.4GHz channels 12 and 13.
- **8 countries.** `wlanoidSetCountryCode` let only US, JP, DE, FR, IT,
  GB, ES and CA through and turned every other code into the world domain.
  Now any country in the driver's tables keeps its own channel group. The
  European countries outside Amazon's list get the European power limits
  too (`rlmConvertCountry2Region`), not the world default.
- **Radar channels cut out.** In `rlm_domain.c` the channels 52-64 and
  100-140/144 were commented out for the US group and cut with `#if 0` for
  Europe and Japan. They are back in.

On radar channels a device that is not an access point must not send
before it has heard one. The firmware already scans 52-144 passively for
every country (`arSupportedRegDomains_Passive`, default entry); the driver
now also marks them `RADAR | NO_IR` in cfg80211, so neither a hotspot nor a
Wi-Fi Direct group can be opened on them. Amazon's EU declaration lists
only 5150-5250MHz for this device.

Verified on the test device: a European country from the time zone, 52-64 and 100-140
enabled and marked *no IR, radar detection*, channel 13 on 2.4GHz present,
connected to a router on channel 56 at 292Mbit/s link rate.

Later a Galaxy S22 hotspot did not show up while a laptop saw it: it sat on
channel 149. 5725-5875MHz (149-165) is open to WLAN in the EU at low power
(25mW, the SRD band), and phones put hotspots there; MediaTek's table left
it out of the European group. It is in now, marked *no IR* as well: the
tablet joins a network there but never opens one. The 25mW limit is the
radio firmware's to keep; nothing here can enforce it. Connected to the
hotspot on 149 at 433Mbit/s.

Switching networks works on its own: with the hotspot switched off the
tablet was on the home network 6s later, and back on the hotspot when it
returned; one 5-second sample without internet in 5min of toggling.

### Browser: no camera or microphone for sites

A web app's camera view stayed black. Jelly held neither the camera nor the
microphone permission and never answered a site's request
(`WebChromeClient.onPermissionRequest`), so `getUserMedia` was refused
without a word. Now a site asks once, like for the location; Android asks
for the browser's own permission the first time, and the answer is kept per
site (not in incognito). Tested with a gym web app using the front camera.

Behind it the same web app then froze: MediaPipe pose detection on WebGL
drove the PowerVR driver (DDK 1.5) into a deadlock - a GPU command waiting
on a fence that is never signalled (`Stalled FWCtxs ... pending on FENCE`
in the kernel log). The driver's hardware recovery resets the GPU, but the
page stays stuck, and once the whole system hung. That is in Imagination's
firmware and libraries, out of reach here; a web app avoids it with
MediaPipe's CPU delegate on this GPU.

Also measured on web apps: `backdrop-filter: blur()` (frosted glass) is
the one effect this GPU cannot afford. A web app with a blurred sidebar and
sticky header scrolled with 90% late frames (median 22ms); without the
blur 9% (median 9ms).

### Wi-Fi: dropped every few minutes and searched forever

The tablet left the network every few minutes (`reason=3 locally_generated=1`),
and now and then its search for networks hung until Wi-Fi was switched off and
on; 42 minutes once. 3 causes, each fixed in the test build 1.18; the first release with the fixes is 1.19:

- **Passpoint queries.** Android 9 sends a hotspot 2.0 query (ANQP) to every
  access point that offers it, even with no Passpoint profile saved. On this
  driver each query takes the radio off its channel and times out; with a few
  such routers around, DHCP and traffic starve. madwiz92 found it first on XDA
  ([post](https://xdaforums.com/posts/90662900/), July 2026; confirmed by
  K_Meleon, [post](https://xdaforums.com/posts/90828005/)), and it was found
  here again from the logs. Fix: `PasspointManager.getAllMatchedProviders()`
  returns before asking when no profile is saved. It is the only place that
  starts these queries, so the network evaluator and the metrics are covered
  too; with a profile, Passpoint works as before. After the fix: 0 queries and
  0 `MGMT FRAME TX FAIL`.
- **A router that misses a few ARP probes.** Android dropped the whole
  connection when the router or the DNS server did not answer its reachability
  probes for a moment (`CMD_IP_REACHABILITY_LOST`, 10 times between 4 and
  8:30 pm on one day, on a home router network). The kernel finds the neighbour again a
  second later; the disconnect cost 3-5s without network, and a video or a
  voice request failed in that gap. Now `WifiStateMachine` keeps the connection;
  a real loss is still caught by the beacons and the connectivity check.
- **A scan that never ended.** After such a drop the MediaTek driver could keep
  refusing scans ("Scan already started", "Device or resource busy").
  `WificondScannerImpl` now restarts the Wi-Fi stack after 3 failed scans in a
  row, at most once in 10 minutes.

### Standby: Wi-Fi woke the tablet every 1.6 seconds

With the screen off and on battery, the test device lost 37% in 16 hours (2.3% an
hour) and was awake 43% of that time. The kernel named the cause: 36,161
wake-ups, nearly all from `WIFI-eint`, the Wi-Fi chip's interrupt. Every
broadcast and multicast packet on the home network (ARP, mDNS, IPv6) woke the
CPU, and the driver then held a wakelock for a while ("WLAN timeout").

Android asks the driver to filter these with the screen off
(`setSuspendModeEnabled`, the private command `SETSUSPENDMODE 1`). That request
failed every time, with "Out of memory". The MediaTek library in
`wpa_supplicant` (`lib_driver_cmd_mt66xx`) put the command text straight into
the structure it hands to the driver; the gen3 driver expects a pointer to the
text there. So the driver read the first 8 letters, "SETSUSPE", as an address
and turned the command down. The same was true of every private command from
`wpa_supplicant`.

The library now passes a pointer and copies the driver's answer back. With the
screen off: 29-34 Wi-Fi interrupts a minute instead of 162-177, measured
alternately on the same device. Users on XDA reported the battery empty
overnight ([post](https://xdaforums.com/posts/84522851/),
[post](https://xdaforums.com/posts/86632937/)); in airplane mode that was the
gralloc loop ([PERFORMANCE.md](PERFORMANCE.md)), with Wi-Fi on it was both.

### Video stopped after 18 minutes, and every video after it

The second most reported fault on XDA: playback stops after "20 to 30
minutes" - Netflix, Plex, VLC, a camera stream - and only a reboot helps
(9 users, 2022 to 2025, e.g. [one](https://xdaforums.com/posts/86711123/),
[two](https://xdaforums.com/posts/87330021/),
[three](https://xdaforums.com/posts/90040163/)). Reproduced without any
network: a local 1080p30 file in the stock player stopped at 17:46 with
`omxError 0x80001001` (insufficient resources) from MediaTek's decoder.

The codec process then held **32,693 open `sync_fence` descriptors**, against
a limit of 32,768. One leaked per decoded frame, so the limit falls at about
32,700 frames: 18 minutes at 30fps, 23 at 24fps. The process lives on, so
the next video failed at once too - hence "only a reboot helps".

The leak is in AOSP's `OMXNodeInstance::retrieveFenceFromMeta_l()`. MediaTek's
decoders return each frame with a filled length of 8 bytes, short of the
fence field, and leave the fence they were handed in it. AOSP takes the fence
out, finds the length too short, logs `foundFenceInEmptyMeta` and drops the
number - without closing it. It now closes it, and logs that once instead of
30 times a second (one error line per frame also cost `logd` time).

Verified: 25 minutes of the same file, open fences between 3 and 5 the whole
time, no player error, 1 log line. The browser plays video through the same
codec process, so YouTube in the browser stopped the same way after enough
video since the last boot.

### Headphones: sound stayed on the speaker

Found after the release build of 2026-10-30, before publishing it. The jack
was detected - `h2w` switched to 1, Android registered a wired headset and
apps said so - but the sound came from the speaker. On this device the
amplifiers are not switched by the audio HAL but by `audiofix`, which waits
for plug events and sets `Speaker_Amp_Switch` and
`Headset_Speaker_Amp_Switch` in the mixer. It ran as root without the audio
group; the mixer is `system:audio 0660`. In the init domain it overrode the
file permissions; in its own SELinux domain since the security pass that
override (`dac_override`) is refused, and the log read *Switching to
headphones*, *Failed opening mixer on card 0*. Fix: `group root audio` for
the service, no wider policy. Verified by ear: plugging in moves the sound to
the headphones, unplugging back to the speaker, 4 switches, zero denials.
No test had plugged anything into the jack, so zero denials at boot said
nothing about it.

### Wi-Fi: about 145ms to the router

A ping to the router took 147ms on average and up to 332ms; a PC on the
same router answered in 2ms. 2 causes, measured with 30 pings each:

| Bluetooth | Wi-Fi power save | average | maximum |
|---|---|---|---|
| on | on (as shipped) | 147ms | 332ms |
| off | on | 108ms | 245ms |
| on | off | 35ms | 139ms |
| off | off | 2.2ms | 2.7ms |

MediaTek's power save wakes slowly even in its "fast" mode (Fast PSP), and
the combo chip shares its radio time between Wi-Fi and Bluetooth. Power
save is now off while the screen is on, where latency is what one feels
(web requests, a dashboard, a game stream), and back on a few seconds after
the screen goes off (`WifiStateMachine`: screen change, after DHCP, at
start). Bluetooth stays as it is: with nothing paired it costs some 30ms;
turning it off gets the last of it. A later series with the fix built in
(same day, 2026-11-01, screen and Bluetooth on): 18ms on average.

### Wi-Fi: about 35Mbit/s on modern routers (no aggregation)

Reported on GitHub (#2): about 5Mbit/s on an Xfinity XB8 at a 433Mbit/s
link. Reproduced on a Fire HD 10 (2017) next to a home router: a flat 35Mbit/s at a
433Mbit/s link, about 20Mbit/s further away, both directions. Stock Fire OS
reaches about 230Mbit/s on this tablet (Notebookcheck, iperf3).

A temporary counter in the driver (RX vector bit `RX_VT_AGGREGATION`) showed
that not one frame arrived inside an A-MPDU. The router set up block ack for
all 8 TIDs (buffer 32, no timeout) and the firmware reported a DELBA for each
0.6-0.8s later, without the driver sending anything in between, then the
router tried again, for minutes. Without block ack every frame is sent and
acknowledged on its own.

The cause is management frame protection (PMF, 802.11w). `wpa_supplicant`
connects with PMF off, but MediaTek's driver switched it on by itself as soon
as the access point *offered* it (`rsnPerformPolicySelection`, MFPC bit) and
announced it in the association. Every WPA2/WPA3 mixed network offers it:
routers set to "WPA2 + WPA3", Xfinity gateways, most routers sold in recent
years. With PMF, ADDBA and DELBA are protected frames, and the MT6630
firmware does not seem to handle that: a capture on the router showed the
tablet's SA Query answer going out unprotected, and no block ack session
survived. With the 2.4GHz network of a repeater nearby, aggregation worked. Fire OS has the same driver code but was measured in 2017, against
routers that did not offer PMF yet.

The driver now turns PMF on by itself only when the access point *requires*
it (MFPR); `wpa_supplicant` can still ask for it. Kernel patch
`0020-wifi-pmf-only-when-required.patch`.

Measured on the test device, same place (RSSI -76, 5GHz channel 56):

| | download | upload | block ack sessions torn down |
|---|---|---|---|
| before | 20Mbit/s | 20-35Mbit/s | every one, within 0.8s |
| after | 73-79Mbit/s | 43-45Mbit/s | none |

Before the cause was found, these were ruled out one by one, each on the test
device: radar channels (36, 56 and 60 alike), 80/40/20MHz, VHT vs HT, RX BA
window 32 vs 64, LDPC, STBC, beamforming, a European country vs US, the router on
Wi-Fi 5 instead of 6, the Android framework, CPU, power save, SDIO, the Wi-Fi
calibration (identical to Fire OS, from idme) and the chip's config files
(byte-identical to Fire OS).

### Charging while switched off: a black loop

Switched off with the cable in, the screen stayed black and the power key
did nothing; only pulling the cable let the tablet start. 3 faults, read
from the kernel log of the charging boot:

1. **The charger never saw the charger.** At boot the battery thread waited
   until USB was "ready" - the gadget soft-connected, which only happens
   when Android sets up USB. In power-off charging nobody does, so it waited
   for ever (115 times "wait usb connection ready.." in 10s). The
   charger screen saw no power source, shut down after 10s, and with the
   cable still in, the kernel started straight back into power-off charging.
   It now waits at most 2s in that mode; the charger is detected at 6s
   and the charger screen cancels its shutdown.
2. **A stray power key release.** In power-off charging the PMIC driver
   measured a press as release time minus press time. The first interrupt at
   boot is a release with no press before it, so the press time was still 0:
   "pressed for 4.7s", a long press, reboot. A release now counts only after
   a press.
3. **No light, no text.** LineageOS's charger never sets the backlight,
   which stayed at 0, and shows the charge level only when an animation
   description names a font. Init now sets the brightness for the charger,
   and `res/values/charger/animation.txt` puts the level under the battery
   in recovery's 18x32 font.

### PS4 controller: 4 faults between the radio and the input device

A PS4 controller (second model, 054c:09cc) connected and dropped within 2
seconds. 4 separate faults stood in the way, each found in an HCI snoop
log or the kernel log:

1. **Android 9 dropped the kernel's report requests.** A HID driver asks
   the device for a report through uhid (`UHID_GET_REPORT`,
   `UHID_SET_REPORT`); bluedroid only logged them. hid-sony switches the
   controller to its full report with GET_REPORT 0x02 and gave up after
   5 seconds. Bluedroid now forwards both, as Android 10 does
   (`bta_hh_co.cc`, `btif_hh.cc`).
2. **The second model crashed the kernel.** hid-sony replaced the Bluetooth
   report descriptor only when it was 357 bytes long - the first model's.
   The second model sends 442 bytes, kept its own descriptor, got no input
   device, and its reports were then written to the list head taken for one:
   a kernel oops and a reboot from a controller report. The descriptor is
   now replaced for both models (as later kernels do), and a report without
   an input device is dropped instead of dereferenced.
3. **6 HID drivers never got an input device.** Amazon took hid-input's
   newer `int input_configured()` and left hid-sony, hid-ntrig, hid-appleir,
   hid-elo, hid-rmi and hid-logitech-hidpp on the old `void` one; the caller
   read whatever was in the return register and dropped the input device.
   The compiler had warned (`incompatible pointer type`). Same fix as
   Linux 4.4.
4. **Output reports without a CRC, on the wrong channel.** The light bar and
   rumble report 0x11 went out as SET_REPORT on the control channel without
   a checksum; the second model acknowledged it and hung up 40ms later.
   Now as Linux 4.10 (e7ef53ad): flag 0xC0, CRC32 seeded with the 0xA2
   header, sent as an output report, which bluedroid puts on the interrupt
   channel as the HID spec intends (also Android 10).

During the hunt a nearly empty controller (battery level 0 in its own
reports) dropped the link as well; charged, it stays connected.

Not a fault: Google Play services scan for Bluetooth LE devices all the time
(Nearby / Fast Pair), and the Bluetooth settings page searches while open;
both take radio time from audio and controllers.

### Every tablet had the same Bluetooth address

The tablet reported `00:00:46:66:30:01`. That is MediaTek's default from
`CFG_BT_Default.h`, read from the NVRAM file `BT_Addr` - every tablet on
this ROM, and on the 2022 build, sent the same address. 2 of them in one
room, or one phone paired with 2, mix them up. Fire OS's
`libbluetooth_mtk.so` reads the device's own address from
`/proc/idme/bt_mac_addr` (12 hex digits, written at the factory); the
open source of that library in the device tree only knows the NVRAM file.
`mtk_fw_cfg()` now takes the idme address when it is valid, and the
Bluetooth HAL may read the idme area. `/proc/idme/bt_mfg`, which Fire OS
also read, holds the same radio values as the NVRAM default, so nothing
else changes. After the update, devices paired before have to be paired
again: they know the old address.

### Battery protection

Not a defect but a gap for a tablet that stays plugged in: a lithium battery
kept at 100% wears out and can swell. The charger driver had a hold switch
(`Charging_Enable`), but it also cut the input, so the tablet ran from the
battery while plugged in. A `Charge_Limit` node now stops charging at the
limit with the power path left on (the charger powers the tablet), resumes
5% below it, and reports NOT_CHARGING. Init writes
`persist.sys.charge_limit` to it; Settings > Battery has the switch (80%),
and the battery page then says *Battery protected - charging paused at 80%*
instead of Android's *Plugged in, can't charge right now*.

### Widevine: L1 was there, and L3 failed too

2 faults, one on top of the other. The Widevine HAL from 2017 keeps its files
in `/data/mediadrm`, a path Android 9 gives to the media server. SELinux denied
the HAL every access, so it could not even set up L3 ("Could not write to
/data/mediadrm/IDM1013/L3/ay64.dat"), and every DRM request ended in OEMCrypto
error 28. Under it: `liboemcrypto` only uses MediaTek's TEE when the property
`mtk_in_house_tee_support` is set (without the "ro." one might expect); without
it the log says "No tee". Set, the TEE still answered "Bad address" until the
HAL was allowed to reach MediaTek's key service `kisd`.

Now: L1, system ID 7472 - Amazon's keybox survived the unlock - and HDCP up to
2.2, with SELinux enforcing and no denial. 8 users on XDA reported SD only
([post](https://xdaforums.com/posts/86447993/), [post](https://xdaforums.com/posts/87497527/)).

That was the licence side only. Video with L1 did not play until 1.33: see
*Widevine L1: the secure decoders from Fire OS 5 on Android 9* below.

### Battery apps showed 0mA

The fuel gauge measures the current in and out of the battery, counts the
charge and knows the capacity (6,329mAh on the test device), but the battery driver
passed none of it to Android. Every battery app showed 0mA, and Android had no
charge counter. XDA users noticed it
([post](https://xdaforums.com/posts/87523685/)). The driver now reports
`current_now` (uA, positive while charging), `charge_counter`, `charge_full`,
`charge_full_design` and `cycle_count`. Measured on USB from a PC: about
+300mA while charging, the same as the gauge's own reading.

The 2,980mAh reported on XDA ([post](https://xdaforums.com/posts/86582931/))
does not apply here: the power profile
already says 6,300mAh.

### Browser: any page could end it

A page that calls `BarcodeDetector` (every QR scanner on the web) took the
whole browser down. The WebView asks Play services for barcode detection,
and Play services' client library throws when the app's manifest lacks the
`com.google.android.gms.version` entry - an exception on the browser's GPU
thread that nothing catches. Jelly now carries the entry: with Play services
the page gets detection (13 formats), without them the API says it has
none.

Also in Jelly: a page that made a file itself - an export, a generated
picture, `blob:` and `data:` links - downloaded nothing, without a word;
the download manager only fetches http(s). And the activity crashed when it
was rebuilt with a theme colour kept from before (rotation, a page locking
the orientation): the colour was applied before the WebView existed.

### Browser: what the WebView of Android 9 leaves out

Measured in Jelly: no `speechSynthesis`, no `Notification`, no
`navigator.share`, no `navigator.mediaSession`. Pages that read out,
notify, share or play music got nothing, or broke. A script that runs
before a page's own code now puts these objects in place and passes what
they are asked over the browser's message channel, which also tells which
frame asked. Speech goes to Android's text-to-speech engine, opened on the
first word and closed a minute after the last. One more gap behind that:
with no engine chosen in Settings, Android 9 only tries engines that came
with the system - an engine from the store stays unused until someone
opens the TTS settings - so Jelly picks the chosen one or else the first
installed. Notifications are asked for once per site, never in private
tabs, and each has a *Block site* button. Media that plays audibly gets a
notification with its controls, the lock screen and headset buttons; the
service behind it runs in the foreground only while something plays, so
Android does not end the browser in the middle of a song.

### A GPU reset took the system with it

A web page that locks up the GPU (a long WebGL shader is enough, and
MediaPipe's pose detection did it by itself) let the PowerVR firmware reset
the GPU. Reproduced on purpose, that reset brought down far more than the
page:

- **Kernel panic.** With a process killed during the lockup, surfaceflinger's
  debug dump walked the transfer contexts and dereferenced the one whose 2D
  part did not exist (`DumpStalledFWCommonContext`, NULL + 8): reboot. The
  client-side stall check already tested for NULL; the dump now does too.
  This was most likely the "whole system hung once" seen with the gym app.
- **Launcher and apps.** HWUI waited 2s for a hardware bitmap's fence and
  aborted the app when that ran out; the firmware needs longer than that to
  notice a lockup. And Android 9 builds libhwui with GL validation: every GLES
  call checked, every error fatal - after a reset the driver reports
  `GL_OUT_OF_MEMORY` for a moment, and the launcher died on it. Now the upload
  waits up to 12s and otherwise falls back, validation is off (it also
  cost time on every call), and a glyph whose cache cannot be mapped is
  drawn with the next frame.
- **system_server.** The system froze for 10s; the sensor HAL's poll
  returned an error and SensorService aborts on any error - a full restart.
  The HAL now polls again after any error - in the implementation that is
  really loaded (see the correction under *The system restarted on every ANR*).
- **Memory.** Graphics memory of a process that died during a lockup is held
  until the firmware lets the context go; normally it is back within a
  minute. The driver's cleanup thread gave up after 6000 tries (10min)
  and the pages stayed allocated until reboot - 858MB of it was seen once,
  half the RAM, with the keyboard then killed for memory. It now keeps such
  an item and tries again with every later cleanup.

Tested: 6 resets in a row, 3 with the browser killed in the middle of
the lockup. No reboot, system_server, launcher and SystemUI kept their
processes, nothing crashed, and the driver was back at its usual memory
within a minute each time.

Added in 1.32, found by kyd12345 on XDA
([post](https://xdaforums.com/posts/90840482/)) in the same driver: the debug
dump written after a GPU fault read the registers once without the power lock,
so power management could switch the GPU off in the middle of it, and one error
path returned without giving the lock back. The dump now always takes the lock
and always releases it. Taken over from reading the code; the faults themselves
were not reproduced here.

### Browser: YouTube from 720p, and videos that stopped

5 faults around video in the browser, found while watching:

- **VP9 drops frames.** YouTube picks VP9 when the browser says it can play
  it. MediaTek's VP9 decoder is used, but from 720p on it cannot keep up
  (and logs an error for every frame): 216 of 477 frames lost in 10
  seconds at 720p; at 480p 3 of 3746. The same video in H.264 through
  MediaTek's AVC decoder: 0 of 648 lost at 720p. Jelly now tells YouTube
  (and its embeds) that VP9 and AV1 do not play - `MediaSource.isTypeSupported`,
  `canPlayType`, `mediaCapabilities` - so it serves H.264, up to 1080p. As
  the "h264ify" extension does on desktop. Independent of the ad blocker.
- **Starting a video closed the browser.** The media controls handed the
  page's icon to the media session and the notification; the WebView had
  already recycled that bitmap (`Can't parcel a recycled bitmap`). Page
  notifications used the same icon. Both now get a copy.
- **The screen timed out during a video.** The WebView of Android 9 keeps
  the screen on only for fullscreen video; a video in the page (as on
  m.youtube.com) went dark after the screen timeout, the browser paused and
  the video stopped. The page's media report now says whether the playing
  element shows a picture, and the browser keeps the screen on for exactly
  that long; audio alone does not.
- **AV1 everywhere, and a preference for the rest.** The chip decodes H.264,
  HEVC (up to 4096×2304), VP8 and VP9 in hardware, but has no AV1 block; the
  WebView still reported AV1 as playable and would decode it on the CPU. On
  every site AV1 is now reported as unplayable - safe, since no site can rely
  on it. A browser cannot hand sites an order of formats, only yes or no; but
  streaming players that ask `mediaCapabilities.decodingInfo()` prefer what is
  reported smooth and power-efficient. VP9 above 480p now answers "supported,
  not smooth, not power-efficient", H.264 and HEVC keep "smooth, efficient": such
  players take those and still fall back to VP9. VP9 stays playable everywhere
  but YouTube, since some sites offer nothing else.
- **Picture in picture closed the browser.** A translucent page theme color
  (or the transparent one while a video goes picture in picture) went into
  the recents entry, which Android rejects: `A TaskDescription's primary
  color should be opaque`. The color is now made opaque, also for installed
  web apps.

### Browser: a canvas page held the CPU at 100%

A modern page with a full-screen animated background on a 2D canvas, drawn
again several times per frame with `blur()` filters, showed nothing moving:
none of its animations or 3D content. Its main thread ran at 100% without
pause, so timers and the page's other code never got a turn, and the DevTools
protocol did not answer either. Blocking its scripts one by one found the
background; blocking all JavaScript brought the main thread to 0%.

Chromium keeps the 2D canvas in software on this PowerVR driver
(`2d_canvas: unavailable_software`): every blur ran on the CPU. With the GPU
blocklist ignored for the canvas, and page rasterization kept on the CPU
(`--ignore-gpu-blocklist --disable-gpu-rasterization`), the same page runs at
35% main thread, everything on it moves, and it stays stable: 3 minutes
of scrolling without a GPU reset, its 270MB of graphics memory released when
the browser closes, ordinary pages unchanged (Wikipedia scrolling within the
noise). The WebView takes these flags from `/data/local/tmp/webview-command-line`
(debuggable builds); init may not write there, so a oneshot service running as
shell writes the file at every boot.

Measured and left alone: GPU rasterization brings nothing on top (48-69%
late frames against 40-59%), nor do more raster threads (73% against 72%
in alternating runs), nor the GPU fixed at "698MHz" (which, measured later,
never left the previous clock) or the browser's render threads pinned to the
big cores. Scrolling is bound by handing the composited page to the driver -
13.8ms per frame in the render thread. With all 4 cores held online at
full clock, pages did not load faster either (first paint on YouTube 1.9-2.2s
against 1.6-2.1s).

Revised for web apps: those measurements were about scrolling. Script-heavy
web apps showed nothing for 2-3s after their page had loaded; the renderer
spent that time drawing in software, on a single raster thread (75% of its
samples). With page rasterization on the GPU (`--enable-gpu-rasterization`
instead of `--disable-…`), first paint of such an app fell from 3.4s to 1.2s,
of a lighter one from 1.9s to 1.3s; scrolling Wikipedia stayed the same (1-3%
late frames either way), graphics memory grew by about 10MB. See
[PERFORMANCE.md](PERFORMANCE.md#web-apps-drew-on-one-cpu-thread).

### Anonymous statistics went to LineageOS without asking

LineageOS ships its statistics upload switched on (`def_stats_collection` in
its common overlay), and the ROM's setup never asks. So every device sent a hashed
device ID, model, version, country and carrier to `stats.lineageos.org`
without anyone agreeing to it. The server turns this unofficial build down
("server returned: no"), and the upload job then retried after 30s, 1min,
2min, 5min and on, waking the device each time - seen in the log of the test
device within minutes after a boot.

Now off: new installs start with it off (device overlay), and existing ones
get it turned off once, at the first boot with this build (LineageParts,
`ReportingServiceManager`). Whoever wants it can switch it on again in
Settings, and it then stays on.

### ON-FireAI woke the tablet every 15 minutes, also at night

To speak up by itself (appointments, weather warnings, rain), ON-FireAI set a
repeating wake-up alarm every 15 minutes. It fired at night too, when it never
speaks, and with all 3 kinds switched off. In a 69-minute standby test
without cable it was the largest app: 5 wake-ups, 34s awake, one of them 15s,
a third of all the time the tablet was awake. Now each look sets the next one:
in 15 minutes, at night not before 7:00, and none at all while there is
nothing it may say; the switches in Settings take effect at once.

### Music crashed when started behind the lock screen

Eleven starts its playback service when its window is created. Behind the lock
screen or the screen saver the app still counts as background, Android 9 refuses
the start, and Eleven crashed at once ("Not allowed to start service"). That
happens when something else opens it, a voice command for example. Now it binds
to the service instead, which brings it up as well, and starts it properly as
soon as the window comes to the front; a service that is only bound would end
with the window, and the music with it (tested: unlocked, played, left with
Back, still playing).

### Music listed every song twice after a reload

Eleven's loaders (songs, albums, artists, playlists, queue, search and more)
kept their result list from one load to the next and added to it. Every reload
listed everything again below the old entries: after the library changed while
Eleven was open, or when it was opened behind the lock screen. Each load now
starts with an empty list.

### Wi-Fi woke the tablet about every 5s while out of reach

With the screen off and no Wi-Fi connection, Android 9 hands the search for known
networks to the chip ("PNO"). This chip cannot do that (`max # sched scan SSIDs:
0`), the start fails, and Android tried again after 2s with a wake-up alarm. It
should give up after 5 tries, but every new start reset the count, so the loop
never ended: 164 failures in 13 minutes on the test device, for as long as the tablet
was away from home or the router was off. Now it stops after the first "not
supported" and leaves it to the scan Android already makes every 20 minutes in
that state; switching the screen on searches at once, as before (reconnected
within 5s in the test).

### ON-FireAI started by itself with a single wake word

With "Alexa" as the wake word ON-FireAI came up 3 times in one day without anyone having
said it. The keyword model was pushed towards the word (boost 1.5, the
library's default is 1.0) and let it pass easily (threshold 0.2): in 28h of German speech
from public recordings (14.3h, once clean and once with noise) it heard "Alexa" 36 times
where nobody said it. From 1.32 a single word gets 0.5 and 0.25: 2 times, and the
word itself is heard about as often (295 of 315 instead of 293; in loud noise 204
instead of 225). A phrase such as "Hey Fire" keeps the old values: it never
started by itself in that speech, and the push helps it to be heard. In daily use
since 1.32 it has not come up by itself again.

### API keys were readable while typed

In ON-FireAI's setup and settings the fields for API keys and tokens showed the key in
clear text instead of dots. `setSingleLine()` was called after
`setInputType()`, and it replaces the dots with its own plain display. The order is
turned round from 1.32.

### A bright line above and left of the notification cards on the lock screen

One pixel of undimmed wallpaper showed above and left of the cards (#7).
`NotificationStackScrollLayout` drew the rounded background behind them in
`SRC` mode. Its anti-aliased edge pixels replaced the dimming scrim instead of
blending with it, and the GPU fills such pixels only at the top and on the
left. The background is now always blended normally; the scrim leaves that area
out anyway, so the colour inside stays the same. Measured on the device: the row
above the card is (75, 97, 95) next to (76, 98, 96) in the scrim, before it was
(186, 241, 236). Shrinking the area the scrim leaves out had not helped.

### An update could leave GApps restored only in part

Reported after an update from 1.28 to 1.29 with GApps added by hand: an endless
boot animation (#4). `backuptool.sh` saves the added files, the new system is
written over the partition, and the files are copied back. Nothing compared
their size with the room that is left, and failed copies went unnoticed.

The sizes in the releases' transfer lists: 1.26 to 1.30 fill 1344MiB of the
partition's 1589MiB, 245MiB stay free, and 16MiB of those nobody can write:
ext4 keeps them back, in TWRP too (tried). OpenGApps lists pico at about 257MiB
without Google's speech engine and 319MiB with it, less the apps it replaces;
measured, it took about 250MB without it. So there was not enough room. 1.31
fills about 1215MiB and leaves about 355MiB.

That this was the cause of the report is likely, not proven: 1.27 to 1.28
worked for the same person, and all of these versions are the same size.

Fixed for the future in 2 places. The package compares the saved files with the
new system's size (second line of `system.transfer.list`) and stops with
`E3010` before it writes. The updater does the same before the download and
before the restart, with a message that names both sizes.

Tested on a Fire HD 10 (2017) with placeholder files and an `addon.d` script in place
of real GApps: 366MiB, more than the 354MiB left: the package stopped with `E3010`,
TWRP went back to its menu without a loop, the tablet started unchanged and the updater
reported the failed update. 298MiB: the update went through, the files came back byte
for byte. The updater warned before the download and again before the restart.

### Aurora Store: "There was a problem parsing the package"

Reported on XDA for 1.31 ([post](https://xdaforums.com/posts/90878447/)): most apps
from Aurora Store downloaded, then failed to install. Reproduced with Telegram.

The package Google sent needs Android 12L (`Requires newer sdk version #32`). Aurora
had told Google it was a Pixel 9a with Android 15. From 4.8.5 on (in the ROM since
1.31) Aurora checks the tablet's own profile and requires `Build.RADIO`, the modem's
version. This tablet has no modem, `Build.getRadioVersion()` is null, so Aurora
dropped the profile and used its default, the Pixel.

From 1.33 the ROM sets `gsm.version.baseband=unknown`. Aurora then reports the tablet
as it is (Android 9, 240dpi), and Telegram installs.

### Widevine L1: the secure decoders from Fire OS 5 on Android 9

Reported on XDA ([post](https://xdaforums.com/posts/90860558/), #5): Netflix plays,
Prime Video does not. Netflix asks for L3 by itself. Prime Video goes by the level the
tablet reports, and that was L1 from 1.23 on: Amazon's keybox survived the unlock, but
nothing could be decoded with it.

With L1 the picture never leaves the TEE. Widevine decrypts into protected memory,
`OMX.MTK.VIDEO.DECODER.AVC.secure` and `.HEVC.secure` decode from there into protected
buffers, and the display reads those. Both decoders are from Fire OS 5 (Android 5.1).
On Android 9, 5 things stood in the way:

| | what happened | fix |
|---|---|---|
| 1 | The decoder names its input buffer by a number from the TEE and puts it in `pBuffer`. Android 9 only carries a native handle to the player and the DRM HAL (`LWOmxNode::allocateSecureBuffer` drops the rest), so there was nothing to decrypt into: `queueCSDInputBuffer failed w/ error -22` | `OMXNodeInstance` wraps the number in a native handle. `libshim_oemcrypto` takes it out again in front of MediaTek's `MTK_MODULAR_DRM_Crypto_DecryptCTR`. `liboemcrypto` finds that function with `dlsym`, so the shim answers `dlsym` |
| 2 | `OnEmptyBufferDone` reads a fence out of the input buffer when the output port is in metadata mode. Here the buffer is a number, not memory: `media.codec` crashed in `retrieveFenceFromMeta_l` | skipped for these buffers |
| 3 | The allocator service may not open `/dev/trustzone`: `MTKSecureAlloc: open tz_uree fail`, `dequeueBuffer failed: NO_MEMORY` | one rule in `sepolicy/onfirelos.te` |
| 4 | The allocator service frees its copy of a buffer as soon as it has answered. Ordinary memory stays alive through the file descriptor, the TEE counts references to protected memory by number only. When the service was faster than SurfaceFlinger's import, the memory was gone: `UREE_ReferenceSecurechunkmem failed`, then `alloc_mva_sec failed` and `DISP_CMDQ_SECURE violation` in the kernel log for every frame in that buffer, on screen as green frames. 9 of 125 buffers in 6 of 11 playbacks | the service keeps protected buffers for 1s (`patches/hardware/interfaces/0005` in the device tree) |
| 5 | Both decoders were missing in `media_codecs_mediatek_video.xml` | declared as Fire OS did |

Tested on a Fire HD 10 (2017) with Google's Widevine test clips (`wvmedia/cenc`, licence
from Google's test proxy), played by a small app into a `SurfaceView`, SELinux enforcing:

| | result |
|---|---|
| H.264 and H.265 with all 5 fixes | 22 playbacks, 345 protected buffers, none lost, no error in the kernel log |
| 1920x856, both codecs | 500 frames in 8.3s, 60 per second |
| change between 854x380 and 1920x856 in the running decoder | plays on, both codecs, both directions |
| 6 playbacks in a row | open files, threads and memory of the allocator, SurfaceFlinger, `media.codec`, the composer and `mediadrmserver` unchanged |

A screenshot cannot show a protected picture (`FB is protected: PERMISSION_DENIED`), so
the picture was checked by eye on the tablet. What a run leaves in the logs is checked
with the kernel log followed for the whole playback.

1 streaming app was tested, Pluto TV 17.6.0 from the Play catalogue, a film for about
3 minutes: `OEMCrypto_Initialize Level 1 success`, `OMX.MTK.VIDEO.DECODER.AVC.secure`,
10 protected buffers, none lost, no error in the kernel log, new frames on the video
layer the whole time. The stream stayed at 426x240, and it did the same with L3 and the
ordinary decoder, so that is the service and not the level. The picture itself was not
looked at: the app's window refuses screenshots with either level.

Not tested: Prime Video itself (no account at hand), other apps, and VP9 with L1, which
is therefore not declared.

1 message stays: the decoder sets `mtk_sec_enable=svp_mode` on every protected playback.
Nothing in the system reads it, SELinux refuses it, the log gets 1 denial.

#### The way back: a switch between L1 and L3

Nothing falls back by itself. An app asks for the level once when it starts; if L1
then fails, it shows an error and does not try L3. Up to here the only way back was a
command as root that lasted until the next restart.

Now: *Settings > Display > HD streaming*. On is L1, off is L3 with the ordinary
decoders (SD). The switch writes `persist.sys.widevine_hd`. Init sets
`mtk_in_house_tee_support` from it, which `liboemcrypto` reads when the Widevine HAL
starts: on boot in `early-boot`, before the HAL starts, later together with a restart
of the HAL (`drm-widevine-hal-1-0`). An app that is playing has to be started again.
While the switch was never used, the default of the build applies (`system.prop`).
That default is L3: a wrong L3 costs HD, a wrong L1 costs the picture, and L1 is
proven with test clips and 1 app only.

Tested on a Fire HD 10 (2017) with the test app and clips from above, SELinux
enforcing, the level not forced by the app:

| | result |
|---|---|
| never used, after a flash | L3, the switch shows off |
| off | the app gets L3, H.264 and H.265 play with `OMX.MTK.VIDEO.DECODER.AVC` and `.HEVC`, picture on the screenshot |
| on | L1, `.AVC.secure` and `.HEVC.secure`, 480p and 1080p, no buffer lost, no error in the kernel log |
| restart with off, restart with on | the level is kept, the HAL starts 1 time on boot and is not restarted after it |
| off and on within 1s | the HAL stays in `restarting` for a few seconds (init spaces 2 restarts 5s apart), then L1 plays |

1 run failed: the first one right after the test app was installed ended at the licence
request, before any decoding. The next run, a run in a new process and the first run
after a restart passed; not reproduced, cause not found.

### H.265: zoomed picture after a change of resolution

Found while testing L1, and the same without DRM: after a change from 854x380 to
1920x856 in the running decoder the screen showed the top left 854x380 of the larger
picture, blown up. H.264 and VP9 were right, so YouTube never showed it.

`OMX.MTK.VIDEO.DECODER.HEVC` announces the new crop before it asks for new buffers
(`PortSettingsChanged` for `0x7f00001c`, then for the port). `ACodec` asks for the crop
again when the new buffers are in place, and at that moment the decoder still answers
with the old one. The other way round, from large to small, the old crop did not fit
the new buffers and `ACodec` fell back to the whole buffer, 4 lines too many.

`ACodec` now asks a MediaTek decoder once more with the first frame out of the new
buffers. By then the answer is right.

Tested on a Fire HD 10 (2017) with screenshots, L3 and unprotected clips: H.265, H.264
and VP9, each from small to large and back. The whole picture in all 6 cases, with L1
the same crop in the log.

### A thin green line under 720p video in the browser

Under every 720p video in the browser the last row of the picture was green, 1 to 2
pixels on the screen. MediaTek's decoders put the picture into a larger buffer:
1280x720 comes in 1280x736 with H.264 and in 1280x768 with H.265, and H.265 800 wide in
832. The rest of the buffer is zero, which is green in YUV. Chromium takes its frames
through the NDK's `AImageReader`, asks `AImage_getCropRect` where the picture is and
samples the buffer as a texture up to that edge. The colour has half the resolution, so
at the edge it came half from the padding. With 448 rows or 832 wide there is no
padding and no line; H.265 800 wide had the line on the right.

From 1.34 `AImage_getCropRect` reports the picture 2 pixels smaller on the sides that
have padding behind them, for the vendor's decoder formats only (0x7F000001 and up). 2
of 720 rows are not shown. Video apps that draw to a surface never had the line and are
not touched, and the size apps read from the format stays.

Tested with screenshots on a Fire HD 10 (2017), before and after: H.264 1280x720 as
WebRTC, MSE and MP4, H.265 1280x720, H.265 800x448 (right edge), and H.264 800x448 and
H.265 832x448 as cases without padding. 4 of the 7 had the line before, none after.
H.264 and H.265 1920x1080 (buffer 1088 rows) are clean with the fix too; they were not
captured before it. Not tested: YouTube itself.

A first attempt changed the crop `GLConsumer` hands to texture users. It did nothing: on
Android 9 Chromium does not take that way.

### The panel's video backlight mode was never switched on

Fire OS lets the panel adapt its backlight to the picture while a video plays (CABC,
mode "mov"). The parts were all there: the kernel's `backlight_mode` node, 2 triggers in
`init.mt8173.rc` on `sys.hwc.video_mode`, and the composer, which sets that property
while a video layer is on the screen. SELinux stopped both halves: the composer may not
set a system property (the log said `Unable to set property "sys.hwc.video_mode"`), and
init may not write a sysfs file without a label of its own.

From 1.34 the property has a type of its own that the composer may set, and the node is
labelled `sysfs_leds`. In the gallery's video player the mode goes to "mov" when the
video starts and back to "off" when it ends.

Measured on a Fire HD 10 (2017) with a film at full brightness on a USB port, the mode
switched by hand, 60s each: 572, 626 and 679mA from the battery with the mode off, 468,
478 and 478mA with "mov", about 0.6W less. Watching the film, the owner saw no
difference in the picture. The values with the mode off rose from round to round, the
reason was not looked for. Not measured: lower brightness, where there is less to save.
The composer reports video layers only, so video apps get the mode and video in the
browser does not.

### The codec list promised 4096x2304, the decoders take 1920

`media_codecs_mediatek_video.xml` declared the hardware decoders for H.264, H.265 and
VP9 up to 4096x2304. The driver refuses anything wider than 1920 when a decoder is set
up (`configureCodec returning error -22`). An app that trusted the list picked the
hardware decoder for a 1440p file and got an error, where it could have taken a smaller
stream or the software decoder. Reported on XDA
([post](https://xdaforums.com/posts/90880008/)).

Measured on a Fire HD 10 (2017) in the video player, 1.34:

| | 1920x1080, 1920x1200 | 1080x1920 | 2048x1152 | 2560x1440 |
|---|---|---|---|---|
| H.264 | plays | plays | refused | refused |
| H.265 | plays | fails after the start | not tried | refused |
| VP9 | plays (1080p) | plays | not tried | refused |

From 1.34 the list says what the driver takes: H.265 up to 1920x1216, H.264 and VP9 up
to 1920 in either direction and no more 16x16 blocks than 1920x1216 has. With it the
2048x1152 and 2560x1440 clips play in the video player in all 3 formats, on the
software decoders; 1080p and 1920x1200 stay on the hardware.

What it does not mend:
- H.265 1080x1920 still fails in players that take a size for supported when its
  rotation is (ExoPlayer does). Phones store upright video as 1920x1080 with a rotation
  flag, which is not affected.
- The browser has no software decoder for H.265, so H.265 above 1920 shows nothing
  there, as a file and over WebRTC.
- How smooth 1440p is on the software decoders was not measured.

Seen on the way: H.264 2560x1440 over WebRTC plays on the hardware decoder with a whole
picture. The browser sets the decoder up at 640x480 and the stream then changes the
size, so the 1920 limit is a check at set-up, not what the chip can do. H.265 does not
get through that way.

### H.265 with coding blocks smaller than 64: shifted bands at some widths

Reported on XDA ([post](https://xdaforums.com/posts/90863465/), #3) with 1.30: an H.265
camera stream, 800x448, came out in shifted bands with a green bar at the bottom. A
first try to reproduce it failed, because the test encoder used its default block size
of 64. The reporter then found the trigger himself
([post](https://xdaforums.com/posts/90880008/)): the encoder's largest coding block
(CTU). With it the fault showed every time, with plain files, in the browser as MP4,
MSE and WebRTC alike. Cameras often use 32.

Before the fix:

| H.265 clip | block 64 | block 32 | block 16 |
|---|---|---|---|
| 800x448 | whole | shifted | shifted |
| 480x272 | | shifted | |
| 1440x816 | | shifted | |
| 1280x720 | whole | whole | |

So it took both: blocks smaller than 64 and a width that is no multiple of 64.

MediaTek's decoder hands out the picture in tiles of 16x32 (chroma 16x16), one row of
tiles after the other. The graphics buffer's row is the width rounded up to 64 (832 for
800), and that is what the composer and the GPU read. The decoder writes rows as wide
as the width rounded up to the stream's largest coding block: 800 with blocks of 32 or
16. Every row of tiles was then read 2 tiles off, and the end of the buffer stayed
empty, which was the green bar. Asking for a narrower buffer does not help: the
allocator rounds the row of this format to 64 whatever width it is given.

Fixed in 1.34 in `ACodec` (frameworks/av), the vendor's decoder is untouched:

- `ACodec` reads the largest coding block from the stream's sequence parameter set:
  from `csd-0` when the app passes it, from the input buffers otherwise (WebRTC sends
  it in the stream). The last set in front of a picture counts, as it does for the
  decoder.
- When the decoder's rows are shorter than the buffer's, the decoder keeps all of its
  buffers and the window gets a few more. The decoder uses its buffers as reference
  pictures, so they cannot be put right in place. For every picture shown `ACodec`
  copies the rows of tiles into a spare buffer, to where the readers expect them, and
  queues that copy.
- Such streams run with a fixed set of decoder buffers instead of buffers on demand. A
  change of size mid-stream goes through the usual rebuild of the output port.
- Blocks of 64, and widths where both roundings agree (640, 1280, 1920, also 816 with
  blocks of 32), stay on the old path without a copy.

Tested on a Fire HD 10 (2017), 1.34:

| | result |
|---|---|
| Video player: 800x448 (32, 16, 64), 848x480 (32), 816x464 (16, 32), 854x480 (16), 480x272 (32, 16), 1366x768 (32), 1440x816 (32), 1280x720 (32) | whole picture, 12 of 12 |
| Browser, MSE and WebRTC: 800x448 (32, 16, 64), 480x272 (32), 1440x816 (32), 1920x1080 (64) | whole picture |
| A stream that changes size and block size every 5s (1280x720/32, 800x448/32, 640x360/16, 848x480/16, 800x448/64, 816x464/16), as a file, over WebRTC and over MSE | whole through every change |
| Seek, pause, rotation, picture in picture, fullscreen in the browser, screen off and on | whole, no error |
| 1880x1056 (32) at 60 frames per second | 60.2 frames per second, no late frame; the decoder's thread takes 19% of one core, 8% without the copy |
| 1440x816 (32) at 15 frames per second | 15.0 frames per second, copy not measurable |
| 8 starts in a row | no graphics buffer left over |

Not covered:

- A stream that keeps its size and only changes its block size from 64 to a smaller one
  while it plays. The choice between the 2 paths is made when the buffers are set up.
- The secure H.265 decoder (Widevine L1). Its buffers cannot be read, so it is left
  alone, and it was not tested with such a stream.

## Found, documented, not fixed

### No newer browser engine for Android 9

Chromium 138 is the last WebView Google builds for Android 9. Cromite publishes
a WebView of Chromium 153 (`com.android.webview`, the same package name),
declared for Android 10 and up. With `minSdkVersion` lowered to 28 and the APK
re-signed, Android 9 accepts it as its WebView provider - and every page then
fails at once: `ClassNotFoundException:
com.android.webview.chromium.WebViewChromiumFactoryProviderForP`. Android 10
changed how a WebView draws into its app (a new draw functor in HWUI); from
Chromium 139 on only that path is left, and the class Android 9's framework
loads is gone. Bringing it back means porting the old drawing path into
Chromium and building it - beyond this project. 138 stays.

### Battery saver switch while charging

Android 9 refuses battery saver while power is connected
(`PowerManagerService.setLowPowerModeInternal()` returns false), so the quick
settings tile is greyed out then. LineageParts' *Extreme power saver* switch
stays enabled and, when refused, shows "The performance profile is currently
unavailable", which hides the reason. Unplugged both work, CPU cap included.
A fix (switch greyed out with "Not available while charging") was written
after the release of 2026-10-30 and held back then; it has not been taken up
since. Open.

### The largest single file under `/system/fonts`

`NotoSerifCJK-Regular.ttc` is **24MB** — bigger than the entire telephony
stack, and the biggest font by a wide margin:

```
24M  NotoSerifCJK-Regular.ttc
18M  NotoSansCJK-Regular.ttc
7.5M NotoColorEmoji.ttf
696K NotoSansSymbols-Regular-Subsetted.ttf
```

Only the **serif** variant is removed. `NotoSansCJK` stays, so Chinese,
Japanese and Korean still render; the difference appears only where an app
asks for CJK *in a serif typeface*, and then it falls back to sans rather
than to empty boxes. All four references in `fonts.xml` carry
`fallbackFor="serif"` and go with it — leaving them would point the font
chain at a file that no longer exists.

Checked on the built image rather than assumed:

- `fonts.xml` parses: 141 families, 241 fonts
- all **241** font references resolve to a file that is present
- the diff against upstream is exactly the four deleted lines
- upstream has 141 families and **245** fonts with none empty; removing the
  four leaves 141 families and 241 fonts, and **no family is left without a
  font**. That is the failure mode that would plausibly take `Typeface`
  initialisation down, and it does not occur.

Incidentally, WebView did not appear to use the serif fallback for CJK at
all: rendering `中文 日本語 한국어` in `font-family: serif` looked identical
to `sans-serif` with the font still installed.

**A warning, paid for.** The removal was first tried on the running device:
`sed -i` on `/system/etc/fonts.xml`, `mv` the font out of `/system`, reboot.
The device did not come back — no adb, no fastboot, no USB enumeration at
all. Nothing about the change explains that (the same edit in the build tree
produces valid XML with no dangling references), but the lesson stands on its
own: **do not hand-edit `/system` on a live device and reboot into it.**
Validate the built image, flash the built image. A system that will not
enumerate over USB cannot be recovered remotely — it needs someone to hold
the power button.

### logd deadlocks at boot and burns a core

Seen once; 6 later boots were clean, as were 8 `logd` restarts.

`top` showed `logd` at 100% of one core — 110,024 ticks over 1,080s of
uptime, 85% of it in the kernel, **16 voluntary against 121,080 involuntary
context switches**. `logcat` answered `read failure`: the whole system was
not logging.

ftrace with an 8MB buffer (the 7KB default overflowed and made the first
count worthless) caught **150,727 `futex` calls in 0.3s** — about 500,000
per second, 99% of all syscalls on the device, every one returning `EAGAIN`.

```
#03 liblog.so (init_transport_context+108)      ← __android_log_lock()
#04 liblog.so (android_logger_list_read+36)
#05 logd (LogTags::ReadPersistEventLogTags()+128)
#06 logd (LogTags::LogTags()+184)
#07 logd (LogBuffer::LogBuffer(…)+364)
#08 logd (main+1248)
```

logd was stuck **inside its own constructor**; `main()` never returned, so
the reader and writer threads were never started. Reading the memory out of
the process explains the loop:

```
7fae87a660  2f 2f 2f 2f … 2f 2f 2f 2f                       ////////////////
7fae87a690  2f 2f 2f 2f 2f 2f 2f 2f 02 20 2f 2f 2f 2f 2f 2f  ////////. //////
7fae87a6c0  00 00 00 00 … 00 00 00 00                       ................
```

The symbol table pins it down exactly: `0x660`–`0x6bf` is 96 bytes — the
first four objects of liblog's `.bss` (`lock_ratelimit`, `g_last_seconds`,
`g_last_clock`, `log_init_lock`), not one byte more or less. bionic reads the
16-bit state word, sees "shared" and "contended", and sleeps; the kernel
compares **32 bits** at the same address and finds `0x2f2f2002`. That never
matches, so `EAGAIN` comes back immediately, and in bionic's
`MutexLockWithTimeout` everything except `ETIMEDOUT` means "try again".

Bounded: no other process is affected — surfaceflinger, system_server,
SystemUI, Launcher3 and init all have zeros there. The file on disk has no
slashes at that offset either, so it is a runtime write. `stop logd; start
logd` clears it.

**Who writes the 96 bytes was not found.** The disassembly of `logd`,
`liblog.so`, `libbase.so` and `libcutils.so` contains no `mov w1, #0x2f`, so
it is not a fill with a literal. Chasing it further would mean a watchpoint
and restarting logd under a debugger, reproducible only during early boot.
Not done, and no speculative fix shipped: a watchdog that restarts logd would
be a workaround, not a cure.

### dex2oat aborted once

```
Abort message: 'optimization.cc:226] Check failed:
  most_recent_side_effects != nullptr && most_recent_induction != nullptr'
```

The 32-bit `dex2oat`, during a background compile of 97 packages. Line 226 is
the check before bounds-check elimination; it requires that a side-effects
and an induction analysis ran earlier in the pass list, and the default list
contains both. A failure there points at memory, not at logic. All 97
packages still ended at `status=speed`, so nothing was left uncompiled. One
abort in more than a hundred compilations; watched, not chased.

## Looked wrong, was not

### Headphones distorted above 80%

Reported once on XDA ([post](https://xdaforums.com/posts/86507633/)). Tested
on 1.19 with wired headphones: a test tone of 60, 440 and 2,500Hz near full
scale, volume raised step by step from 6 to 15. Clean up to 15, and loud
enough at 15.

### Old microSD card timing out

A 2014 card (NCard, 16GB) negotiated UHS SDR104 at 200MHz and then timed
out on every command (`error -110`, card reset, removed, found again), so
Android never mounted it. A 2016 SanDisk card in the same mode read 200MB
at 48MB/s without a single error: the card, not the slot or the kernel.

### Smaller things that looked wrong

- **9 tombstones after flashing.** 8 were older than the flash and
  survived in `/data` because it was a dirty flash. Only one belonged to the
  new build.
- **The `AlarmManager` wtf `removeLocked: Shouldn't for UID=1000`.** That
  guard clause *is* the protection — it refuses to delete system alarms and
  returns. It fires because `EXTRA_UID` in a package broadcast carries the
  appId, and every package with `sharedUserId="android.uid.system"` has
  appId 1000.
- **A compiler segfault during the build.** The build host has one faulty CPU
  core; the build script already avoids it.

### Replacing a system app by hand leaves its stale package cache

Seen after copying a rebuilt Settings.apk onto `/system`: the start page
showed other entries' titles - "MVNO-Wert" for *Network & internet*. New
strings had shifted the resource IDs, and the manifest's tile titles are
stored as such IDs in `/data/system/package_cache`, whose `Settings-16`
entry still dated from the day before although the APK was newer. Deleting
the entry and restarting fixed it. A flashed ROM rebuilds the cache with its
new fingerprint, so this only concerns testing by hand: after copying a system
app, delete its cache entry too.
