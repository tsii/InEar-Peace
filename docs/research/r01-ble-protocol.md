# r01 — Bose BMAP transport over BLE/GATT (reference: depau/bosectl-android)

Scope: transport/framing/identification only. BMAP command semantics (R2) and Android
platform APIs (R3) are separate seats. Target device: Bose QuietComfort Ultra Earbuds
2nd gen ("edith"), app de.klangraum.sued, minSdk 31 / target 35.

## 0. Provenance

All upstream sources were fetched from their public URLs by the orchestrator on
**2026-12-16T23:33:00Z** and stored as local clones under
`docs/research/sources/` (fetch log: `docs/research/sources/FETCHES.md`):

| Source | Upstream URL | Commit | Local path |
|---|---|---|---|
| depau/bosectl-android | https://github.com/depau/bosectl-android | `1ece0cd68e9b35496361ef3b186aa4af0783e7b7` | `docs/research/sources/bosectl-android/` |
| aaronsb/bosectl (main) | https://github.com/aaronsb/bosectl | `d712d959030cb283b15459878fdf49427c96b400` | `docs/research/sources/bosectl-main/` |
| aaronsb/bosectl (integration) | https://github.com/aaronsb/bosectl (branch integration) | `d712d959030cb283b15459878fdf49427c96b400` | `docs/research/sources/bosectl-integration/` |

aaronsb/bosectl is used **only** for the §5 product-ID cross-check (per task assignment).
Citations below are `file:line` within the local clones; every fact was re-read from the
fetched originals in this session (2026-12-17). No parallel-run material was used.
Verification tags: **[code]** = read in fetched source; **[doc]** = read in fetched
docs/PROTOCOL.md (which is itself on-device-verified against QC Ultra Earbuds 2nd gen,
firmware 8.4.8+gbb2cb60, per its header); **[derived]** = inference, labeled.

## 1. GATT service and characteristics [code + doc]

From `bmap/src/main/java/eu/depau/bosectl/bmap/GattTransport.kt:29–33` (code constants)
and `docs/PROTOCOL.md` §15 "The GATT database" (lines 592–608):

| UUID | Properties (doc §15) | Role |
|---|---|---|
| Service `0000febe-0000-1000-8000-00805f9b34fb` | — | BMAP-over-GATT service, standard 16-bit base (0xFEBE) |
| `c65b8f2f-aee2-4c89-b758-bc4892d6f2d8` | read, write, write-without-response, notify | **RWN secure — the control characteristic**; used first, always on an encrypted link |
| `d417c028-9818-4354-99d1-2ac09d074591` | read, write, write-without-response, notify | RWN unsecure; without LE bond answers only `[0.1]`, `[0.2]`, `[4.14]` |
| `9edc3c01-6caa-4678-95a7-82f1746e5515` | read, write, notify | role unknown (absent from decompiled official app) — do not use |
| `089ca084-6721-4419-9003-5e14d5ab587d` | read | LE-CoC PSM — reading it times out and drops the link; never read |

Also present on the device (doc §15): services `1800`, `1801`, `180a`, `fe2c` (Fast
Pair), `fd92`, `eb10-d102-11e1-…`. CCCD is the standard
`00002902-0000-1000-8000-00805f9b34fb` (`GattTransport.kt:33`). Characteristic lookup:
secure first, fallback unsecure (`GattTransport.kt:344–346`). Writes use
WRITE_TYPE_DEFAULT (acknowledged), one GATT ack awaited per segment frame
(`GattTransport.kt` `writeFrame`/`send`, write timeout 5 s).

## 2. BLE frame/segmentation byte format [code]

Source of truth: `bmap/src/main/java/eu/depau/bosectl/bmap/BleFraming.kt` (whole file,
GPL-3.0 — facts only, no copying), confirmed by `bmap/src/test/java/eu/depau/bosectl/bmap/BleFramingTest.kt`
(test vectors are real captures from QC Ultra Earbuds 2nd gen, MTU 23 and 247).

### 2.1 Segmentation layer (BLE only)

Every ATT write/notification payload = `[seg] + chunk` with
**`seg = (lastIndex shl 4) or index`** (`BleFraming.kt:8,35`):

- `0x00` = single unsegmented frame (last=0, index=0) — the common case.
- `0x10` = segment 0 of 2 (last=1, index=0) — first segment of a 2-segment message.
- `0x11` = segment 1 of 2 (last=1, index=1) — final segment.
- Generalizes to ≤ **16 segments** (one nibble per counter; `BLE_MAX_SEGMENTS = 16`,
  `BleFraming.kt:14`): 3 segments → `0x20,0x21,0x22`; a message needing >16 segments is
  rejected (`BleFraming.kt:26–29`, tested in `BleFramingTest.packetTooLargeForSixteenSegmentsIsRejected`).
