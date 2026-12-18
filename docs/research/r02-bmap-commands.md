# r02 — BMAP command protocol (aaronsb/bosectl) for Bose QC Ultra Earbuds 2nd gen ("edith")

Research seat r02, round 2. Scope: BMAP command semantics + product matrix. Transport
framing/UUIDs and Android platform APIs are covered by separate seats (r01, r03);
this document cites transport details only where they define the command layer.

## 0. Provenance

All sources were fetched by the orchestrator from public URLs and are local clones
(`docs/research/sources/FETCHES.md`, fetch time **2026-12-16T23:33:00Z**):

- `sources/bosectl-main/` — aaronsb/bosectl, branch `main`, commit `d712d959030cb283b15459878fdf49427c96b400`
- `sources/bosectl-integration/` — aaronsb/bosectl, branch `integration`, **same commit** `d712d95…`
  - `NOTES.md` is byte-identical in both clones (31,716 bytes each, verified `wc -c`):
    at this commit "main NOTES.md" and "integration NOTES.md" are the same document.
    Citations below use `NOTES.md` and are valid for both.
- `sources/bosectl-android/` — depau/bosectl-android, commit `1ece0cd68e9b35496361ef3b186aa4af0783e7b7`
  (`docs/PROTOCOL.md` + Kotlin sources; on-device verification against the physical edith
  earbuds, firmware 8.4.8, per PROTOCOL.md:L7-10). Used for command semantics and earbud
  verification, and only secondarily for transport cross-checks.

Evidence tags per claim:
- **[E]** verified on a physical in-ear QC Ultra Earbuds 2nd gen (edith)
- **[W]** verified on a physical over-ear QC Ultra Headphones 2 (wolverine) — for edith this is a **hypothesis**
- **[700]/[L1]** verified on NC700 / QC Earbuds 1st gen (other hardware)
- **[T]** reference-implementation source code (pybmap / depau Kotlin), no direct hardware claim
- **[D]** derived from the decompiled official Bose app (second-hand, no hardware test)

## 1. BMAP message structure and BLE mapping

### 1.1 Frame format

`[fblock_id, function_id, flags, payload_length, ...payload]` — 4-byte header + payload;
frame length = `4 + data[3]`. No checksum, no sequence number, no transaction ID.
NOTES.md:L92-94; pybmap `python/pybmap/protocol.py:L15-29` (`bmap_packet`), `:L31-49`
(`parse_response`); depau `bmap/.../Protocol.kt:L45-56` (`bmapPacket`, `parsePacket`).

Flags byte: `(device_id << 6) | (port_num << 4) | (operator & 0x0F)`
(NOTES.md:L93). All reference implementations send `device_id=0, port=0`, i.e. the flags
byte equals the operator (`protocol.py:L26`; Protocol.kt:L45). When parsing, only the
low nibble is read (`data[2] & 0x0F`, protocol.py:L38; Protocol.kt:L54).

Operators (NOTES.md:L94; pybmap `constants.py:L4-11`; Protocol.kt:L10-18):

| Op | Name | Direction | Meaning |
|----|-----------|-----------|---------|
| 0 | SET | client→device | write (cloud-ECDH auth required on most blocks) |
| 1 | GET | client→device | read (no auth) |
| 2 | SET_GET | client→device | write + read back (unauthenticated on Settings/AudioModes) |
| 3 | STATUS | device→client | state notification: reply to GET/SETGET, or unsolicited push |
| 4 | ERROR | device→client | error; payload byte 0 = error code |
| 5 | START | client→device | trigger an action |
| 6 | RESULT | device→client | action completed (ack for START) |
| 7 | PROCESSING | device→client | async operation in progress |

Error codes: 0 Unknown, 1 Length, 2 Chksum, 3 FblockNotSupp, 4 FuncNotSupp,
5 OpNotSupp(auth), 6 InvalidData, 7 DataUnavail, 8 Runtime, 9 Timeout, 10 InvalidState,
15 InvalidTransition, 20 InsecureTransport
(NOTES.md:L609-624; pybmap constants.py:L21-24; Protocol.kt:L20-26).
ERROR payload byte 0 carries the code (pybmap `connection.py:L186-198`; Protocol.kt:L47-52).

