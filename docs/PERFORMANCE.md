# Performance

Everything here was measured on the test device, A/B, with the chip cooled to the
same temperature before each run. Changes that turned out to do nothing are
listed too, and so are the claims that had to be withdrawn or corrected.

Defects that are not about speed — crashes, a silently dropped SELinux
policy, a recurring system dialog — are in [DEFECTS.md](DEFECTS.md).

## Amazon's thermal limits never applied

Found on 2026-12-09 while comparing with stock Fire OS. Fixed in the build
after 1.29.

Fire OS starts `thermal_manager` at boot. It loads `/etc/.tp/thermal.conf`
and writes Amazon's limits into the kernel, among them the CPU zone:

```
7 120000 0 mtktscpu-sysrst 118000 3 mtk-cl-kshutdown00 102000 0 cpu00
  99000 0 cpu03 96000 0 cpu08 93000 0 cpu13 90000 0 cpu19 ... 250 1
```

Here the service started, printed `mtcloader fails to open .tp.settings and
exits!` and stopped, so the kernel kept its own built-in limits. A cooler
`cpuNN` caps CPU and GPU together at NN×100+700mW (`mtk_ts_cpu.c`):

| | first step | then |
|---|---|---|
| kernel default (until now) | 65c: 3.1W | 75c: 2.3W, 85c: 1.5W |
| Amazon (Fire OS, now) | 90c: 2.6W | 93c: 2.0W, 96c: 1.5W, 99c: 1.0W, 102c: 0.7W |

The emergency limits differ slightly: 117c (reset) in the kernel's, 118c (shutdown) and 120c (reset) in Amazon's.

Measured on a Fire HD 10 (2017): 8min of load on all 4 cores, A-B-A-B with the chip
cooled below 50c before each run:

| | work done | big cores, mean | below top clock |
|---|---|---|---|
| kernel default | 25507 / 26270 | 933 / 783MHz | 77 / 89% of the time |
| Amazon's limits | 30782 / 32467 | 1150 / 1290MHz | 52 / 41% of the time |

About 22% more work under long load. Short bursts are unchanged: the first
minutes stay below 65c either way.

The cause: the loader keeps its state in `/data/.tp/.settings`
(system:system, 0660). The service runs as root but without
`CAP_DAC_OVERRIDE`, which the SELinux policy does not grant, and root
without that capability is an ordinary user to the file system. A rule
added earlier only silenced the denial (`dontaudit`), with a comment that
throttling at 90c demonstrably kicked in. That comment was wrong. The fix
gives the service the group `system` (`init.mt8173.rc`), which is all it
needs. Checked after a cold boot: `/proc/driver/thermal/tzcpu` shows
Amazon's 7 trip points without anything done by hand.

A trap while measuring: writing to `tzcpu` needs all 33 fields, including
the last one (`MA_len`). With 32, the kernel takes only the first number,
the trip count, and keeps the old trip points; `echo` still returns without
an error message. The first A/B runs compared 2 identical settings
because of that.

## Performance profiles

