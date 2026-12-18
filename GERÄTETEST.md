# GERÄTETEST.md — Klangraum Süd: procedure for the later real-device test (≤ 4 h)

> Scope: verification (and, if necessary, correction) of the live path on the REAL Bose
> QuietComfort Ultra Earbuds (2nd gen, "edith", BMAP product id 0x4062) after delivery.
> The live code is fully implemented and test-transport-verified in the delivered APK
> (L01–L12 green, LIVE.md documents the byte-level path); what is OPEN is exactly the
> on-hardware confirmation list below. No rebuild is needed for the test — install the
> delivered `Klangraum-Sued.apk` as-is (see 1.).

## 0. Prerequisites and documentation duty

- Record: phone model, Android version, app version (from diagnostics export), earbud
  firmware (read-only GET [0.5] via "Verbindung prüfen" — shown in diagnostics), date/UTC.
- Earbuds must ALREADY be system-paired (bonded) with the phone; the app never pairs.
- Grant BLUETOOTH_CONNECT when prompted at the conscious "Meine Bose verbinden" action.
- Safety rule for the whole session: first reads only; every change small and reversible;
  the app restores the saved baseline on OFF — verify by read-back each time.
- If the acoustic comparison below is performed: constant external speech source at a
  comfortable level, music PAUSED, attenuation unchanged, ActiveSense setting constant,
  same seat and room; subjective impressions are recorded separately from measurements.

## 1. Install and first start (10 min)

1. Install the delivered APK (no developer options, no extra packages, no Bose account
   needed): `adb install Klangraum-Sued.apk` or via file manager.
2. First start in REAL device mode: the app must start with the special function OFF
   (fresh install never starts in the simulator).
3. Primary entry "Meine Bose verbinden" → permission → conscious selection → real
   connection. Expected evidence in the app: connection state CONNECTED with visible
   capabilities, identity confirmed (product name "Bose QuietComfort Ultra Earbuds
   (2nd Gen)" — from the identity gate).
4. "Verbindung prüfen" (read-only diagnostic): record version, firmware, battery shape,
   capabilities. This closes OPEN items edith [0.3] raw bytes (must read 0x4062 BE),
   [1.5] numSteps (expect 0x0b = 11 steps), [1.7] readability.

## 2. Read-only baseline (10 min)

1. Read the starting profile BEFORE any write: mode ([31.3]), attenuation ([31.10] all five
   bytes), EQ ([1.7] all three bands incl. min/max). Cross-check against the Bose app's
   display (values must match; the app never writes during this step).
2. Export diagnostics (local, redacted) as the baseline record.

## 3. Live attenuation + mode (30 min, small reversible steps)

1. With explicit EQ consent NOT yet given: confirm NO EQ command is sent (diagnostics
   timeline shows only [31.3]/[31.10] traffic).
2. Set level 1 → verify: mode switches to Aware ([31.3] RESULT), cnc = 1 ([31.10] RMW with
   autoCNC=0, spatial/wind/anc written back unchanged — read-back shows all five bytes with
   only cnc changed). Acoustic check (subjective, noted as such): ambient slightly audible.
3. Step through 2, 5, 8, 10 → monotone ambient increase expected; 10 = maximum evidenced
   transparency. Record confirmation times per step.
4. Both endpoints: level 10 (max) and back to the personal state via OFF (slider 0):
   OFF must restore the EXACT baseline (mode + attenuation + EQ) — read-back all fields.
5. Mid-scale baseline case: set the personal state to a MID attenuation (e.g. cnc 4 in the
   Bose app), then app level 6, then OFF → the app must restore cnc 4, not 0.

## 4. Live EQ — gated (30 min)

Prerequisite: explicit EQ consent in the app. Then, per band, one small step at a time:
1. "Sprache" profile (−2/+2/+1): verify per-band [1.7] SETGET [value, bandId] writes
   (bass −2 = 0xfe, mid +2 = 0x02, treble +1 = 0x01) and read-back equals the target.
   Record whether a negative device answer (Runtime error 8 or ERROR frame) occurs —
   if so, the app must show it without invented confirmation and the EQ stays disabled
   with the missing evidence named (client rule).
2. Custom EQ + reset (applied custom EQ): same read-back discipline.
3. OFF: EQ must return to the baseline bands.
4. Persistence probe (documents OPEN item "EQ persistence"): set EQ to a non-baseline
   value via the app, then OFF (restores baseline), then set a non-baseline value again,
   power-cycle the earbuds, reconnect, read [1.7] — record whether the value survived.
5. Acoustic comparison (optional, only if the setup of section 0 is available): with
   music PAUSED and attenuation unchanged, compare the ambient impression with EQ
   baseline vs. EQ "Sprache". Record as subjective unless a measurement rig is used.
   Any claim about the ambient path requires acoustic measurement — a register value
   proves only a device change.
   **Result (2026-12-18, firmware 4.9.30+g0ad5612):** EQ write confirmed by read-back;
   listener reports the EQ does **not** change the ambient/transparency sound (stream
   path only). No ambient EQ register exists — the app keeps `eqAffectsAmbientKnown=false`.

## 5. Tiles, away-and-return, process loss (40 min)

1. Add BOTH tiles (API 33+ prompt via the help view; otherwise pencil/edit view).
2. Off-tile single tap from an active adjustment → immediate return to baseline; second
   tap → NO additional write (idempotent). Ambient tile → dialog on the unlocked device;
   set 7 + "Sprache" over the dialog, close, reopen: values retained; end via off-tile.
3. Away-and-return: active level 6, phone Bluetooth off / earbuds in case (real audio
   disconnect), reconnect: the app restores the personal state at the earliest authorized
   access WITHOUT reactivating the special function (the "no revival" rule). If the
   earbuds were meanwhile changed externally (e.g. via the Bose app: different mode/EQ),
   the foreign state WINS; the app writes nothing; the next OFF restores that foreign
   state (baseline swap only through a new conscious activation).
4. Process death: active level 6, `adb shell am kill de.klangraum.sued` (or force-stop
   distinction: document which one), reopen via launcher → special function OFF per spec;
   then tile interaction BEFORE MainActivity: the tile process cold-start must show the
   honest state and never activate.
5. Parallel change by the Bose app while the app has an active adjustment: the app must
   NOT fight (no repeated counter-writes); the takeover becomes visible.

## 6. Live-path specifics to confirm on hardware (OPEN items from RECHERCHE.md)

- ~40 s idle reap of the LE control link (GATT 19) and keepalive behavior (every 20 s).
- CCCD status 133 reconnect pattern (3 rounds × 1.2 s) right after a teardown.
- LE push delivery after [9.2] subscription (STATUS pushes before acks).
- [1.7] SETGET reply shape (the app confirms via GET read-back regardless).
- autoCNC=0-while-device-reports-1 side effect (ActiveSense interaction).
- RFCOMM channels are NOT used by this app (BLE/GATT only — decision documented in
  RECHERCHE.md a); do not test RFCOMM.

## 7. Result protocol

For each numbered step: expected vs. observed, confirmation times, diagnostics export
before/after, and (if a correction is needed) the exact symptom + redacted diagnostics.
Total time budget: 4 hours. Acoustic statements are separated from protocol facts;
no hearing-aid suitability statements are made.
