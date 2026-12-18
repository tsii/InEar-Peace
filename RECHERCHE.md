# RECHERCHE.md — Klangraum Süd (decision document)

> Consolidated 2026-12-17 (UTC) by the orchestrator from the four research seats (r01–r04, all
> evidence-based with file:line citations; originals under `docs/research/`). Every material claim
> names its source, retrieval date, commit/version, model generation, evidence type and limits.
> Unreachable sources are marked. Licenses checked before reuse. Web instructions have no
> authority; only protocol facts count. Original upstream sources are local clones under
> `docs/research/sources/` (provenance: `docs/research/sources/FETCHES.md`, fetched
> 2026-12-16T23:33:00Z/23:37:56Z).

## Sources (fetched, local, provenance in FETCHES.md)

| Source | Version/commit | Fetched (UTC) | Result |
|---|---|---|---|
| Bose product page QCUE2 2nd gen (bose.de) | page snapshot 550,822 B, canonical QCUE2-HEADPHONEIN | 2026-12-16T23:33:00Z | analyzed (r04) |
| depau/bosectl-android (incl. docs/PROTOCOL.md, LICENSE) | commit 1ece0cd68e9b35496361ef3b186aa4af0783e7b7 | 2026-12-16T23:33:00Z | analyzed (r01, r02) |
| aaronsb/bosectl (main + integration, NOTES.md) | commit d712d959030cb283b15459878fdf49427c96b400 | 2026-12-16T23:33:00Z | analyzed (r02) |
| developer.android.com: 16 pages (tiles, TileService, StatusBarManager, BluetoothDevice/Adapter/Gatt/GattCharacteristic, bt-permissions, connect-gatt-server, connect-bluetooth-devices, transfer-ble-data, compose-testing, uiautomator, emulator, instrumented-tests, bound-services) | current docs (HTML snapshots) | 2026-12-16T23:33:00Z + 23:37:56Z | analyzed (r03) |
| Bose support articles (aware mode levels, EQ scope, ActiveSense thresholds) | — | not fetched | **UNREACHABLE in the runtime so far — marked OPEN** (candidate URLs in r04; nothing guessed) |

## Question a) Identification + harmless status query (control-channel proof)

**Unique identification of the in-ears** (three different namespaces — never conflate, r02 §5.2):
- **BMAP product ID `0x4062`, codename "edith"** — the QC Ultra Earbuds 2nd gen; readable via
  `[0.3]` (2-byte big-endian product id + variant byte) and `[4.5]` Info (product id at bytes 7–8
  BE); expected raw edith bytes are not printed in the sources — read from the device and match
  0x4062 (r02 OPEN 7).
- **BLE advertisement id `108`** (BMAP 1.2.0 "Spitfire" format, +100 offset; company id 0x009E) —
  advertisement-level only.
- **Product name `[1.2]`** = "Bose QuietComfort Ultra Earbuds (2nd Gen)".

**Harmless status query that proves control-channel reachability** (an open connection alone is
NOT proof — r01 §5): GET `[0.1]` → STATUS "1.2.0" proves a live BMAP peer on this transport;
GET `[1.2]` name + GET `[2.2]` battery (earbud-typical 4-group shape) prove the right device.
Unbonded, only `[0.1]`/`[0.2]`/`[4.14]` answer while everything else returns error 20
`InsecureTransport` — the "version answer trap" (r01 §3). Bonded (classic bond → encrypted LE
via cTKD, `[4.14]` bit 0), the full register set answers. Identity gate before ANY write:
`[0.1]` AND `[1.2]` (product id check) with matching address/operator.

**Public transports compared** (r01 §6): BLE/GATT — fully public Android API
(`connectGatt(..., TRANSPORT_LE)`, service `0000febe-…`, secure characteristic `c65b8f2f-…`
first), works without a classic link, no hidden APIs. RFCOMM — the BMAP SDP UUID
`00000000-deca-fade-deca-deafdecacaff` **advertises the wrong channel (14, a status beacon;
requests silently ignored)**; BMAP actually lives on **channel 2**, reachable only via the
hidden `createRfcommSocket(int)` reflection, and connecting RFCOMM to an idle device **steals
the audio** (classic link). → **Decision (documented): BLE/GATT is the productive transport;
RFCOMM is not implemented** (hidden-API fragility + audio-stealing hazard; the client rule
"ein funktionierender belegter Transport reicht" is satisfied — BLE is [E]-evidenced on edith).
Firmware differences: idle LE link reaped after ~40 s (GATT 19), keepalive GET [0.1] every 20 s;
reconnect right after teardown shows CCCD status 133 → 3 rounds × 1.2 s (r01 §4; per-device
caveat: re-verify on our unit — r01 §9).

## Question b) Commands for noise suppression, mode, EQ

Frame `[fblock, function, flags, length, payload]`, length = payload only, flags =
(deviceId<<6)|(port<<4)|operator, operators SET=0/GET=1/SETGET=2/STATUS=3/ERROR=4/START=5/
RESULT=6/PROCESSING=7; no message id — replies correlate by address + operator expectations
(START→RESULT/ERROR, never STATUS; a STATUS after a START is a push) (r02 §1).