- **Chunk size = MTU − 4** (3 ATT bytes + 1 seg byte), minimum 1
  (`bleChunkSize`, `BleFraming.kt:17`; test: 19 at MTU 23, 243 at MTU 247).
- At MTU 247 the firmware does **not** segment a 36-byte reply (`0x00` header,
  `BleFramingTest.longNotificationArrivesUnsegmentedWhenTheMtuAllows`). Preferred MTU
  requested = 247 (`GattTransport.kt:35`); a refused MTU exchange is not fatal (23 works
  with more segments, `GattTransport.kt:327–331`).

### 2.2 Reassembly rules (receiver side) [code — `BleFraming.kt` class `BleReassembler`]

1. `header = frame[0]`; `last = header >> 4`; `index = header & 0x0F`; body = rest.
2. If `index != expectedIndex`: clear buffer; if `index != 0` also reset and **drop the
   frame** (stray tail segment, e.g. B03 — never parsed; tested in
   `BleFramingTest.strayTailSegmentIsDiscarded`).
3. Append body; if `index == last` → message complete = concatenated bodies; reset.
   Otherwise `expectedIndex = index + 1`, wait for more.
4. A new `0x00`/`0x10` arriving mid-message restarts cleanly (no splicing; tested in
   `BleFramingTest.restartedSequenceDoesNotSpliceTwoMessages`).

### 2.3 Inner BMAP frame (transport-independent) [code — `Protocol.kt`]

```
[fblock_id(1), function_id(1), flags(1), payload_length(1), payload(N)]
flags = (device_id << 6) | (port_num << 4) | (operator & 0x0F)   (Protocol.kt:1–7)
frame length = payload_length + 4;  payload_length at offset 3   (parsePacket, Protocol.kt:42–51)
```

Operators (`object Op`, `Protocol.kt:9–18`): SET=0, GET=1, SETGET=2, STATUS=3, ERROR=4,
START=5, RESULT=6, PROCESSING=7. One reassembled buffer may hold several back-to-back
frames (`parseAllPackets`). Header fields are single bytes; payload multi-byte integers
elsewhere are big-endian ([4.5] product id, [31.8] mask — Parsers.kt/PROTOCOL.md §6/§14).

### 2.4 Acceptance vectors B01–B05 [code/tests; vectors from client brief]