### 1.2 Request/response correlation

There is **no message ID**. A reply is correlated to its request **by address
(fblock, function) plus operator expectations**:

- pybmap `connection.py:L74-98` `_select_reply`: pick the frame from the requested
  address out of a buffer that may contain unrelated pushes; if frames arrived but none
  match the address, raise a desync error rather than mis-parse. `:L100-112` `_check_reply`:
  reply present, from the right address, not ERROR.
- depau `Protocol.kt:L64-74` `answersRequest`: the reply must carry the request's
  address, and a START is answered by RESULT/ERROR — never by STATUS (STATUS after a
  START is always the push, not the ack).
- depau PROTOCOL.md:L280-293 [E]: once notifications are subscribed ([9.2]), a write is
  answered by **both** a push and an ack, push first: `TX 1f0305020100` ([31.3] START
  mode 1) → `RX [31.3] op=3: 01` (push) → `RX [31.10] op=3: 0a01000001` (co-pushed
  settings) → `RX [31.3] op=6: 01` (RESULT ack). Correlating on "first frame after send"
  is wrong; correlate on address and operator.
- Multi-frame replies: a buffer may hold several back-to-back frames (GetAll drains);
  split by the length field (`parse_all_responses`, protocol.py:L51-77;
  `parseAllPackets`, Protocol.kt:L77-85). Trailing/truncated frames must not be
  reported as complete answers.

Device→client pushes require a subscription via NotificationByFblock `[9.2]`
SETGET `[bitmask][4-byte big-endian fblock bitset]`, bit index = fblock id;
without it the earbuds send nothing unsolicited [E] (PROTOCOL.md:L227-256:
`TX 0902 02 05 01 80000026` → echo `80000026`).

### 1.3 Mapping onto the BLE/GATT transport [E]

BMAP frames are transport-independent; over BLE the only addition is **one
segmentation byte in front of each ATT write/notification** (PROTOCOL.md:L613-620):

- Every chunk: `[seg] + chunk` with `seg = (lastIndex << 4) | index`; `0x00` = single
  unsegmented frame. Chunk payload = `MTU − 4` bytes; at most 16 segments.
  Reassembled buffer = one or more ordinary BMAP frames; frame length is still
  `data[3] + 4`. Same header on notifications; reassemble until `(seg >> 4) == (seg & 0x0F)`.
- Reference implementation: depau `bmap/.../BleFraming.kt:L8-14` (`BLE_MAX_SEGMENTS=16`,
  `bleChunkSize(mtu) = mtu − 4`), `:L20-38` (`segmentForBle`), `:L40-70` (`BleReassembler`
  — drops the buffer on an out-of-order segment index and resynchronizes only on
  index 0; rule for interleaved push/reply streams).
- GATT service/characteristics (r01 owns details): service `0000febe-0000-1000-8000-00805f9b34fb`,
  unsecure characteristic `d417c028-…`, secure `c65b8f2f-…` (PROTOCOL.md:L598-600). Unbonded,
  everything except a few identity registers answers error 20 `InsecureTransport`
  (PROTOCOL.md:L633-644); an encrypted LE link (classic bond via cTKD) unlocks the full
  register set (PROTOCOL.md:L662-672). Register set and parsers are identical over
  RFCOMM and BLE — one parser, `data[3]+4` framing (PROTOCOL.md:L588-592, L618-619).

## 2. B04 decode: `0107030cf60a0500f60a0001f60af702` → BASS=5, MID=0, TREBLE=−9

Synthetic Settings EQ STATUS frame; payload is the exact sample documented in
NOTES.md:L283 and used as a test vector in depau `bmap/src/test/.../ParsersTest.kt:L181-192`.