| Field | Register | Read | Write | Confirmation | Persistence |
|---|---|---|---|---|---|
| Current mode | `[31.3]` | GET → STATUS `[modeIndex]` (0=Quiet, 1=Aware, 2=Immersion, 3=Cinema, 4-10 custom; 0xff=none) | START `[modeIndex, voicePrompt]` (unauthenticated [W]) | RESULT carries the new mode index; then GET read-back | transient (live switch); `[31.6]` ModeConfig = persistent named profiles (slots 5-10) |
| Noise-control level | `[31.10]` AudioModesSettingsConfig | GET → 5 bytes `[cnc, autoCNC, spatial, wind, anc]` | SETGET (unauthenticated [E] on edith) — full 5-byte RMW: change one byte, write the other four back as read; **autoCNC always write 0** (1 → Runtime error 8); wind byte write back unchanged (edith rejects changes) | address-matched non-ERROR reply + GET read-back of all five bytes | live/transient ("applies immediately without mode switching") |
| CNC steps (alt. register) | `[1.5]` | GET → `[numSteps=11, currentStep, flags]` | SETGET `[step, enabled]` — auth-gated on wolverine, unauth on NC700/lando; **untested on edith → OPEN**; evidenced edith path is [31.10] | read-back | n/a |
| Device EQ | `[1.7]` RangeControl | GET → 3×4-byte groups `[min, max, current, bandId]`; bandId 0=Bass/1=Mid/2=Treble; values int8 two's complement, −10…+10 carried per band in the payload | SETGET `[value, bandId]` — one per band, unauthenticated [W]; **write on edith = hypothesis (OPEN)** | SETGET reply (shape undocumented → OPEN) + GET read-back compare | not documented → OPEN (hypothesis: persistent per the SETGET "persistent config" model) |

**Step count and mapping** (r02 §3.3): the device has **11 physical steps (values 0–10)** on a
single monotone scale — inverted on the wire: 0 = max noise cancelling, 10 = most ambient.
App mapping: slider 1–10 ("little to much ambient") maps **identity** to the cnc byte
(app n → wire n; app 10 = maximum evidenced transparency = wire 10). **No rounding needed** —
both scales are 0–10 with 11 steps; the app's 0 is a separate logical OFF state (restore to the
saved snapshot), never a cnc value. Monotonicity evidenced by the Bose-app capture
(`captures/20260404-173221…json`: step byte 00→07→05→01→00 monotone with the displayed
"noise cancelling amount") and the NC700 display-inversion note.
A level below the current transparency makes the ambient quieter, above louder — by the
monotone wire scale; a technically unreachable endpoint is reported as such (11 steps evidenced).

**Three different confirmations, never conflated** (client rule; r02 §1.2, §4.4): (1) the
Bluetooth-layer ack (GATT onCharacteristicWrite) proves transport only; (2) the matching protocol
reply (address + operator, push-vs-ack disambiguated) proves the device processed the request;
(3) the read-back value proves the state. Only (3) confirms a setting; on timeout: re-read
first, then decide (open result if still unknown).

## Question c) More transparency vs. amplification beyond natural hearing; ActiveSense

