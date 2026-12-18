# InEar-Peace

An Android app that controls **how much of the world you hear** through your
Bose QuietComfort Ultra Earbuds (2nd gen, "edith"): a 10-step ambient /
transparency level, "off" back to your music, optional device EQ and two
Quick Settings tiles.

> The app's working name is **Klangraum Süd** (package `de.klangraum.sued`,
> launcher label "Klangraum Süd"). InEar-Peace is the project name used here.

## What it does

- **Ambient level 1–10** — sets the earbuds' awareness mode and CNC/ambient
  level (1 = almost max ANC, 10 = max ambient). Big level display, slider,
  ±1 buttons, and "Aus" (restore your previous state).
- **Device EQ** (3-band: bass/mid/treble) — only after explicit in-app consent.
  Honest labelling: it is *not proven* that the device EQ affects the ambient
  path; it can change your music playback.
- **Two Quick Settings tiles** — "Umgebung" (level dialog) and "0/10 · Aus".
- **Redacted diagnostics export** and a built-in **simulator** (never default,
  only via a conscious toggle — it never touches the real device).

## Requirements

- Android 12+ (minSdk 31, target/compile SDK 35)
- One runtime permission: `BLUETOOTH_CONNECT`. **No INTERNET, no RECORD_AUDIO**,
  no root, no hidden APIs; the media volume is never touched.
- Bose QuietComfort Ultra Earbuds 2nd gen (BMAP product id `0x4062`), already
  paired/bonded. The identity gate (`[0.1]` version, `[1.2]` product name,
  `[0.3]` product id) is checked before any write.

## Build

```bash
./gradlew :app:assembleRelease     # -> app/build/outputs/apk/release/app-release.apk
./gradlew :app:testDebugUnitTest   # JVM: core trace (K01–K12), transport (L01–L12), sim, diag
ANDROID_SERIAL=<emulator> ./gradlew :app:connectedDebugAndroidTest   # instrumented U01–U24
```

See [BUILD.md](BUILD.md) for the reference environment (JDK 17, Gradle 8.11.1,
AGP 8.9.2, Kotlin/Compose 2.1.20, SDK 35) and APK verification steps.

## Protocol / docs

The app talks BMAP over BLE/GATT (no RFCOMM). All protocol facts are evidenced
in `docs/research/` and `docs/LIVE.md`; the controller's 78-line trace oracle
is pinned in `docs/trace.txt` (`acceptance/trace-expected.txt`).

Firmware note: the reference firmware (8.x) exposes the live register
`[31.10]` (AudioModesSettingsConfig). Firmware 4.9.30 rejects it with
`FuncNotSupp`; the adapter then uses an editable mode-config slot
(`SETGET [31.6]` + `START [31.3]`, named "Klangraum") — see
`docs/DEBUG-SESSION-2026-12-18.md`.

Docs: [RECHERCHE.md](RECHERCHE.md) (research answers),
[TEST-REPORT.md](TEST-REPORT.md), [ERROR-MATRIX.md](ERROR-MATRIX.md),
[GERÄTETEST.md](GERÄTETEST.md) (real-device test procedure).