Added on 2026-12-09. Settings > Battery > Battery saver and performance
has a slider with 3 profiles (LineageOS's own page, the names are
Lineage's). Each one sets the thermal policy, nothing else:

| profile | from | CPU budget per step |
|---|---|---|
| Power save | 65c | 3.1W, 75c 2.3W, 85c 1.5W (the kernel's own) |
| Balanced (default) | 90c | 2.6W, 93c 2.0W, 96c 1.5W, 99c 1.0W, 102c 0.7W (Amazon's) |
| Performance | 90c | 3.1W, 93c 2.6W, 96c 2.0W, 99c 1.5W, 102c 1.0W |

The emergency limits: 117c (reset) in Power save, 118c (shutdown) and 120c (reset) in the other 2. Battery saver
switches to Power save on its own, as LineageOS does. The kernel's table for Power save also has a step at 900c (0.9W)
that never fires: MediaTek's own default for the MT8173, kept as it is.

Measured on the test device, 2min of load on all 4 cores, A-B-A-B, cooled below
50c before each run, screen on, on USB power:

| | work done | big cores, mean | case, peak |
|---|---|---|---|
| Performance | 9686 / 9242 | 1142 / 1018MHz | 31.4 / 32.2c |
| Balanced | 9144 / 9083 | 1020 / 986MHz | 32.1 / 32.2c |

About 4% more, the same on a second kernel build (5%), with the case no
warmer. A small gain, not a new class of device. Power save is the kernel's own table,
measured further up as the kernel default: about 20% less work under long load, and the chip stays well below
90c. The work numbers are not comparable with the table further up, which
used 8min runs.

How it is built: LineageOS asks `vendor.lineage.power` once at boot how
many profiles exist and hides the slider without an answer, so
`power/lineage/service.cpp` answers 3. The chosen profile arrives as
`SET_PROFILE` hint in `power.mt8173`, which writes one 33-field line into
`/proc/driver/thermal/tzcpu`. LineageOS applies the saved profile again
about a second after boot, after `thermal_manager` has written Amazon's
values; checked with a reboot on Performance.

## 2 cores, gone, on every second boot

The largest single find, and it was not a regression introduced here — it
had always been there.

Screen off, nothing touched, read straight from `/proc/<pid>/stat`:

```
com.android.systemui   1017 ticks per 10 s
com.android.launcher3  1011 ticks per 10 s
```

At `CONFIG_HZ=100`, 1000 ticks per 10s is one core fully busy. The thread
had 4 voluntary against 283,282 involuntary context switches: it never gave
the CPU up.

```
"RenderThread" sysTid=998
  #00  /system/lib64/libc.so (__pselect6)
  #01  /system/lib64/libc.so (select+132)
  #02  /system/vendor/lib64/hw/gralloc.mt8173.img.so
```

The strings in the blob name it: `gralloc_subchannel_client_worker`. It is
PowerVR's "subchannel" between an application and the compositor, carrying
buffer format hints. Every client process opens a pipe pair to
SurfaceFlinger and listens on it.

Disassembled, the loop is:

```
b764   bl   select@plt
b770   b.eq b6f4          timeout            -> back to the top
b77c   tbz  ..., b6f4     nothing readable   -> back
b790   bl   tee@plt       peek, consuming nothing
b7a0   b.le b6f4          fewer than 4 bytes -> BACK, nothing consumed
b7b4   bl   vmsplice@plt
b7c8   b.ne b6f4          type != 1          -> BACK, nothing consumed
b7d0   b.ne b6f4          length != 24       -> BACK, nothing consumed
b7e4   bl   <handler>
b7e8   b    b6f4
```

`tee()` peeks without consuming, and there is no `read` or `splice` anywhere
in the loop. A message that is not exactly 24 bytes of type 1 stays in the
pipe forever, `select()` reports it readable again immediately, and the
thread burns a core until reboot.

The inconsistency is the giveaway: on `select()` or `tee()` failure the same
code shuts the subchannel down cleanly — the strings *"Client subchannel
select() failed. Shutting down subchannel"* are right there. On an
unparseable message it does not.

4 boots on the **completely unmodified** ROM, `libgui.so` checksum
verified:

| boot | ticks per 10s | |
|---|---|---|
| 1 | 8 | clean |
| 2 | 1576 | **spinning** |
| 3 | 26 | clean |
| 4 | 1634 | **spinning** |

**The fix** is two branch targets per architecture, redirected to the exit
the blob already uses for subchannel errors:

```
64 bit   b7a0  b.le b6f4 -> b.le b830      0x54fffaad -> 0x5400048d
         b7d0  b.ne b6f4 -> b.ne b830      0x54fff921 -> 0x54000301
32 bit   7e9e  ble.n 7e14 -> ble.n 7ef4    0xddb9 -> 0xdd29
         7eba  bne.n 7e14 -> bne.n 7ef4    0xd1ab -> 0xd11b
```

The wrong-message-type branch is deliberately left alone: other types may
well be routine, and bailing out there would overreach.

8 boots with the patched blob: 16, 8, 14, 18, 12, 12, 10, 16. All 8
times clean. Against a 50% base rate that is a 0.4% chance of coincidence.
UI intact, camera running with live preview and 2 devices, zero graphics
errors in the log, scrolling at 1.88% janky frames with a 90th percentile
of 6ms — at 73c.

**Not the boot order.** On XDA the same bug was reported as "170% CPU" and
traced, by another analysis, to the start order: the graphics allocator and
composer start before `pvrsrvctl` has set up the PowerVR driver
([K_Meleon, November 2026](https://xdaforums.com/posts/90828203/)). The order
is real - `ro.boottime` shows the allocator at 4.19s and `pvrsrvctl` at 4.23s,
because the `hal` class starts before the `core` class - but it is not the
cause. Measured on 1.18 with the **unpatched** blob, ticks per 10s for
SystemUI / launcher, 60s after boot:

| start order | boots | spinning | ticks |
|---|---|---|---|
| as shipped (allocator first) | 8 | 8 | 740 to 1013 |
| `pvrsrvctl` first (`exec_start` in `late-fs`, done before the allocator starts) | 4 | 4 | 967 to 1013 |
| as shipped, patched blob | 3 | 0 | 0 to 3 |

With the driver fully set up first, the thread spins all the same. The order
change is therefore not in the ROM; the blob patch is the fix. Worth noting:
on 1.18 the unpatched blob spun on every boot, not on every second one as on
the stock build. Why is not known; the faster boot is a guess, not a finding.

## The kernel had no cpusets

In Android 9 the entire foreground/background split hangs off cpusets.
`system/core/libcutils/sched_policy.cpp` sends `SP_BACKGROUND` to
`/dev/cpuset/background/tasks` and nowhere else; the `bg_non_interactive`
group under `/dev/cpuctl` that older releases used is gone. Without the
controller `/dev/cpuset` never mounts, init leaves empty directories behind,
and every call to `set_sched_policy()` writes into nothing.

Measured on the old build, threads by the core they last ran on
(cpu0/1 are the A53s, cpu2/3 the A72s):

| process | on cpu2 | on cpu3 |
|---|---|---|
| `com.google.android.gms` | 12 | 8 |
| `com.android.vending` | 12 | 8 |
| `com.android.systemui` | 7 | 3 |

**What the fix actually does, measured afterwards.** Not what that table
suggests. Android puts `gms` and `vending` in `/foreground`, which is
`0-3` — they were allowed on the fast cores before and they still are. That
is AOSP's classification, not something the cpusets change.

What the working controller does confine to the little cores is the system
daemons: 63 tasks in `background` and `system-background`, among them all
six `logd` threads, five of SurfaceFlinger's, `storaged`, `statsd.writer`,
`servicemanager` and `tombstoned`. Before, none of that was confined at all,
because `/dev/cpuset` was never even mounted and every `set_sched_policy()`
call wrote into nothing.

**Apps only joined in later.** The daemons above are moved by `init`, which
is root. Apps are moved by `system_server`, and cgroup v1 refuses that for
another uid unless the controller has an `allow_attach` hook - `cpuctl` had
it, `cpuset` not. Every move failed (`add_tid_to_cgroup failed`), so an app
behind the screen kept all four cores and the one in front never reached
`top-app`. With the hook (kernel patch 0012) the browser goes to `top-app`
while shown and to `background`, cores 0-1, after Home.

Enabling the controller alone makes it **worse**, which is why this needs
three more kernel changes. With hotplug active the masks decay:

```
0-3  ->  0-2  ->  0-1  ->  0
```

40s, and foreground and UI sit on cpu0 alone.
`hotplug_update_tasks_legacy()` writes the shrunken mask back into
`cs->cpus_allowed`, destroying the intent; when the core returns nothing
grows back. The modern path in the same file only touches `effective_cpus`.
So: keep `cpus_allowed` as the intent, let `effective_cpus` track reality,
and set the root cpuset to `cpu_possible_mask` — which `cpuset_bind()`
already does for the default hierarchy.

### A side effect worth knowing about

Switching cpusets on also activates something AOSP had written but could
never run. `frameworks/native/services/surfaceflinger/main_surfaceflinger.cpp`:

```cpp
    // Put most SurfaceFlinger threads in the system-background cpuset
    // Keeps us from unnecessarily using big cores
    if (cpusets_enabled()) set_cpuset_policy(0, SP_SYSTEM);
```

So the compositor's main thread moves to the two A53s. On a device whose
small cores are this weak that is worth questioning, so it was measured —
A/B, interleaved, 5 rounds, cooled to the same temperature each time:

| | SurfaceFlinger on the little cores | on all four |
|---|---|---|
| janky frames | 3.63 / 3.83 / 0.00 / 0.00 / 1.25% | 0.00 / 3.83 / 3.52 / 4.85 / 0.00% |
| mean | 1.74% | 2.44% |

**No signal.** The spread inside each arm is larger than the gap between
them; both have clean runs and both have four-percent runs. The 50th and
90th percentiles sit at 5–6ms either way — the jank lives entirely in the
tail. AOSP's choice stands, and nothing was changed.

## The serial console was on

```
console=tty0  console=ttyS0,921600n1  console=ttyMT0,921600n1
...  printk.disable_uart=0
```

Every kernel message went out over the debug UART synchronously, with
interrupts disabled, whether or not a cable was attached. At roughly a
hundred bytes per line and 921600 baud that is about a millisecond of stall
per line, and thousands of lines during boot.

`BOARD_KERNEL_CMDLINE` cannot win this: the bootloader appends its
parameters *after* the ones from `boot.img` (ours sit at positions 6 to 8,
`printk.disable_uart=0` at 14), and for module parameters the last
assignment wins. A `core_initcall` runs after `parse_args()` and before
device initialisation, so that is where it goes. Runtime escape hatch for
debugging: `echo 0 > /sys/module/printk/parameters/disable_uart`.

Boot, kernel phase only (nothing but the kernel runs there):

| | before | after |
|---|---|---|
| kernel start to mount | 4239ms | 3172ms |

Whole boot, same conditions: 54.8s to 25.5s (a build from before the fsck fix
below).

## 9s of fsck on every boot

`mount_all` took 9.3 to 9.8s on every start, nearly all of the gap between
the kernel and Zygote: `fsck.f2fs -a` checked the whole 27GB data partition
each time. Visible only after raising the kernel's log buffer - it had 16KB
(`LOG_BUF_SHIFT=14`), and everything before second 22 of a boot was gone;
`log_buf_len=256K` on the command line now keeps it.

The checker and the file system do not belong together. Android 9 formats
`/data` with `quota_ino`, `verity` and `nat_bits`; the kernel's f2fs is the
one from Linux 3.18 and knows none of them. So every boot fsck found the
quota files and `nat_bits` out of date - the kernel never writes them - and
"fixed" them, along with the SIT types, ending in `other corrupted bugs
[Fail]` each time. With quota inodes present, the new tools run the full
check whenever the last checkpoint lacks the umount flag, and it lacked it
for two reasons: the 3.18 driver writes no checkpoint at umount when the file
system is clean, and Android's `sync` before shutdown always leaves it clean
(fixed in the kernel, as upstream did in 4.2); and on some shutdowns `/data`
is still busy and is not unmounted at all.

`/data` is now mounted without `check`. The kernel replays fsynced data on
mount by itself; what the checker repaired was its own idea of the format.
`mount_all` went from 9.8s to 0.24s, Zygote starts at 4.3s instead of
13.3s, and the boot animation ends at 21.5s instead of 30.3s (2026-10-29;
the end of the boot animation, a different measure and build than the 25.5s
above).

Why `/data` was busy at shutdown: `system_server` takes 1.7s to die after
`SIGKILL`, because every input device it closes waits out a full RCU grace
period (`evdev_release` -> `synchronize_rcu`, at `HZ=100` with idle ticks
off). With everything dying at once, it outlasted init's 6s and held `/data`.
Expedited grace periods (`/sys/kernel/rcu_expedited`) bring that exit down to
0.09s; they are switched on only in the `shutdown` trigger, not at runtime.
In three reboots `/data` was unmounted cleanly twice, before not once. Something
else still holds it now and then; init's `sync` before the reboot covers that.

The rest of that end is the boot animation itself: after the system is ready
it still finishes its loop and plays the 220-frame closing sequence, 4 to 6
seconds. Left as designed.

## App starts ran at a falling clock

The power HAL brought all four cores online for an app start, but the clock
stayed with the governor - and `interactive` counts the waits on storage as
idle, so it clocked down in the middle of every cold start. Now the HAL also
raises `scaling_min_freq` of both clusters to the top of their regular tables
(1404 and 1807MHz) until the app has drawn, at most 3s. The big
cluster's cpufreq files only exist while it is online and lose their limits
when it goes off, so the HAL sets them again every 50ms during the start.
The HAL needed write access to `sysfs_devices_system_cpu`.

Cold starts, page cache dropped before each, 4 rounds, medians:

| | before | after |
|---|---|---|
| Settings | 580ms | 473ms |
| Browser | 1874ms | 1594ms |
| Gallery | 661ms | 511ms |
| Files | 665ms | 567ms |
| Camera | 1047ms | 918ms |

No overclocking: the ceilings are the stock tables'. The floor drops back the
moment the app has drawn.

## The f2fs mount options never applied

The fstab asked for `inline_xattr,inline_data,inline_dentry,flush_merge`, but
`/proc/mounts` showed none of them and there was no `f2fs_flush` thread: this
kernel does not know `inline_dentry`, and one unknown option made it drop the
rest. Now `inline_xattr,flush_merge` (and no `inline_data`, which was new and
still being fixed in 3.18). Four writers, 60 small writes each with `fsync`,
as when several apps save their databases at once: 6.2 to 6.7ms per write
before, 4.3 to 4.8ms after - about 30% less. `flush_merge` lets one cache
flush on the eMMC serve several waiting `fsync` calls.

## Read-ahead: 512kB instead of 128kB

How far the kernel reads ahead on the eMMC. Measured on a Fire HD 10 (2017) with the
page cache dropped before every run, 3 values in alternating rounds:

| read_ahead_kb | 4 cold app starts | 253MB read in one go |
|---|---|---|
| 128 | 2091 / 2099ms | 1.00 / 1.00s |
| 512 | 2156 / 2024ms | 0.90 / 0.90s |
| 2048 | 1966 / 2027ms | 0.93 / 0.95s |

App starts do not care, inside the noise. Large files read 10% faster at
512kB, and 2048kB adds nothing on top while holding more pages in memory that
were never asked for. The ROM now sets 512kB at boot.

## Web apps drew on one CPU thread

Installed web apps opened their window in 0.7s, and their page had loaded
after under a second, but script-heavy ones showed nothing for another 2-3s.
In that gap the renderer ran 4s of CPU in 4.5s, 75% of it in one worker
thread: page rasterization. Chromium keeps it in software on this PowerVR
driver (`rasterization: disabled_software`) and gives software raster a single
thread (`multiple_raster_threads: disabled_off`); the ROM had also kept it
there on purpose, because for scrolling the GPU brought nothing.

First paint, 3 cold starts each, on the test device:

| | CPU raster (before) | 2 raster threads | GPU raster |
|---|---|---|---|
| Script-heavy web app | 3.4-4.4s | 2.1-3.0s | 1.1-1.8s |
| Lighter web app | 1.9-2.4s | 1.5-2.4s | 1.2-1.5s |

GPU rasterization it is (`--enable-gpu-rasterization`, written to the
WebView's command line at boot, see `onfirelos-webview.rc`): a third of the
wait for the heavy app. Scrolling Wikipedia was unchanged in alternating runs
(1-2% against 2-3% late frames), no GPU reset or lost context in any run, about
10MB more graphics memory. It applies to every app that uses the WebView.

## Standby

Measured on a Fire HD 10 (2017), without cable (over USB it never sleeps), screen off,
Wi-Fi on, 69 minutes:

| | |
|---|---|
| Awake | 2 minutes, 97% of the time in deep sleep |
| Drawn (charge counter) | 5.4mAh, about 0.1% per hour |
| Battery level | 59% before and after |

The charge counter is coarse; the level not moving by 1% in 69 minutes is the
firm bound. The largest single waker was ON-FireAI, fixed since (see
[DEFECTS.md](DEFECTS.md)); then Android's own maintenance windows (14s), the
Aurora Store's update check (8s) and the clock's weather (2s).

## Apps were never compiled

Of 106 system apps, **none** shipped with an `oat` directory. 88 sat at
`status=quicken`, and `com.android.systemui` at `status=verify`, running in
the interpreter.

| cold start | quicken | speed |
|---|---|---|
| Calculator | 522 / 524ms | **404 / 423ms** |
| Clock | 841 / 759ms | **664 / 696ms** |

About 20% for Calculator in both rounds; Clock 21% and 8%. It makes **no** difference to
sustained scrolling — measured 3 times crosswise with forced filters,
0.00 / 5.08 / 0.00% janky against 4.95 / 0.00 / 0.00%.

Compiling at build time would add several hundred MB to `/system`, where
about 380MB were left at the time (2026-10-27), so the work goes to Android's own background job via
`pm.dexopt.bg-dexopt=speed`. It runs when the device is idle and charging
and writes into `/data`. Verified working: 0 packages at `speed` before the
job, 22 after ninety seconds.

## Core hotplug costs a quarter of every cold start

MediaTek's hotplug governor takes two of four cores offline at idle. Every
app launch out of idle pays for powering the cluster back up.

| | TotalTime |
|---|---|
| cores taken offline (stock) | 710 / 599 / 694ms |
| all cores kept online | **515 / 521 / 530ms** |

Keeping them online is not free and the obvious compensation is unavailable:
`/sys/kernel/debug/cpuidle/idle_state` reports `mcidle_switch=0`, so
multi-core deep idle is disabled in the driver, and switching it on never
made `mcidle_cnt` move. So the delay is tuned instead:

| `/proc/hps/down_times` | time until preview runs |
|---|---|
| 10 (stock) | 936 / 932 / 957ms |
| **60** | **806 / 755 / 771ms** |
| hotplug off entirely | 786 / 757 / 749ms |

Almost all of the gain, and the cores still sleep at real idle and with the
screen off.

## Build flags

`TARGET_CPU_VARIANT` was `generic`, so the whole native build got no `-mcpu`
and was scheduled for an unspecified ARMv8. `build/soong/cc/config/
arm64_device.go` has no `cortex-a72`; for big.LITTLE `cortex-a53` is the
intended choice — the same file maps `cortex-a73` onto it. Nothing changes
for ART: `instruction_set_features_arm64.cc` already treats `generic` as
`cortex-a53`.

`MALLOC_SVELTE` was set. Per `external/jemalloc/Android.bp` that means one
arena and no thread cache, so every allocation in the system takes the same
lock. It is meant for devices with very little memory; this one has 1.8GiB.

4 kernel debug options were on in the generated config: `DEBUG_PREEMPT`
(checks state on every `smp_processor_id()` and every preemption change),
`HMP_TRACER`, `SCHEDSTATS` and `SCHED_DEBUG`. The expensive ones —
`LOCKDEP`, `PROVE_LOCKING`, `SLUB_DEBUG`, `FUNCTION_TRACER`, `KASAN` — were
already off, and the kernel builds with `-O2`. The defconfig patch turns all
4 off.

## Heat beats every setting

The same measurement, the same system, different temperatures:

| | time until preview runs |
|---|---|
| 86–89c, throttle engaged | ~1600ms |
| 38–42c | ~900ms |

A factor of 1.8, more than any single change here. The first throttle step
is at 90c and 10min of camera use reaches it. (Until 2026-12-09 it
was really at 65c, see "Amazon's thermal limits never applied" above; this
measurement was taken with those limits.) That is the argument
for the whole approach: do less work, rather than clock higher.

## Withdrawn

**The camera log properties do nothing.** An earlier version of this
document claimed the MediaTek camera stack could be silenced through 16
`debug.camera.*` properties, worth 10% and a twentyfold drop in
variance. Measured properly, with the camera actually running:

| | camera lines in 5s |
|---|---|
| unset | 2416 / 2673 |
| set to 0 | 3331 / 2889 |
| set to 3 | 4206 |

Unset and zero are identical inside the noise. The built-in default is
already the quiet one; only raising the value makes it louder. The original
measurement had been taken while the camera was not running at all.

The stack really does write about 500 lines per second during preview. It
just cannot be turned off this way — those are unconditional calls in the
blob.

## The GPU is not the bottleneck

Worth stating because it is the first thing everyone reaches for.

At idle and **during scrolling**, the GPU sits at 253.5MHz — the lowest of
its operating points. It never ramps. Pinned to the top point through
`/proc/gpufreq/gpufreq_opp_freq`, 3 interleaved rounds of 6 swipes each
in Settings:

| | janky | 50th | 90th | 99th |
|---|---|---|---|---|
| free (253.5MHz) | 0.34% / 0% / 0% | 5–6ms | 6ms | 7–9ms |
| pinned (698MHz) | 0% / 0% / 0% | 5ms | 6ms | 7–9ms |

Identical inside the noise. 253.5MHz renders this interface with a 90th
percentile of 6ms, which is a third of the 16.7ms frame budget. Raising the
GPU would buy heat, not frames.

A correction from 2026-12-09: the "698MHz" step never reached the hardware.
Read back from the PLL, a pin to 698MHz leaves the GPU at its previous clock
(see [STATUS.md](STATUS.md#overclocking-cpu-and-gpu-switched-off)), so the pinned row most likely ran
at 253.5MHz as well. The comparison carries no weight; the free-running row
alone still shows the GPU is not what limits scrolling.

## Where the Spotify stutter actually is

The complaint that started this: scrolling in Spotify feels rough. Measured
over 471 frames, against Settings over 489 as a control, same gesture, same
session:

| | Settings | Spotify |
|---|---|---|
| janky frames | **0%** | **6.6%** |
| 50th percentile | 5ms | 8ms |
| 99th percentile | 7ms | **125ms** |
| slow UI thread | 0 | 12 |
| slow bitmap uploads | 0 | 0 |
| slow draw commands | 0 | 2 |
| frame deadline missed | 0 | 13 |

Zero slow bitmap uploads and 2 slow draw commands: it is not texture upload
and not the GPU. 12 slow UI thread frames and a 125ms 99th percentile:
it is work Spotify does on its own UI thread. The system renders its own
interface at 0% janky in the same session.

Spotify is compiled: `status=speed`, `reason=bg-dexopt`. Of the installed
packages, 94 sit at `speed` and none at `quicken`, so the dexopt work above is
fully in effect for it.

**A measurement artifact worth knowing about.** `dumpsys gfxinfo` reported
"Number High input latency: 454" of 471 frames for Spotify — which looks
damning until the control shows 486 of 489 for Settings at 0% janky. The
counter is measuring the latency of `input swipe` injection, not what a finger
would produce. It carries no signal in a scripted measurement.

## What cannot be tuned here

- **schedtune does not exist in this kernel.** `/dev/stune/{top-app,
  foreground,background,rt}` are created by init and are *empty* — no
  `schedtune.boost`, no `tasks`. `kernel/sched/tune.c` is not in the tree and
  there is no `CONFIG_SCHED_TUNE`. This is a 3.18 HMP kernel
  (`CONFIG_SCHED_HMP`, `SCHED_HMP_PLUS`, `HMP_PRIO_FILTER_VAL=5`), and
  Android 9's top-app boost is inert on it. Enabling it would mean porting
  the EAS scheduler, which is a different project.
- **`top-app` and `foreground` are the same thing here.** Both cpusets are
  `cpus=0-3`; only `background` and `system-background` are narrowed to the
  two little cores. Which group an app lands in therefore changes nothing on
  this device — and with schedtune absent, there is no boost attached to the
  distinction either.

## Measured and discarded

- **`discard` on `/data`.** The 3.18 f2fs issues its discards synchronously
  inside the checkpoint, which looked like a source of `fsync` stalls. Deleting
  400MB and then writing 4KB with `fsync`: 40ms, the `sync` after it 120 to
  140ms. The eMMC discards fast; nothing to gain. Kept.
- **VSYNC phase offsets** (app 7.5ms, SurfaceFlinger 5ms, leaving an app
  14.2ms per frame instead of 16.7). In portrait the app drawer runs at 0 to
  0.3% janky frames and the Settings list at 0%, 90th percentile 14ms and
  7ms. Moving the phases would add input latency for no measurable gain.
  Kept.
- **The big cores' governor.** Each cluster has its own `interactive`
  settings; the global `cpufreq/interactive/` the init script wrote to does
  not exist on this kernel, so those lines were dead and are gone. The
  settings are the kernel's defaults - at 95% load the A72s go straight to
  1807MHz - and they reset whenever the big cluster is hotplugged, so
  anything written to them would not last either. An intermediate 1508MHz
  step would run cooler (881 instead of 956mV) but slow every burst.
  Measured: 4 runs of 8min with 4 cores at full load, alternating,
  each from below 50c. Stock settings 5095 and 4713 blocks, the
  1508MHz step 4817 and 4714; 64-67c in every run. MediaTek's
  power budget pulls the A72s down to 1001MHz after 2-3min
  either way, so the step neither runs cooler nor lasts longer - it only
  loses the first minutes. Not made.
- **Gecko instead of WebView.** WebView stays at Chromium 138, so Firefox's
  engine was measured as a possible base for the browser, against Jelly with
  GPU rasterization. Firefox blocks this PowerVR driver for its GPU path
  (`FEATURE_FAILURE_POWERVR_FENCE_SYNC_CRASH`) and draws in software; forced
  onto the GPU it ran 15 minutes without a crash, but was not faster. Cold
  start 3.0s against 1.5s, first paint on Wikipedia/Excalidraw/Squoosh
  1.2-2.0s against 0.9-1.4s, late frames while scrolling 3-9% against 1-2%,
  memory with one page open 510-540MB against 230MB. Jelly stays on WebView.
- **The microphone behind the wake word.** On the charger, with the wake word
  listening, the audio HAL takes about 12% of one core (simpleperf, 10s): 47%
  of it the kernel copying samples out of the audio buffer
  (`__memcpy_fromio`), 34% MediaTek's record enhancement
  (`libspeech_enh_lib`, noise reduction on every plain `MIC` recording), 10%
  resampling 48 to 16kHz. The raw input (`UNPROCESSED`) is not offered by
  this HAL, and `MTK_AUDIO_HD_REC_SUPPORT=no` in `AudioParamOptions.xml`
  changes nothing after a restart of the HAL: the same 34%. The other sources
  do not help either (measured one by one with the listener paused, 1.34):
  `CAMCORDER` and `UNPROCESSED` run the same enhancement, `VOICE_RECOGNITION`
  and `HOTWORD` come 21dB quieter and run another filter bank (`libasp`),
  which took 21% of a core with the wake word listening on it instead of 13%.
  Left as it is; on battery the wake word pauses anyway.
- **zram read-ahead.** `vm.page-cluster` was 3, decompressing 8 pages on every
  swap-in; now 0, the usual value for compressed swap. A small effect at
  1.8GiB, not measured separately.

- **Triple buffering.** `ro.sf.disable_triple_buffer` defaults to 1 and the
  tree sets nothing. Switched on: 9.6 / 16.2% janky against 10.7 / 16.0%.
- **Interrupt affinity.** Every hardware interrupt lands on cpu0 — storage
  542k, display 841k, GPU 186k, Wi-Fi 78k. The GIC picks the lowest allowed
  core, and affinity set to cpu1–cpu3 does not hold because those cores get
  taken offline. Measured with hotplug disabled: 786 / 757 / 749ms against
  741 / 768 / 768ms. No difference.
- **Governor tunables.** `go_hispeed_load` 95 → 85 and
  `input_boost_cpu_num` 2 → 4: inside the noise on cold start.
- **`CONFIG_MTK_LOCK_DEBUG`.** Looks expensive, does nothing: it only takes
  effect in `kernel/locking/lockdep.c` and `spinlock_debug.c`, and both
  files are only built when `LOCKDEP` or `DEBUG_SPINLOCK` are on. Both are
  off.

## Looks like a problem, is not

- **A boot of 46s instead of 13s.** `StartUsbService took 32685ms` - but USB
  only waited for storage. Android had not trimmed `/data` for over 3 days
  (the nightly idle job needs the tablet charging and unused, and it never
  was during development nights), so it ran `fstrim` at boot: `Trimmed
  22768779264 bytes on /data in 33397ms`. The 3.18 f2fs hands back all free
  space on every trim, which takes half a minute and stalls other I/O. With
  normal use the job runs at night and the boot never sees it.
- **Load average 8.7 at idle.** 8 MediaTek kernel threads sit in
  uninterruptible sleep. They count toward the average and consume nothing;
  the CPU was 381% idle at the time.
- **Storage.** 92MB/s write, 196MB/s read on f2fs.
- **App installation.** A 7.8MB app installs in 6.8s, 1.47s of that
  `dex2oat`.
- **Encryption.** The data partition is not encrypted.