- **B01 `0000010305312e322e30`** = seg `00` + frame `00 01 03 05 "1.2.0"`:
  [0.1] STATUS (op 3), len 5, payload ASCII "1.2.0" → VERSION=1.2.0. Byte-identical to the
  captured RX in `BleFramingTest.singleNotificationParsesToItsPacket` (comment: "Capture:
  RX 00 00 01 03 05 31 2e 32 2e 30"). [code]
- **B02 `100001030531` + `112e322e30`** = seg `0x10`+`00 01 03 05 31`, seg `0x11`+
  `2e 32 2e 30` → reassembles to the same frame → VERSION=1.2.0. Segment boundaries are
  arbitrary (chunk-sized); the matching 2-segment capture is
  `BleFramingTest.longPacketSplitsExactlyAsCaptured` (`10 00 07 01 18 …` / `11 0f 10 …`).
  [code]
- **B03 `112e322e30`** = stray final segment: `index=1 != expectedIndex=0` → buffer
  cleared, frame dropped, nothing parsed → NO_COMPLETE_FRAME. [code]
- **B05 `00010305312e32`** = seg `00` (complete) + frame `01 03 05 31 2e 32`:
  payload_length=0x31=49 at offset 3, but only 2 payload bytes present → `parsePacket`
  length check fails (`offset+4+length > size` → null) → NO_COMPLETE_FRAME. [code]

### 2.5 Round-1 hypotheses — verdicts

| Hypothesis (round 1) | Verdict |
|---|---|
| `[seg]+chunk` two-layer layout | confirmed [code] |
| 0x00/0x10/0x11 semantics | confirmed; nibbles are lastIndex/index, generalizes to 16 segments (was open) |
| length byte at inner offset 3, payload-only, mandatory check | confirmed (parsePacket) |
| chunk = MTU−4 | confirmed, min 1 |
| inner offsets 0–2 semantics | confirmed: fblock, function, flags with operator in low nibble; opcodes now code-verified |
| request opcodes unknown | resolved: GET=1 ([0.1] GET = `00 01 01 00`, capture `00 00 01 01 00`) |
| B03 "waits for its start" | **corrected**: a stray tail is dropped immediately, not buffered |

## 3. Encryption / bonding requirements [code + doc]

- Bonding prerequisite, code comment (`GattTransport.kt:49–53`): "Needs the phone to be
  bonded with the earbuds: the firmware answers almost everything with error 20
  `InsecureTransport` on an unencrypted link, and the classic bond supplies LE
  encryption via CTKD."
- Doc §15 (lines 633–650): unbonded on the unsecure characteristic, a 25-address GET
  sweep — only `[0.1]` (STATUS "1.2.0"), `[0.2]` (all fblocks), `[4.14]` (features)
  answer; GetAll addresses error 5 (wrong operator), `[2.10]` error 4; **everything else
  error 20 InsecureTransport, including `[9.2]`**. The unsecure characteristic serves
  only the official app's pre-pairing flow.
- cTKD (doc §15 lines 652–680): `[4.14]` bit 0 `cTKDSupported` is set on this unit → a
  BR/EDR bond yields an LE long-term key; **no LE pairing needed**. Verified from Android
  with `bondState=BONDED`, `DEVICE_TYPE_DUAL`, no LE pairing, transport pinned via
  `connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)`
  (`GattTransport.kt:322`; doc: the TRANSPORT_LE pin is essential, without it the stack
  may pick BR/EDR).
- Implication for Klangraum Süd [derived]: only bonded devices
  (`BluetoothAdapter.bondedDevices`, `BOND_BONDED`), connect with TRANSPORT_LE, use the
  secure characteristic; no pairing flow of our own, BLUETOOTH_CONNECT permission only.

## 4. Session, keep-alive, idle timeout, connection rebuild [code + doc]

- **Idle timeout ~40 s:** earbuds hang up an idle LE link after ~40 s (observed 41 s;
  `status=19` = `GATT_CONN_TERMINATE_PEER_USER` — the peer terminated). Doc §15 (lines
  746–760); code comment `DeviceRepository.kt:370–380` ("The earbuds hang up an idle LE
  link after ~40 s … a quiet link gets reaped").
- **Keep-alive:** GET every 20 s prevents it; the reference implementation sends
  `[0.1]` GET (`bmapPacket(0, 1, Op.GET)`) every `LE_KEEPALIVE_MS = 20_000`
  (`DeviceRepository.kt:70,385–396`) — "a constant string, reads nothing, changes
  nothing". Classic links need no keep-alive (audio holds the link).
- **Reconnect flakiness:** right after a teardown the connection is accepted and dropped
  mid-setup, surfacing as a CCCD write failing with GATT status 133; remedy = 3 connect
  rounds with 1.2 s delays (`GattTransport.kt` constants `CONNECT_ROUNDS=3`,
  `CONNECT_RETRY_DELAY_MS=1200`; doc §15 lines 760–770). Connect timeout 20 s, setup
  timeout 10 s, first-response timeout 3 s, drain silence 500 ms, write timeout 5 s
  (`GattTransport.kt:37–44`).
- **Session rebuild:** per session subscribe notifications — enable characteristic
  notifications + write CCCD (`GattTransport.kt:349–366`), then BMAP-level `[9.2]`
  NotificationByFblock (doc §10: the device is silent until subscribed; pushes race
  acks — a START is answered by a STATUS push *before* the RESULT ack, so replies are
  matched by address and STATUS-after-START is treated as a push: `answersRequest`,
  `Protocol.kt:57–70`). Requests are serialized by a mutex; the inbox is drained before
  each new request (`GattTransport.request`).
- **Link lifecycle:** an open LE connection occupies one of the earbuds' few connection
  slots — `close()` disconnects before closing (`GattTransport.close()`); the LE control
  link survives classic-audio disconnects and works with no classic link at all (doc
  §15 "BLE control works with no classic link at all").

## 5. Product identification (harmless read before any write) [code + doc + cross-check]

- **Advertisement** (`Advertisement.kt`, whole file; doc §15 lines 688–698):
  manufacturer-specific data (company id `0x009E`, `Advertisement.kt:12`), payload after
  company id: format byte (only format 0 = BMAP 1.2.0 "Spitfire" is parsed), then a byte
  with **bleProductId in bits 0–4** and variant in bits 5–7, then a flags byte (bit 0
  charging, bit 1 availableToConnect, bit 2 supportsIap, bit 3 inPairingMode, bit 6
  leAudioSupported). BMAP 1.2.0 product ids are offset by +100
  (`PRODUCT_ID_OFFSET_120 = 100`, `Advertisement.kt:15`; doc cites
  `BoseProductIdSupport.OFFSET_BLE_120_FORMAT_VSPITFIRE`). Observed `00 a8 06 …` →
  format 0, id 100+8 = **108 = "Edith" = QC Ultra Earbuds 2nd gen**, variant 5 (doc
  §15 line ~696; `Advertisement.kt` doc comment: "108 = QC Ultra Earbuds 2nd gen").
- **Read-only verification sequence (no writes):**
  1. `GET [0.1]` → STATUS "1.2.0" — proves a live BMAP peer on this transport
     (`BmapConnection`/`BleFramingTest` capture).
  2. `GET [1.2]` product name (`Addr.PRODUCT_NAME = 1 to 2`, `BmapConnection.kt:20`;
     `parseProductName`, `Parsers.kt:36`) — expected "Bose QuietComfort Ultra Earbuds
     (2nd Gen)" on the target model.
  3. `GET [2.2]` battery (`Addr.BATTERY = 2 to 2`) — earbuds return repeating
     per-component groups `[level,ff,ff,componentId]×N` (1=right, 2=left, 3=case,
     4=overall; doc §2 lines 46–72), an earbud-typical shape.
  4. Optional: `[0.5]` firmware (`Addr.FIRMWARE = 0 to 5`), `[4.5]` Info with
     isBoseProduct flag and product id at bytes 7–8 big-endian (`parseDeviceInfo`,
     `Parsers.kt:245–274`).
- **Cross-check (aaronsb/bosectl integration @ d712d95, allowed for §5):**
  `python/pybmap/devices/qc_ultra2_earbuds.py` — codename `"edith"`, `product_id 0x4062`,
  name "Bose QuietComfort Ultra Earbuds (2nd Gen)".
- **An open connection alone is NOT proof of control-channel reachability** [derived
  from §3 facts]: unbonded, the unsecure characteristic answers `[0.1]` while everything
  else errors 20 — a connect + version read can succeed on a channel where no register
  of interest works. Identification = `[0.1]` **and** `[1.2]` (plus `[2.2]` shape) with
  matching address/operator before any write; a version answer alone proves neither
  model nor control reachability.

## 6. RFCOMM alternative and BLE-vs-RFCOMM comparison [code + doc]

- **Wrong-channel failure case (doc §1, lines 16–44):** the BMAP SDP UUID
  `00000000-deca-fade-deca-deafdecacaff` (`RfcommTransport.kt:30`) advertises RFCOMM
  channel 14, the periodic status beacon (`ff 55 02 …`).
  `createRfcommSocketToServiceRecord(BMAP_UUID)` connects "successfully" to that wrong
  channel; BMAP requests there are silently ignored — every GET times out, the device
  looks dead. BMAP actually lives on **RFCOMM channel 2**.
- **Fix in the reference code (`RfcommTransport.connect`):** hidden
  `BluetoothDevice.createRfcommSocket(int)` via reflection → channel 2, fallback
  `createInsecureRfcommSocket(int)`; the whole attempt list is retried 3× with 1.2 s
  delays (connects are flaky for a second or two after a socket closes).
- **Timing:** 200 ms after send before reading (`POST_SEND_DELAY_MS`, required by BMAP);
  multi-frame replies are drained until 500 ms of silence
  (`FIRST_RESPONSE_TIMEOUT_MS=3000`, `DRAIN_SILENCE_MS=500`).
- **API 31–35 usability (`LinkLayer.kt` + `GattTransport.kt` doc comments):**
  - RFCOMM needs a classic link — the phone holds the audio; the byte-channel method is
    a hidden API reached via reflection (works without root today, no guarantee for
    future Android versions).
  - BLE/GATT is fully public API, "no hidden createRfcommSocket reflection involved"
    (`GattTransport.kt:49–53`), works while the earbuds play to a different host, but
    requires the encrypted link (existing classic bond suffices via cTKD, §3).
  - **Audio-stealing rule (`LinkLayer.kt`):** connecting RFCOMM to an idle device
    initiates a classic connection and steals the audio — automatic connects (nearby
    sighting, ACL receiver, screen opening) may **never** bring up a classic link; only
    an explicit user tap may. Default preference AUTO = classic only if the classic link
    is already up, else LE.
- **Verdict for Klangraum Süd [derived]:** BLE/GATT (service `0000febe…`, secure
  characteristic, TRANSPORT_LE, bonded device) is the primary public-API transport;
  RFCOMM ch 2 is a documented fallback carrying the wrong-channel trap, hidden-API risk
  and the audio-stealing hazard. (Routing decision belongs to the orchestrator.)

## 7. License and reuse [code-verified from fetched LICENSE files]

- **depau/bosectl-android: GPL-3.0** (`docs/research/sources/bosectl-android/LICENSE`,
  "GNU GENERAL PUBLIC LICENSE Version 3, 29 June 2007"; fetched 2026-12-16T23:33:00Z).
  → **No source code may be copied** from this repository into Klangraum Süd; that would
  make the app a GPL-3.0 derivative. Only protocol facts (UUIDs, byte layouts, registers,
  values, timings) are used, each cited here.
- **aaronsb/bosectl (main and integration @ d712d95): MIT** (`LICENSE`, "MIT License,
  Copyright (c) 2026 Aaron Bockelie"). Permissive; even so this project copies no code —
  facts only, from-scratch Kotlin implementation.
- This document is an own-words summary of protocol facts, not a copy of any upstream
  text.

## 8. Verification ledger

| Claim | Source (local clone, fetched 2026-12-16T23:33:00Z) | Type |
|---|---|---|
| GATT service/char UUIDs, secure-first lookup, CCCD | `GattTransport.kt:29–33,344–346` | code |
| GATT DB properties, unknown chars, LE-CoC warning | `docs/PROTOCOL.md` §15 lines 592–608 | doc (on-device) |
| seg = (lastIndex<<4)\|index; ≤16 segments; chunk = MTU−4 | `BleFraming.kt:8,14,17,35` | code |
| Reassembly/drop rules incl. stray tail, no-splice restart | `BleFraming.kt` (class BleReassembler); `BleFramingTest.kt` | code+test |
| BMAP frame layout, flags nibbles, opcodes 0–7, length check | `Protocol.kt:1–18,33,42–51,57–70,73` | code |
| B01/B02/B03/B05 decode | `BleFramingTest.kt` captures; `bmap.txt` (client brief) | code+test / project-internal |
| Unbonded = error 20 except [0.1]/[0.2]/[4.14]; cTKD; TRANSPORT_LE pin | `docs/PROTOCOL.md` §15 lines 633–680; `GattTransport.kt:49–53,294,322` | doc+code |
| Idle ~40 s (GATT 19); keepalive [0.1] every 20 s | `docs/PROTOCOL.md` §15 lines 746–760; `DeviceRepository.kt:70,370–396` | doc+code |
| Reconnect refused → CCCD 133; 3×1.2 s; timeouts | `docs/PROTOCOL.md` §15 lines 760–770; `GattTransport.kt:37–44,299–315` | doc+code |
| [9.2] subscribe per session; push-before-ack; address matching | `docs/PROTOCOL.md` §10; `Protocol.kt:57–70` | doc+code |
| Adv company 0x009E; +100 offset; id 108 = Edith; flags bits | `Advertisement.kt:12,15,26–51`; `docs/PROTOCOL.md` §15 lines 688–698 | code+doc |
| edith / 0x4062 / "(2nd Gen)" name | `bosectl-integration/python/pybmap/devices/qc_ultra2_earbuds.py` | code (cross-check) |
| Wrong RFCOMM channel case; ch 2 fix; 200 ms/500 ms timing | `docs/PROTOCOL.md` §1 lines 16–44; `RfcommTransport.kt:30–90` | doc+code |
| Audio-stealing rule; AUTO preference | `LinkLayer.kt` (whole file) | code |
| GPL-3.0 (depau) / MIT (aaronsb) | LICENSE files in both fetched clones | code-verified |

## 9. Remaining open items

- Whether the firmware segments *notifications* down to 20 bytes at MTU 23 is explicitly
  untested upstream (doc §15 "ponytail"); our framer handles either case per §2.
- Live push delivery over LE was subscribed but not yet observed upstream
  (`GattTransport.kt` "ponytail" comment) — verify on our hardware.
- On-device confirmation on our QCUE2 unit of the ~40 s idle timeout and the 133-retry
  pattern (recommended before hard-coding the keep-alive interval).
- RFCOMM channel numbers are per-device (doc §12); if a channel is refused, try the
  sibling channel rather than concluding the device is busy.
