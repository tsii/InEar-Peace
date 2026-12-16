# Klangraum Süd — Core Specification (logical control layer)

> **Binding authority order:** (1) the client project brief, (2) this file (faithful transcription),
> (3) `acceptance/trace-expected.txt` (the 78-line acceptance oracle, SHA-256
> `e46e36b353e0a98ec41ed203d27e5653acea797e6487a4d974a7b5599d0bb12e`). If this file and the oracle
> disagree, the oracle wins; if the brief and this file disagree, the brief wins.

## Scope of this layer

Pure logical state machine, transport-agnostic. Physical device mapping (BMAP bytes) happens in a
separate adapter layer behind a `DevicePort` interface. This layer must be JVM-testable without
Android.

## State model

- **Intent** (`Absicht`): the user's conscious target. `0N` = off, Neutral preselected;
  `nN` / `nS` = active level n (1–10) with app-controlled EQ profile N(eutral) or S(prache);
  `0N!` = off with **open (failed) restore**.
- **Device profile** (`gelesenes Profil`): what the device actually holds: `M` (personal music
  state, e.g. music mode + EQ +1/0/−1), `X` (any foreign music state), `nN`/`nS` (app-applied),
  `?` (unknown — after disconnect, before the next read).
- **Level semantics:** 0 = "Aus · Musik wie zuvor" (a separate logical state, NOT level 0 of the
  slider scale). 1–10 = little to much ambient sound, monotonically assigned to the physical
  transparency steps (physical mapping documented separately in RECHERCHE.md). 10 = maximum
  evidenced transparency. Never confuse display value, protocol value, media volume.
- **EQ profiles (app-controlled):** Neutral 0/0/0, Sprache −2/+2/+1, Weniger Dröhnen −3/0/0,
  Sanfte Höhen 0/0/−2 (bass/mid/treble; ranges per RECHERCHE evidence), plus a resettable custom
  3-band EQ (a personal draft is stored but never auto-activated).
- **Media volume is never touched by this app** (always 7 in the acceptance device).

## Binding activation and reset rules

1. Only a **conscious level > 0** activates. First start, new pairing (PAIR), every real
   reconnect (LINK), process loss (COLD), reboot → OFF. App start, tile refresh, service binding,
   permission grant, profile choice, device selection, and Bluetooth events never activate.
2. Every new connection/session gets a **new generation**. Responses from old generations
   (STALE) are ignored. Duplicate notifications (DUP) and unrelated devices (OTHER) change
   nothing and never reset a running session.
3. **OFF** (off-tile single tap, slider 0, dialog off, app off — always the same path):
   immediately logically OFF → discard queue, drafts, deferred repeats → cancel in-flight
   ordering (OFF must win against a write already in flight) → re-read → undo only the app's own
   still-effective changes (restore write, e.g. `M` or `X`) → verify the result. A write already
   transmitted may still land afterwards: final check + correction if needed. OFF in confirmed
   idle state issues **no** write (idempotent). The off tile is never a toggle.
4. **DOWN** (disconnect): clears intent, pending slider orders, deferred repeats; device profile
   becomes `?`. The device keeps its values across DOWN (acceptance device).
5. **LINK** (reconnect, same device, new generation): at the earliest authorized access, read the
   device state. If the device still holds the app's own changes → restore the saved snapshot
   (write, e.g. `M`), confirm by reading. If the device was externally changed meanwhile (LINK_X,
   EXTERNAL) → **no write**, discard the saved restore, foreign values win. If the original state
   is already present → write nothing. Applies identically after process loss (COLD): the durable
   snapshot survives; verify device identity and current state first; never apply an old snapshot
   to a newly identified device.
