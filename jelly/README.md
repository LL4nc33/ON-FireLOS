# ON-Jelly

The web browser of [ON-FireLOS](../README.md), a
LineageOS 16 (Android 9) ROM for the Amazon Fire HD 10 (2017, "suez").

It started as LineageOS Jelly (branch `lineage-16.0`) and is reworked for the
ROM. Its main additions:

- tabs, site settings, reader mode and web apps (PWAs) in their own windows
- passkeys (WebAuthn) without Google, stored on the device and protected by a
  passphrase and the device's TEE
- a control service so the ROM's assistant can operate the browser
- the ROM's design; its own texts in 79 languages (English, German and 77 more)

> **Passkeys are experimental.** The passkey store has not been audited for
> security by anyone independent. It runs on Android 9, which gets no
> security updates any more. If you use it, keep a second way to sign in for
> every account that matters (a password with a second factor, recovery
> codes or a passkey on another device).
>
> The keys are encrypted on the tablet with your passphrase (at least 12
> characters; only digits need 16). Every attempt to derive the key also has
> to go through the tablet's secure hardware (the TEE). After 5 wrong
> attempts the store locks for 30s, and each further one doubles that, up
> to 1 hour. A copy of the file is useless without the tablet.
> The tablet's boot chain is unlocked, so the hardware step cannot be fully
> relied on. A long passphrase is the real protection.
>
> The code has host tests that run without a device: encoding, the relying
> party checks, the passphrase rules and the lockout, the vault, the TEE step's
> RSA chain (the keystore part needs the device) and the authenticator (see *Tests*).

Up to ROM 1.30 this code was a single patch in this repository. Now it is here
as source. The first commit in this folder is LineageOS' Jelly as published
(`6448157`), so everything after it is what ON-FireLOS changed. The browser
can be updated through the ROM's updater without flashing a new ROM.

## Building

Jelly builds inside the ROM's source tree (LineageOS 16), where it takes the
place of LineageOS' own `packages/apps/Jelly`:

```sh
scripts/fetch-androidx-webkit.sh          # once, into jelly/app/libs
scripts/jelly-into-tree.sh /root/los16    # after every change
cd /root/los16 && source build/envsetup.sh && breakfast suez && mka Jelly
```

`fetch-androidx-webkit.sh` gets androidx.webkit 1.10.0 (Apache 2.0) and checks
it against its SHA-256. The tree's own copy is too old for document start
scripts, profiles and force dark.

## Versions

The version code is the time of the last commit that changed this folder, in
UTC to the minute, `yyMMddHHmm` minus 2000000000 (for example `612111530` for
2026-12-11 15:30). `jelly-into-tree.sh` writes that time into the tree as
`version.txt`. The code therefore rises with every change to the browser and
only then, whether Jelly arrives with a ROM or as an app update. Android keeps whichever copy is newer:
an update installed through the updater survives a ROM with an older Jelly,
and a ROM with a newer Jelly replaces it.

An update installs over the ROM's copy only if it is signed with the same key
as the ROM. Builds signed with any other key are refused by Android.

## Tests

The passkey code has host tests that run without a device:
`app/src/test/java/org/lineageos/jelly/passkeys/`, runner
`scripts/jelly-passkey-tests.sh`.

## License

Apache License 2.0 ([LICENSE](../LICENSE)), as LineageOS Jelly. `app/src/main/res/raw/public_suffix_list.dat`
is the Public Suffix List (Mozilla Public License 2.0);
`readability.js` and `readability_readerable.js` are Mozilla Readability
(Apache 2.0). The ad and tracker blocklist is downloaded at runtime from
StevenBlack/hosts (MIT) and not part of this repository.