| Offset | Bytes | Field | Value | Meaning |
|---|---|---|---|---|
| 0 | `01` | fblock_id | 0x01 | Settings block |
| 1 | `07` | function_id | 0x07 | EQ / "RangeControl" (NOTES.md:L272, L472) |
| 2 | `03` | flags | dev=0, port=0, operator=3 | **STATUS**, device→client |
| 3 | `0c` | payload_length | 12 | 12 payload bytes follow |
| 4-7 | `f6 0a 05 00` | group 1 | min=−10, max=+10, current=+5, bandId=0 (Bass) |
| 8-11 | `f6 0a 00 01` | group 2 | min=−10, max=+10, current=0, bandId=1 (Mid) |
| 12-15 | `f6 0a f7 02` | group 3 | min=−10, max=+10, current=−9, bandId=2 (Treble) |

Encoding rules, each verified against two independent implementations:

1. **Group layout** — repeating 4-byte groups `[min, max, current, bandId]`
   (NOTES.md:L282-283; pybmap `devices/parsers.py:L67-89` `parse_eq`;
   depau `Parsers.kt:L40-55` `parseEq`).
2. **Band tag** — `bandId` byte at group offset 3: 0=Bass, 1=Mid, 2=Treble
   (NOTES.md:L280; parsers.py:L72). Bands are identified by this tag,
   **not** by group order — a decoder must key on `bandId` (client test L03 explicitly
   exercises a differing band order).
3. **Signed value representation** — each value byte is a **two's-complement signed
   int8**: `0xf6 = −10`, `0x0a = +10`, `0xf7 = −9`, `0xfc = −4`
   (`cur if cur < 128 else cur − 256`, parsers.py:L80; `payload[i].signed()`,
   Parsers.kt:L47-49; NOTES.md:L279 "−10 to +10 as signed byte (0xf6 to 0x0a)").
4. **Byte order** — all EQ fields are single bytes; no multi-byte field exists in the
   EQ payload (multi-byte BMAP fields elsewhere are big-endian, e.g. 16-bit masks in
   [9.2]/[1.9], PROTOCOL.md:L243-249, L73-115).
5. **Count/length fields** — **no band-count field**; count is implied by
   `payload_length / 4`; parsing stops on a partial group (`while i + 3 < payload.size`,
   Parsers.kt:L43; parsers.py:L75-76).
6. **Leading `01 07`** — fblock 1 (Settings), function 7 (EQ). No preamble.
7. **Operator `03` (STATUS)** — device→client state report; match to a pending `[1.7]`
   request by address, or treat as push if unsolicited after [9.2] subscription.
8. **Invalid ranges** — reject `current < min` or `current > max` per group (per-band
   min/max are protocol data, not constants; supports client L03 "ungültige Bereiche").

Result: BASS=+5, MID=0, TREBLE=−9, each band −10…+10 — confirmed.

## 3. AudioModes (block 31): current mode, awareness/ANC levels

### 3.1 Function map of block 31 [W] (NOTES.md:L129-147, L449-463; edith feature layout
shared with wolverine, NOTES.md:L24-33 + devices/qc_ultra2_earbuds.py:L1-10 [T])

| Address | Name | GET | SETGET | START |
|---|---|---|---|---|
| [31.0] | FblockInfo | "1.1.0" | | |
| [31.1] | GetAll | error 5 | | PROCESSING → full STATUS dump |
| [31.3] | CurrentMode | STATUS `[modeIndex]` | error 5 (auth) | **mode switch, unauth** |
| [31.4] | DefaultMode | | SETGET: timeout; SET: auth | |
| [31.6] | ModeConfig | (via [31.1]) | **works on custom slots 5-10**, unauth; presets → Runtime 8; SET → auth | STATUS dump |
| [31.8] | Favorites | | **SETGET works, unauth**; SET → auth | |
| [31.9] | Reset | | | accepts START (InvalidData with empty payload) |
| [31.10] | AudioModesSettingsConfig | STATUS 5 bytes | **live write, unauth** [E] | |

### 3.2 Current mode read/set

- **Read**: `GET [31.3]` → STATUS payload `[modeIndex]` [W] (NOTES.md:L666-668; depau
  `BmapConnection.kt:L38` `CURRENT_MODE = 31 to 3`). `0xff` = no mode active [E]
  (PROTOCOL.md:L222-224, buds in case) — treat as "unknown", never a slot index.