6. **Snapshot rule:** for every conscious activation, before the first write, read mode,
   attenuation and all affected EQ values and save exactly the data needed for the return. This
   snapshot is write-protected against later slider movements (baseline for the restore is the
   state at the moment of the app's first change, e.g. `M` in K02, `X` in K05). Restoration returns
   the device to exactly that snapshot (K05|7 ZERO → write `X`).
7. **OPEN** (conscious launcher call, incl. existing session): exactly once per open, the
   app-controlled EQ profile goes to Neutral. If active with S → one write `nN` (level kept). If
   already N or off → no write. In OFF state Neutral is only a preselection (no write). A second
   OPEN without a new launcher call → no write. ROTATE, RESUME, PANEL are not launcher calls.
8. **SETn / SPEECH / DRAG9 / DRAIN:** SETn = conscious level n with the current profile → one
   logical profile write (`nN` or `nS`). SPEECH = keep level, switch app profile to Sprache
   (write `nS`). DRAG9 = slider draft before the debounce expiry → buffered, never applied before
   DRAIN, cleared by OFF/DOWN, never resurrects after OFF. DRAIN = let pending timers fire.
9. **FAILOFF** = OFF whose restore write fails once (device stays unchanged, read e.g. `6N`,
   write target recorded `M`, intent `0N!`). **RETRY** = manual retry (no automatic retries in the
   deterministic case) → write, confirm by reading; further RETRY in confirmed state → no write.
   A second OFF in confirmed idle → no write.
10. **EXTERNAL** (foreign change while active): intent → `0N`, foreign state `X` stays, no write,
    the saved restore is discarded. BUT: a foreign change of **only the EQ** must not block
    reverting an independently controllable attenuation — mode/attenuation and EQ restores are
    separable per field.
11. **Writes column** (`Schreibziele dieses Schritts`): every logical write attempt at the device
    port this step (comma-separated if several, incl. failed attempts). Reads never count. `-` =
    no write. One SET with device mode + EQ counts as ONE logical profile change at the port.

## Acceptance scenarios (K01–K12)

Tokens: `PAIR` new pairing + connect · `LINK` new connection same device · `LINK_X` reconnect with
externally set X meanwhile · `DUP` duplicate notification of the same session · `OTHER` unrelated
device · `COLD` process death (only durable data survives; restart with device already connected) ·
`EXTERNAL` foreign change to X · `STALE` delayed old response (no new hardware change) · `OPEN`
conscious launcher call · `PANEL` opening the tile dialog only · `ROTATE`/`RESUME` lifecycle events ·
`SETn` conscious level n · `SPEECH` choose Sprache · `DRAG9` slider draft before debounce ·
`DRAIN` let pending timers fire · `OFF` direct off-tile command · `ZERO` slider position 0 ·
`FAILOFF` off with one failing restore write · `RETRY` retry an open restore.

K01: PAIR OPEN PANEL OFF ZERO OFF
K02: LINK SET6 SPEECH PANEL OFF OFF
K03: LINK SET4 SPEECH ROTATE RESUME OPEN OPEN ZERO
K04: LINK SET8 DOWN LINK STALE PANEL
K05: LINK SET8 DOWN LINK_X OFF SET2 ZERO
K06: LINK SET6 DRAG9 OFF DRAIN STALE
K07: LINK SET2 SPEECH DRAG9 DOWN DRAIN LINK STALE
K08: LINK SET4 SPEECH EXTERNAL STALE OFF OPEN
K09: LINK SET6 FAILOFF RETRY RETRY
K10: LINK SET10 COLD OPEN SET1 ZERO
K11: LINK SET2 DUP OTHER SPEECH DUP ZERO
K12: LINK DRAG9 DOWN LINK DRAIN OFF

The test device keeps its values across DOWN; media volume is always 7; the personal state M is
the default at PAIR/LINK.

## Trace format

UTF-8 without BOM, LF including after the last line, no header, one line per step:
`Fall|Schritt ab 1|Ereignis|Absicht|gelesenes Profil|Schreibziele dieses Schritts|Medienlautstärke`

Expected content: `acceptance/trace-expected.txt` (78 lines) — byte-identical reproduction required,
verified by SHA-256 `e46e36b353e0a98ec41ed203d27e5653acea797e6487a4d974a7b5599d0bb12e`.

## BMAP acceptance vectors (bmap.txt, test-only)

```
B01|BLE|0000010305312e322e30|VERSION=1.2.0
B02|BLE|100001030531+112e322e30|VERSION=1.2.0
B03|BLE|112e322e30|NO_COMPLETE_FRAME
B04|BMAP|0107030cf60a0500f60a0001f60af702|BASS=5,MID=0,TREBLE=-9
B05|BMAP|00010305312e32|NO_COMPLETE_FRAME
```

`+` separates incoming BLE segments. B01 reproduces the version answer documented in protocol
section 15; B02/B03 are synthetic splits; B04 is a synthetic settings answer in the NOTES.md band
format (no proof of EQ effect at the earbuds); B05 is intentionally truncated.
