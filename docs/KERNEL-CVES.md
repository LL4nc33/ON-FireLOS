# Kernel security backports

The kernel is Amazon's 3.18.140. Upstream 3.18 ended in 2017 and Amazon stopped updating this tablet long before
that, so the kernel misses years of fixes. `patches/kernel_amazon_suez/0018-security-fixes-cve-backports.patch`
adds **268 upstream fixes for 246 CVEs**.

To put the number in proportion: only about 70 of them change code that is actually built for this tablet
(a compiled `.c` file or a shared header). The rest fix drivers and subsystems that are compiled out here. They stay
in, so the source is complete if a feature is switched on later, but they do not change the running kernel.

## Where they come from

The fixes are upstream Linux commits as collected by
[DivestOS Kernel_Patches](https://github.com/Divested-Mobile/Kernel_Patches) (state of 2024-12-07). That collection
holds one directory per CVE, with the commit for each kernel line it was backported to.

## How they were chosen

1. Every patch of the collection was tested against this kernel with `git apply --check`:
   471 were already in, 303 applied cleanly, 1885 did not apply. Most of those 1885 are for code this kernel
   does not have, or need a hand-made backport.
2. Per CVE, one variant was applied: the 3.18 one where it exists, otherwise the oldest line that fits.
3. **A CVE whose fix consists of several commits went in completely or not at all.** 15 CVEs where only
   some of the commits fit were taken out again: a half-applied fix can be worse than none.
   Those were 2016-2188, 2016-3843, 2016-6198, 2017-13218, 2017-5754 (x86 only anyway), 2018-14612, 2018-9517,
   2019-19051, 2020-0429, 2020-0466, 2020-27067, 2021-0961, 2021-3428, 2021-39636 and a group of USB sound fixes.
4. 3 CVEs applied cleanly but need code that only came after 3.18, and were dropped:
   - 2021-47277 (KVM): uses `linux/nospec.h`. KVM is not built for this tablet.
   - 2020-0427 (pinctrl): uses `kstrdup_const()` from Linux 4.0.
   - 2016-20022 (USB): uses `USB_SPEED_SUPER_PLUS` from Linux 4.5.
5. One fix compiled only after a small change: the `net_rand_state` fix (2020-16166) declares the variable
   with `__latent_entropy`, a GCC plugin attribute this kernel does not know. The attribute is left out, as in the
   4.4 backport upstream; the fix itself is applied.

## Tested

On the tablet with the new kernel: boot, Wi-Fi (5GHz), Bluetooth, sensors and the cover's hall switch,
both cameras present, audio, GPU (no resets), SELinux enforcing, no crashes. Two warnings in the boot log
(`add_uevent_var: buffer size too small` from the device tree, an invalid GPIO in `wmt_loader`) are MediaTek's,
not from these fixes.

## What this does not cover

- Fixes that did not apply cleanly were not backported by hand.
- Vulnerabilities in Amazon's and MediaTek's own drivers are only fixed where an upstream fix exists.
- Android 9's user space gets no security updates from Google any more.

## Applied CVEs

**2014** (1): 2014-9892

**2015** (7): 2015-7833, 2015-7837, 2015-8709, 2015-8816, 2015-8844, 2015-8845, 2015-8956

**2016** (21): 2016-0723, 2016-10318, 2016-10741, 2016-1583, 2016-2069, 2016-2184, 2016-2549, 2016-3672, 2016-3775, 2016-3857, 2016-4470, 2016-4486, 2016-4794, 2016-4805, 2016-5244, 2016-5696, 2016-6197, 2016-6828, 2016-8630, 2016-8645, 2016-9756

**2017** (22): 2017-0523, 2017-0866, 2017-10911, 2017-12762, 2017-13215, 2017-13220, 2017-16536, 2017-16644, 2017-16650, 2017-16994, 2017-16995, 2017-17741, 2017-18216, 2017-18509, 2017-2583, 2017-5549, 2017-5551, 2017-5669, 2017-6348, 2017-7273, 2017-7518, 2017-9698

**2018** (9): 2018-10323, 2018-1066, 2018-11939, 2018-13094, 2018-15594, 2018-18690, 2018-19824, 2018-21008, 2018-8043

**2019** (74): 2019-10220, 2019-12881, 2019-13631, 2019-13648, 2019-14284, 2019-14814, 2019-14821, 2019-14835, 2019-14895, 2019-14896, 2019-14901, 2019-15098, 2019-15117, 2019-15118, 2019-15211, 2019-15212, 2019-15213, 2019-15215, 2019-15217, 2019-15218, 2019-15219, 2019-15220, 2019-15291, 2019-15505, 2019-15666, 2019-15807, 2019-15926, 2019-16232, 2019-16233, 2019-16413, 2019-17052, 2019-17053, 2019-17054, 2019-17055, 2019-17056, 2019-17075, 2019-17133, 2019-17666, 2019-18683, 2019-18806, 2019-19052, 2019-19054, 2019-19056, 2019-19057, 2019-19060, 2019-19061, 2019-19062, 2019-19063, 2019-19066, 2019-19073, 2019-19074, 2019-19227, 2019-19318, 2019-19332, 2019-19447, 2019-19448, 2019-19530, 2019-19531, 2019-19533, 2019-19534, 2019-19536, 2019-19813, 2019-19947, 2019-19965, 2019-19966, 2019-20096, 2019-2054, 2019-20810, 2019-20812, 2019-25045, 2019-3846, 2019-3882, 2019-8912, 2019-9506

**2020** (59): 2020-0255, 2020-0404, 2020-0431, 2020-0444, 2020-10711, 2020-10720, 2020-10732, 2020-10773, 2020-10942, 2020-11494, 2020-11565, 2020-11608, 2020-11609, 2020-11668, 2020-12352, 2020-12652, 2020-12654, 2020-12770, 2020-12771, 2020-12826, 2020-13143, 2020-13974, 2020-14314, 2020-14331, 2020-14351, 2020-14390, 2020-14416, 2020-15393, 2020-15436, 2020-16166, 2020-25211, 2020-25212, 2020-25284, 2020-25285, 2020-25643, 2020-25668, 2020-25669, 2020-25671, 2020-25673, 2020-26088, 2020-26139, 2020-26147, 2020-27066, 2020-27068, 2020-27675, 2020-27815, 2020-27825, 2020-28915, 2020-28974, 2020-29371, 2020-29661, 2020-35508, 2020-35519, 2020-36158, 2020-36312, 2020-36557, 2020-36694, 2020-8694, 2020-9383

**2021** (50): 2021-0512, 2021-0605, 2021-0695, 2021-21781, 2021-23133, 2021-26930, 2021-27363, 2021-27365, 2021-28660, 2021-28964, 2021-28972, 2021-30002, 2021-3178, 2021-31916, 2021-32399, 2021-33034, 2021-34693, 2021-3483, 2021-3564, 2021-3573, 2021-3612, 2021-3659, 2021-3715, 2021-39634, 2021-39657, 2021-39715, 2021-46905, 2021-46939, 2021-46946, 2021-47117, 2021-47118, 2021-47121, 2021-47122, 2021-47145, 2021-47146, 2021-47149, 2021-47153, 2021-47168, 2021-47169, 2021-47171, 2021-47173, 2021-47235, 2021-47236, 2021-47245, 2021-47249, 2021-47250, 2021-47260, 2021-47269, 2021-47276, 2021-47284

**2022** (2): 2022-0850, 2022-20421

**2023** (1): 2023-3106