- **Switch**: `START [31.3]` payload `[modeIndex, voicePrompt]` (voicePrompt 0=silent);
  response **RESULT with the new mode index** [W] (NOTES.md:L108-115). Unauthenticated [W].
  depau accepts RESULT as success [T/E] (BmapConnection.kt:L151-155); some firmware acks
  with PROCESSING first (pybmap connection.py:L401-408).
- **Mode indices** [W] (NOTES.md:L117-128): 0=Quiet (full ANC), 1=Aware
  (transparency/passthrough), 2=Immersion (spatial), 3=Cinema, 4=Home (user-created),
  5-10 empty/custom slots. Presets 0-3 firmware-locked (Runtime error 8 on [31.6] SETGET,
  NOTES.md:L151-153); slots 5-10 writable.
- **Slot count**: 11 slots (indices 0-10) [E] — favorites `[31.8]` reports
  `[slotCount, maskHi, maskLo]` with `slotCount = 0x0b` (PROTOCOL.md:L164-176).

### 3.3 CNC / awareness level — registers, ranges, step count

Two registers expose the noise-control level:

**a) `[31.10] AudioModesSettingsConfig`** (live path, §3.4) — cnc byte 0-10.

**b) `[1.5] CNC`** (Settings block): GET → `[numSteps, currentStep, flags]` [W]
(NOTES.md:L485-491):

- `numSteps` = **11** (`0x0b`) on this device → **values 0..10, i.e. 11 physical steps**
  (NOTES.md:L487; capture `captures/20260404-173221_noise-cancelation-amount-a-slider.json`:
  `"1.5": "0b0003"` = 11 steps, step 0, flags 3).
- `currentStep`: 0 = most cancelling, 10 = most ambient (**inverted scale**).
- `flags`: bit0 = enabled; bit1 = !userEnableDisable (NOTES.md:L489).
- Write `SETGET [1.5] [step, enabled?1:0]` — **auth-gated on wolverine** (error 5,
  NOTES.md:L490-491), unauth on NC700 [700] and the standard path on QC Earbuds 1st
  gen (lando) [L1] (devices/qc_earbuds.py:L52-57: "No AudioSettingsConfig [31.10] —
  uses direct CNC [1.5] SETGET"). For edith, [1.5] SETGET is **OPEN/untested**; the
  evidenced edith path is [31.10] [E].

**Inversion & monotonic ordering** (single monotone physical scale,
0 = max noise cancelling, 10 = max ambient/transparency):

- NOTES.md:L226 [W]: "cnc: 0-10 (INVERTED: 0=max ANC, 10=most ambient)".
- pybmap `connection.py:L410-418` set_cnc docstring [T]: "Scale is inverted: 0 = maximum
  ANC …, 10 = most ambient pass-through."
- NC700 corroboration [700] (NOTES.md:L62-64): "step 0 is the most cancelling (the Bose
  app shows `|step − (steps − 1)|` as its 0-10 'noise cancelling' level)" — the official
  app's 0-10 slider is the same scale displayed inverted.
- depau app on edith [E/T] (`DeviceRepository.kt:L777-783`): `adjustCnc(delta)` on the
  *display* scale computes `cncLevel = (cncLevel − delta).coerceIn(0, 10)` — wire scale
  inverted, range clamped 0..10.
- Raw capture [W] (`captures/20260404-173221…json`): the Bose app's "noise cancelation
  amount" slider moved the [1.5] step byte monotonically: `00` → `07` → `05` → `01` →
  `00` — step decreases as "noise cancelling amount" increases; consistent with the
  `|step − 10|` display mapping (app 10→3→5→9→10).
- **App-level mapping consequence for Klangraum Süd [derived]**: the app's slider 1-10
  ("little to much ambient") maps **identity** to the wire cnc byte (app n → cnc n):
  app 10 = max transparency = wire 10; app 1 = little ambient = wire 1. Monotone,
  no rounding needed (both scales are 0-10 with 11 steps; the app's 0 is a separate
  logical OFF state, not a cnc value).