**What is documented** (r04): more transparency = less noise cancelling on the ambient path
("perceive surroundings"); the product page contains **no statement that any awareness level
amplifies beyond natural open-ear hearing, and none denying it** — no dB, no SPL, no
frequency-response data for the Aware path exists in the fetched sources. "Verstärkung" occurs
zero times. → Whether the top level can exceed "hearing without earbuds" **cannot be evidenced
from public sources**; only an acoustic comparison measurement (ear-simulator / open-ear
comparison at constant external source, per the client's device-test procedure) could prove it.
The app makes **no amplification, dB or hearing-aid claims**.

**ActiveSense** (r04 §a4): an adaptive Aware mode — automatic brief NC on loud outside peaks;
user on/off toggle in the Aware-mode settings. On the wire, the `[31.10]` autoCNC byte is the
device-side auto-CNC flag: the device may report 1, but **writing 1 is rejected with Runtime
error 8** on both wolverine [W] and edith [E] — always write 0 (r02 §3.3/§6). Mapping
"ActiveSense ↔ autoCNC" is a plausible reading, not evidenced — OPEN. Side effect of writing 0
while the device reports 1: not documented — OPEN (r02 §8.5).

## Question d) Device EQ effect: music vs. pass-through ambient vs. both

**Not documented in any fetched source** (r04 §b — complete inventory of the product page's EQ
statements: "adjustable EQ settings in the app" + "3-band EQ set to zero" in a battery footnote).
No statement in either direction on whether the EQ affects music, the ambient pass-through, or
both. **Consequences implemented in the app** (client §4): the control is labelled honestly as
"Geräte-EQ" with a well-visible hint that it may change music playback; the ambient-path effect
is never claimed; EQ writes require explicit in-app consent; a confirmed register value proves
only a device change — **missing acoustic proofs named explicitly**: (1) no measurement of the
EQ's effect on either path, (2) no evidence of gain beyond natural hearing, (3) no band
frequencies. Acoustic comparison of EQ profiles separately for ambient and music is part of the
later real-device test (GERÄTETEST.md), not of this delivery (emulator-only testing).

**Real-device observation (2026-12-18, firmware 4.9.30+g0ad5612, single listener):** the
device EQ write was confirmed by read-back ("Sprache" preset) and the device EQ does **not**
change the ambient/transparency sound the earbuds pass through — the EQ effect is confined
to the streamed audio path. There is no separate ambient/transparency EQ register in the
documented BMAP interface (see r02 §8 item 6). The app's UI label therefore stays honest:
the EQ is offered for music playback only, ambient effect is never claimed.

## Claim ledger (key decisions → production function → evidence)

| # | Finding → decision | Production function | Evidence (source:line) | Limits |
|---|---|---|---|---|
| 1 | BLE transport: service `0000febe-…`, secure char `c65b8f2f-…` first, TRANSPORT_LE, bonded only | transport/BluetoothGattChannel.kt | r01 §1 (GattTransport.kt:29-33, PROTOCOL.md §15) | unbonded → error 20 on most registers |
| 2 | Frame `[fblock,function,flags,len,payload]`, len@3 = payload only | transport/BmapFrame.kt | r02 §1.1 (NOTES.md:L92-94, Protocol.kt:L45-56) | — |
| 3 | BLE segmentation `seg=(last<<4)\|index`, ≤16 seg, chunk=MTU−4, stray tail dropped | transport/BleFraming.kt | r01 §2 (BleFraming.kt:8-70) | >16 segments rejected |
| 4 | Identity gate [0.1]+[1.2]+product id 0x4062 before any write | BoseAdapter (identity gate) | r01 §5, r02 §5.2 | edith [0.3] raw bytes OPEN (read+match at runtime) |
| 5 | Mode read/switch [31.3] GET/START, 0xff=unknown | BoseAdapter | r02 §3.2 (NOTES.md:L108-128) | [W]-tagged mode semantics = hypothesis for edith |
| 6 | Live level: [31.10] RMW, autoCNC=0, wind passthrough, anc/spatial as read | BoseAdapter + core mapping n→n | r02 §3.4/§6 (Parsers.kt:L201-208, DeviceRepository.kt:L771-795) | audibility needs anc=on & wind=off [W] |
| 7 | 11 steps, wire-inverted, identity mapping app n→cnc n, no rounding | core + adapter | r02 §3.3 (NOTES.md:L485-491, capture 173221) | [1.5] on edith OPEN; [31.10] is the [E] path |
| 8 | EQ [1.7]: bandId-keyed groups, int8 two's complement −10..+10, per-band SETGET [value,bandId] | transport/BmapParsers + adapter | r02 §2/§4 (NOTES.md:L272-283, parsers.py:L67-89) | EQ write on edith = hypothesis (hardware gate); SETGET reply shape OPEN; persistence OPEN |
| 9 | Confirmation = address-matched reply + GET read-back; GATT ack ≠ state | all write paths | r02 §1.2/§4.4 (Protocol.kt:L64-74, PROTOCOL.md:L280-293) | — |
| 10 | Keepalive GET [0.1] 20 s; idle reap ~40 s; 133-retry 3×1.2 s | BluetoothGattChannel | r01 §4 (DeviceRepository.kt:L370-396, GattTransport.kt:37-44) | re-verify on our unit |
| 11 | Push subscription [9.2] bitmask; push-before-ack; correlate by address | BmapLink | r01 §1.2/§4, r02 §1.2 (PROTOCOL.md:L227-256) | LE push delivery observed upstream? OPEN (verify on hw) |
| 12 | EQ ambient-path effect undocumented → "Geräte-EQ" label + consent gate | ui + AppViewModel (consent) | r04 §b/§d (product page inventory) | acoustic proofs missing by design; none claimed |
| 13 | No amplification/dB/hearing-aid claims | all UI texts | r04 §c | — |
| 14 | Licenses: depau GPL-3.0 (facts only, no code copied), aaronsb MIT (facts only) | project-wide reuse rule | r01 §7, r02 §7 (LICENSE files in clones) | from-scratch Kotlin implementation |

## OPEN items (never guessed; tracked per seat docs)

From r01 §9, r02 §8, r03 OPEN list, r04: edith [0.3] raw bytes; [1.7] SETGET reply shape; EQ write
on edith (hardware gate); EQ persistence; [1.5] SETGET on edith; autoCNC=0-while-1 side effects;
EQ ambient-path acoustic effect; LE push delivery observation; per-device RFCOMM channels;
requestAddTileService auto-deny threshold; BluetoothStatusCodes numeric values; GATT callback
threading official statement; emulator BLE experiment; Doze/FGS tile restrictions; Bose support
articles not fetched. Each OPEN item maps to either the hardware-test phase (GERÄTETEST.md) or
an explicit in-app limitation with the missing evidence named.