- **ActiveSense**: the autoCNC byte ([31.10] byte 1) is the device-side auto-CNC flag.
  Device reports `autoCNC=1` [E] (push `RX [31.10] op=3: 0a01000001`, PROTOCOL.md:L286),
  but a **write** of 1 is rejected with Runtime error 8 on both wolverine [W]
  (NOTES.md:L227-228, L240-241) and edith [E] (PROTOCOL.md:L190-191 "autoCNC = 1 is
  rejected … so always write 0"). No source names "ActiveSense" as a BMAP register; its
  mapping to autoCNC is a plausible reading, not evidenced — OPEN.

### 3.4 `[31.10]` — live (transient) settings register [W+E]

5-byte payload `[cnc, autoCNC, spatial, wind, anc]` (NOTES.md:L217-232 [W];
pybmap parsers.py:L403-414 parse / L416-425 build; depau Parsers.kt:L201-208 build):

| Byte | Field | Values |
|---|---|---|
| 0 | cnc level | 0-10, inverted (0=max ANC, 10=most ambient) |
| 1 | autoCNC | **write 0 only** (1 → Runtime error 8); device may report 1 |
| 2 | spatial audio | 0=off, 1=fixedToRoom, 2=fixedToHead |
| 3 | wind block | 0=off, 1=on (not writable on edith, §5.3) |
| 4 | ANC toggle | 0=off, 1=on |

- Read: `GET [31.10]` → STATUS 5 bytes; push example [E] `0a01000001` =
  cnc=10, autoCNC=1, spatial=off, wind=off, anc=on (PROTOCOL.md:L286).
- Write: `SETGET [31.10]` — the register the Bose app writes to, applies immediately,
  **no mode switch needed** [W] (NOTES.md:L217-232).
- Verified on edith [E]: depau implements setCnc/setAnc/setSpatial via
  `[31.10] SETGET` (DeviceRepository.kt:L771-795, BmapConnection.kt:L162-164).
- **Audibility interaction** [W] (NOTES.md:L235-241): the CNC level is only audible
  when `anc=on` **and** `wind=off`; wind masks the CNC DSP path. Hypothesis-level for
  edith, which has no writable wind block anyway (§5.3).

### 3.5 Transient vs persistent

- `[31.10]` = **live/transient** register: applies immediately, no mode switch [W] [E/T].
- `[31.6] ModeConfig` = **stored/persistent user profiles**: 40-byte SETGET payload
  `[modeIndex(1)][voicePrompt(2)][modeName(32)][cnc(1)][autoCNC(1)][spatial(1)][wind(1)][anc(1)]`
  writes a named profile into a slot (5-10); 48-byte STATUS layout at NOTES.md:L167-216 [W].
- Auth model encodes the split [W/D] (NOTES.md:L537-542): "The app uses START to change
  modes in real time (it's the 'instant switch' path). SET_GET is used for persistent
  config changes."
- `[31.4] DefaultMode` (power-on mode) = persistent; SETGET timed out on wolverine [W]
  (NOTES.md:L163-164) — OPEN. Not needed for live control.
- EQ `[1.7]` persistence: see §4.4 (OPEN).

## 4. Settings block (1) — EQ endpoint

### 4.1 Address and band identifiers

`[1.7]` "RangeControl/EQ" (NOTES.md:L272, L472): 3-band device EQ.
Bands: **0=Bass, 1=Mid, 2=Treble** (NOTES.md:L280, L497; parsers.py:L72; Parsers.kt
`EqBand(bandId…)`). Presence on edith confirmed by settings enumeration [E]:
GetAll [1.1] returns `[1.0] [1.2] [1.3] [1.5] [1.7] [1.9]×2 [1.10] [1.11] [1.12]
[1.20] [1.24] [1.27] [1.29] [1.30] [1.34]` (PROTOCOL.md:L160-162).

### 4.2 Read

`GET [1.7]` → STATUS, 3×4-byte groups `[min, max, current, bandId]` (§2). Per-band
range is **−10…+10** for every band, carried in the payload itself (min=0xf6, max=0x0a)
[W] (NOTES.md:L282-283; over-ear baseline capture `"1.7": "f60a0000f60a0001f60a0002"`).

### 4.3 Write

`SETGET [1.7]` payload `[VALUE, BAND_ID]` (2 bytes) — one SETGET per band
(NOTES.md:L278-280 [W]; pybmap `build_eq_band` parsers.py:L222-224; `set_eq`
connection.py:L446-455 validates −10…+10 and sends per band; depau `setEq`
BmapConnection.kt:L199-203 + `buildEqBand` Parsers.kt:L57).

- Unauthenticated on wolverine [W] (NOTES.md:L255-275 "Settings SETGET — Also
  Unauthenticated!", list includes [1.7] at L382-386).
- **Write on edith: not exercised in any source** — [1.7] is readable on edith [E]
  (enumeration); the write is a **hypothesis** for edith until tested on hardware
  (client gate: hardware confirmation before enabling EQ writes; see OPEN §8).
- Raw evidence of the official app driving [1.7] [W] (Bose app on the over-ear,
  `captures/20260404-173511_equalizer-bass…json`, `…173558_equalizer-mid…json`,
  `…173645_equalizer-treble…json`): Bass `f60a0000` → `f60a0100` (+1) → `f60afc00`
  (−4) → `f60a0000`; Treble `f60a0000` → `f60a0902` (+9) → `f60af702` (−9) →
  `f60a0002`. Confirms two's-complement values, band-local writes (other bands'
  groups unchanged), per-band round-trips through 0.

### 4.4 Confirmation and persistence

- Confirmation: SET_GET is semantically "write + read back", but **no source documents
  the exact [1.7] SETGET response payload shape** (echo of 2 bytes vs. full 3-group
  STATUS) — OPEN. Safe, source-supported confirmation chain: SETGET (any non-ERROR
  reply on the [1.7] address) **then** `GET [1.7]` and compare. A Bluetooth-layer ACK
  alone proves nothing (client L10 rule).
- Persistence: no source shows whether [1.7] survives a power cycle. The SETGET model
  ("persistent config changes", NOTES.md:L541-542 [W]) suggests persistent —
  **hypothesis**, OPEN until hardware test.
- Mode dependency: no source conditions the EQ on the listening mode; whether the EQ
  affects the ambient/transparency path at all is a separate acoustic question that
  **no source answers** (client question d) — out of scope here, OPEN.
  **Real-device observation 2026-12-18 (firmware 4.9.30+g0ad5612):** confirmed EQ write
  ("Sprache" preset, read-back OK); the listener reports no change in the ambient /
  transparency sound — the device EQ appears to affect the streamed audio path only.
  Still no separate ambient/transparency EQ register exists in the documented BMAP
  interface. Keep `eqAffectsAmbientKnown=false` (single subjective observation, no
  measurement rig).

## 5. Product matrix and model capability differences

### 5.1 BMAP product IDs (catalog.py, `sources/bosectl-integration/python/pybmap/catalog.py:L39-78` [T]; catalog header states the mapping was validated against physical wolverine and edith)

| BMAP product ID | Codename | Product | Category |
|----|---|---|---|
| 0x400C / 0x4020 | wolfcastle/baywolf | QuietComfort 35 (II) | headphones |
| 0x4024 | goodyear | NC Headphones 700 | headphones |
| 0x4039 | duran | QuietComfort 45 | headphones |
| 0x4075 | prince | QuietComfort Headphones | headphones |
| **0x4082** | **wolverine** | **QuietComfort Ultra Headphones (2nd Gen)** (over-ear) | headphones |
| 0x4072 | scotty | QuietComfort Ultra Earbuds (1st gen) | earbuds |
| 0x402F | lando | QuietComfort Earbuds (1st gen) | earbuds |
| **0x4062** | **edith** | **QuietComfort Ultra Earbuds (2nd Gen)** (in-ear) | earbuds |
| 0x4068 | serena | Ultra Open Earbuds | earbuds |

**QC Ultra Earbuds 2nd gen = "edith" = BMAP product ID 0x4062** — three independent
confirmations: catalog.py:L66; NOTES.md:L24-28 [W+E]; device module
`devices/qc_ultra2_earbuds.py:L19-23` [T].

### 5.2 Three different identifiers — do not conflate

1. **BMAP product ID** (0x4062 for edith): 2-byte BE + variant in `[0.3]`
   (wolverine example `"0.3": "408201"` = 0x4082, variant 01 —
   `captures/20260404-173221…json:L13`; NOTES.md:L15-22 [W]). The edith [0.3] raw bytes
   are not shown in the sources — read them from the device and match 0x4062.
2. **BLE advertisement product id**: BMAP 1.2.0 "Spitfire" format advertises `100 + id`
   in the manufacturer data; edith = **108** (observed `00 a8 06 …`) [E]
   (PROTOCOL.md:L693-697; `Advertisement.kt:L13-14, L40-43`). 108 ≠ 0x4062 — different
   namespaces.
3. **Product name** `[1.2]`: "Bose QuietComfort Ultra Earbuds (2nd Gen)"
   (devices/qc_ultra2_earbuds.py:L21 [T]).

### 5.3 Capability differences relevant to command semantics

| Capability | wolverine (over-ear) [W] | edith (in-ear) [E] | lando (QC Earbuds 1st gen) [L1] |
|---|---|---|---|
| Battery [2.2] | 1 group `50ffff00` | 4 groups `[level,ff,ff,componentId]`, id 1=right/2=left/3=case/4=combined (NOTES.md:L35-52; PROTOCOL.md:L46-71) | multiple |
| AudioModes block 31 | full (0-10 slots) | full, shared layout (NOTES.md:L24-33) | only 4 modes, [31.6] SETGET non-functional, **no [31.10]**, no spatial/wind |
| Live CNC write | [31.10] SETGET | **[31.10] SETGET works** (DeviceRepository.kt:L771-783) | **[1.5] SETGET `[level,1]`** direct, unauth |
| [1.5] SETGET (CNC) | auth error 5 (NOTES.md:L490-491) | untested → hypothesis: use [31.10] | unauth |
| Wind block | writable via [31.10]/[31.6] | **not settable**: changed wind byte → Runtime error 8; via [31.6] accepted but no effect (PROTOCOL.md:L178-191) | n/a |
| [4.12] Routing | works (START, unauth) (NOTES.md:L562-576) | **FuncNotSupp** (PROTOCOL.md:L408-411) | n/a |
| Buttons [1.9] | button 0x80 Shortcut | buttons 3=right/4=left shortcut, BE u32 mask (PROTOCOL.md:L73-115) | — |
| Multipoint [1.10] | bit0=enabled, bit1=supported | same bits; write is RMW preserving bits 1-2 (PROTOCOL.md:L117-134) | — |
| NC700 [700] contrast: no AudioModes block, [1.5] SETGET unauth, 11 steps | | | |

Rule for Klangraum Süd: every wolverine-only fact above is a **hypothesis for edith**
until confirmed on the earbuds; every [E] fact is usable directly.

## 6. Co-sent fields and how writes leave them untouched

`[31.10]` is an all-fields register: **every write carries all five bytes**, so a
one-field change must preserve the other four. Source-evidenced pattern —
**read-modify-write**:

1. Read current `[31.10]` (GET), change only the target byte, write back
   (pybmap `connection.py:L462-477` `_update_audio_settings`; depau
   `DeviceRepository.kt:L788-795` `updateAudioSettings`: `transform(current)` then one
   `setGet(Addr.AUDIO_SETTINGS, buildAudioSettings(updated))`).
2. **autoCNC byte: always write 0** even if the device reports 1 (firmware rejects 1
   with Runtime error 8) [W+E] (NOTES.md:L227, L240-241; PROTOCOL.md:L190-191;
   Parsers.kt:L203-204; pybmap builder defaults `auto_cnc=False`). Side effect of
   writing 0 while the device reports 1: **not documented → OPEN**; depau simply forces
   `autoCnc = false` locally after the write (DeviceRepository.kt:L794).
3. **wind byte: write back the value read** — on edith a *changed* wind byte is
   rejected (Runtime error 8) [E] (PROTOCOL.md:L178-188); depau has **no setWind** for
   this reason (DeviceRepository.kt:L785-786).
4. **spatial and anc bytes: write back as read** (part of the same RMW payload;
   pybmap passes through unless overridden, connection.py:L472-476).
5. Same RMW discipline for `[31.6]` ModeConfig writes (40-byte payload carries name,
   prompt, cnc, autoCNC, spatial, wind, anc): pybmap `_write_mode_from_config`
   (connection.py:L792-808) copies every non-overridden field from the current config.
6. Analogy case [E] for byte-wise RMW in Settings: multipoint [1.10] write is
   `(current and 0xFE) or enabled` — preserving the capability bits (PROTOCOL.md:L117-134).

Client L06 rule ("unberührte Felder erhalten und nach dem Schreiben kontrollieren")
is directly implementable: read [31.10], write the full payload with only the intended
byte changed, then read back and verify all five bytes (intended byte = new value,
others = previously read values).

## 7. License situation (verified from the LICENSE files in the clones)

- **aaronsb/bosectl: MIT License**, Copyright (c) 2026 Aaron Bockelie
  (`sources/bosectl-main/LICENSE:L1-3`, byte-identical in the integration clone,
  1,071 bytes each). Permissive reuse possible with notice; project rule remains:
  own implementation from protocol facts only, no code copying.
- **depau/bosectl-android: GNU GPL v3** (`sources/bosectl-android/LICENSE:L1`).
  **No code copying** into the app; protocol facts (wire formats, register semantics)
  are used as facts with citation.
- Both docs (NOTES.md, PROTOCOL.md) fall under their repositories' licenses; this
  research document quotes them only as factual protocol descriptions with citations.

## 8. OPEN items (not answered by the sources — no invented values)

1. **Exact [1.7] SETGET response payload shape** (echo vs. full 3-group STATUS) —
   confirm on hardware or always confirm via GET read-back.
2. **EQ [1.7] write on edith** — never exercised in any source (hypothesis from
   wolverine [W] + edith readability [E]); needs hardware confirmation per client gate.
3. **EQ persistence across power cycles** — not documented anywhere.
4. **[1.5] SETGET on edith** — untested; use [31.10] as the evidenced edith path.
5. **Effect of writing autoCNC=0 while the device reports autoCNC=1** (ActiveSense
   interaction) — not documented.
6. **Whether the device-EQ applies to the ambient/transparency signal path** (client
   question d) — no source; acoustic proof missing. *Real-device observation 2026-12-18
   (fw 4.9.30): listener reports the EQ does NOT change the ambient sound (stream path
   only); stays `eqAffectsAmbientKnown=false` (subjective, no rig).*
7. **edith [0.3] raw bytes** (expected 0x4062 BE + variant) — read from the device
   during the identity gate.
8. **[31.4] DefaultMode SETGET** — timed out on wolverine; status for edith unknown.
9. **[1.5] numSteps on edith** — reads evidenced (enumeration) but raw edith [1.5]
   payload not printed in sources; treat 0..10 as evidenced via [31.10] [E], [1.5]
   numSteps on edith as hypothesis.

## 9. Per-claim source index (fetch provenance: FETCHES.md, 2026-12-16T23:33:00Z)

- bosectl (main + integration, both commit d712d959030cb283b15459878fdf49427c96b400,
  NOTES.md identical): `sources/bosectl-{main,integration}/NOTES.md`,
  `python/pybmap/{protocol,constants,connection,transport}.py`,
  `python/pybmap/devices/{qc_ultra2,qc_ultra2_earbuds,qc_earbuds}.py`,
  `python/pybmap/devices/parsers.py`, `python/pybmap/catalog.py`,
  `python/tests/…`, `captures/20260404-*.json`, `LICENSE`.
- bosectl-android (commit 1ece0cd68e9b35496361ef3b186aa4af0783e7b7):
  `docs/PROTOCOL.md`, `bmap/src/main/.../{Protocol,BleFraming,Parsers,BmapConnection,
  Advertisement}.kt`, `bmap/src/test/.../ParsersTest.kt`,
  `app/src/main/.../DeviceRepository.kt`, `LICENSE`.
- All URLs in FETCHES.md were reachable at fetch time (fetched by orchestrator);
  no unreachable sources. No claims in this document rest on unreachable material.
