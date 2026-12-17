# LIVE — the real BLE/GATT path for Klangraum Süd

Status: implemented and JVM-verified. **No physical-device run is claimed here.**
All byte transcripts below are *test-transport evidence* from the L01–L12 JVM
suite; the Android transport is real `BluetoothGatt` code but has not yet been
exercised against hardware in this workstream.

## 1. Transport decision

Productive transport is **BLE/GATT only**:

| Item | Value | Source |
|---|---|---|
| BMAP service | `0000febe-0000-1000-8000-00805f9b34fb` | r01 §1, `GattTransport.kt:29-33` |
| Secure RWN (first) | `c65b8f2f-aee2-4c89-b758-bc4892d6f2d8` | r01 §1 |
| Unsecure RWN (fallback) | `d417c028-9818-4354-99d1-2ac09d074591` | r01 §1 |
| CCCD | `00002902-0000-1000-8000-00805f9b34fb` | r01 §1 |
| Connect | `connectGatt(..., TRANSPORT_LE)`, bonded devices only | r01 §3 |
| MTU | request 247; refusal is non-fatal (23 works) | r01 §2.1 |
| Segmentation | `seg = (last shl 4) or index`, ≤16 segments, chunk = MTU−4 | r01 §2.1 |
| Keep-alive | GET `[0.1]` every 20 s; reads only, changes nothing | r01 §4 |
| Reconnect | 3 rounds × 1.2 s on the post-teardown status-133 flake | r01 §4 |
| Timeouts | connect 20 s, setup 10 s, first response 3 s, write 5 s | r01 §4 |

**RFCOMM is deliberately not implemented.** The reference needs the hidden
`BluetoothDevice.createRfcommSocket(int)` reflection to reach channel 2 (the
SDP UUID lands on a status-beacon channel that ignores BMAP), and opening a
classic link can steal the audio route. That is a hidden-API and
audio-stealing hazard for an automatic/live path; BLE is fully public API and
is the transport evidenced on edith. The client rule is that one working,
evidenced transport suffices (r01 §6).

## 2. First start to confirmed read-back

1. **Process start / permission.** `KlangraumApplication.onCreate` creates the
   shared `AppViewModel`. A conscious connect goes through
   `AppViewModel.executeRequestConnect()` (`app/AppViewModel.kt:936`), which
   checks `BLUETOOTH_CONNECT` and emits a `PermissionRequest`; the activity
   launcher returns to `onPermissionResult`. No permission prompt is issued on
   its own.
2. **Device selection.** `BondedDeviceRegistry.bondedTargets()` reads only
   `BluetoothAdapter.bondedDevices` (no scan, no pairing). The user selects a
   target; `AppViewModel.resolveTarget()`/`selectDevice()` store only the
   SHA-256 identity hash. `TargetSupport.UNSUPPORTED` targets never reach the
   adapter.
3. **Factory / identity probe.** `SessionBus.devicePortSource` is the WS5b seam
   (`app/SessionBus.kt:66`). Install:
   ```kotlin
   SessionBus.getInstance(context).devicePortSource =
       BoseAdapterFactory(context.applicationContext)
   ```
   `BoseAdapterFactory.portFor()` (`device/adapter/BoseAdapterFactory.kt:51`)
   creates the adapter and calls `BoseAdapter.probe()`
   (`device/adapter/BoseAdapter.kt:234`). The probe reads `[0.1]` version,
   `[1.2]` product name and `[0.3]` product id, then harmless capability
   reads `[31.3]`, `[31.10]`, `[1.7]`. **No write is issued before the gate
   passes.** Wrong model, empty identity, or error 20 (unbonded/wrong
   channel) returns `Unsupported`; the channel is closed.
4. **GATT connect.** `BoseAdapter.connect()` (`BoseAdapter.kt:178`) reuses the
   probed channel and calls `subscribe()` (`BoseAdapter.kt:821`): SETGET
   `[9.2]` with mask `80 00 00 26`, then a GET `[9.2]` read-back. Only after
   that does it report `onConnected(deviceId)`.
   Underneath, `BluetoothGattChannel.connect()` / `connectRound()`
   (`transport/BluetoothGattChannel.kt:92,134`) perform
   `connectGatt(..., TRANSPORT_LE)`, MTU 247 request, service discovery,
   secure-first characteristic lookup, CCCD enable and 3×1.2 s retry rounds.
5. **Evidenced read-back.** `BoseAdapter.requestRead()`
   (`BoseAdapter.kt:333`) reads all three registers and returns a complete
   `DeviceReading` or null. The first confirmed read is saved as the baseline
   (`baselineSnapshot`) before any change; a read racing an in-flight write
   cannot replace it (`writeInProgress` guard, l12).
6. **Activation.** `BoseAdapter.requestWrite()` →
   `performWriteLocked()` (`BoseAdapter.kt:424,467`):
   - START `[31.3]` `[1,0]` unless already aware;
   - fresh GET `[31.10]`, then SETGET `[31.10]` with `cnc=n`, autoCNC 0,
     spatial/wind/anc as freshly read;
   - per-band SETGET `[1.7]` for the ordered EQ map;
   - address-matched reply for each request, then a full read-back. A GATT
     ACK alone is never a confirmed state; on timeout the read-back decides.
7. **Return.** `AppViewModel.executeSwitchOff()` (`AppViewModel.kt:649`) calls
   `Controller.onOff()`. The controller reads, restores only its own effective
   changes, and confirms by read-back. `BoseAdapter` restores the baseline
   mode via START `[31.3]`, the baseline cnc via `[31.10]` RMW, and the
   baseline EQ per band (`performWriteLocked`, `BoseAdapter.kt:467-629`). A
   failed restore leaves the controller in open restore (`0N!`); a manual
   retry goes through `executeRetryRestore()` (`AppViewModel.kt:921`).

## 3. Tile paths

| Path | UI entry | App path | Device path |
|---|---|---|---|
| Ambient tile / level | `AmbientTileService.onClick()` opens `AmbientDialogContent`; slider/`setLevel` | `AppViewModel.executeSetLevel()` (`AppViewModel.kt:604`) → `Controller.onSetLevel` | `BoseAdapter.requestWrite` → START `[31.3]` + RMW `[31.10]` + per-band `[1.7]` |
| Ambient tile / Sprache | `applySpeech()` | `AppViewModel.executeApplySpeech()` (`AppViewModel.kt:828`) → `Controller.onSpeech` | same write path with `EqProfile.SPRACHE` (−2/+2/+1) |
| Off tile / slider zero | `OffTileService.onClick()` → `KlangraumActions.switchOff()` (never a toggle) | `AppViewModel.executeSwitchOff()` (`AppViewModel.kt:649`) → `Controller.onOff` | OFF_CHECK read, restore START `[31.3]`, `[31.10]` RMW back, `[1.7]` per band back, read-back confirmation |
| Reconnect | "Meine Bose verbinden" | `executeRequestConnect()` (`AppViewModel.kt:936`) → `BoseAdapterFactory.portFor` → `connectReal()` (`:1179`) | `BoseAdapter.connect` re-runs identity + `[9.2]` subscription only; no activation write is replayed (l11) |

## 4. Interpreted semantics (binding)

- **Level mapping:** app slider `n` (1–10, little → much ambient) maps
  **identically** to the `[31.10]` cnc byte (`n -> n`). Wire scale:
  0 = max ANC … 10 = max ambient; app 0 is the separate logical OFF, not a
  cnc value. Both scales have 11 steps, so no rounding is needed
  (r02 §3.3).
- **Mode mapping:** `[31.3]` index 1 = Aware/AWARENESS; other indices are
  music modes; `0xff` = unknown and never a slot index (r01 §9).
- **Classification:** AWARENESS if the reading matches the app's own
  last-applied write; PERSONAL_MUSIC if it matches the saved baseline
  snapshot; FOREIGN_MUSIC otherwise (`BoseAdapter.classify`,
  `BoseAdapter.kt:403`). This is how "M/X/nN" works without device magic.
- **RMW discipline:** every `[31.10]` write carries all five bytes;
  autoCNC is **always 0** (device may report 1; writing 1 is Runtime 8);
  spatial/wind/anc are written back from a fresh read, so a concurrent
  foreign value is not overwritten. edith rejects wind changes (r02 §6).
- **EQ:** `[1.7]` groups are `[min,max,current,bandId]`, signed int8,
  keyed by bandId (0/1/2), never by group order; per-group min/max are
  validated. One SETGET `[value,bandId]` per band.
- **Subscription bit math:** bit index = fblock id in a 32-bit big-endian
  mask. Fblocks 1,2,5 set bits 1,2,5 in the low byte (`0x26`); fblock 31 is
  the top bit (`0x80` in the first mask byte). Mask = `80 00 00 26`, payload
  = `01 80 00 00 26` (Enable). `0x26` alone is only the low byte
  (`BmapNotificationBuilder`, `transport/BmapBuilders.kt:96-128`).
- **Errors:** ERROR payload byte 0 is the BMAP error code; 20
  InsecureTransport is treated as an UNSUPPORTED-equivalent cause (unbonded)
  and never falls back to the simulator.

## 5. Test-transport byte evidence (anonymized)

These are actual transcripts from `BmapLivePathTest` runs (L05/L06/L12), with
the test device id and any host identity removed. `TX` = adapter → device,
`RX` = device → adapter, as seen by `TestByteChannel`/`TestBosePeer`. The
channel sits **below** BLE segmentation: on air, `BluetoothGattChannel` adds
the `seg` byte (`0x00` for every single-segment message shown here). The
`[1.2]` payload is the model name, not a user name. Synthetic device states
are marked per test; protocol formats and the B04 EQ sample come from
r01/r02.

### L05 — read path and baseline (synthetic state, published formats)

```text
TX 00010100                         GET [0.1]
RX 00010305312e322e30               STATUS [0.1] "1.2.0"
TX 01020100                         GET [1.2]
RX 0102032a00426f7365205175696574436f6d666f727420556c74726120456172627564732028326e642047656e29
TX 00030100                         GET [0.3]
RX 00030303406201                   STATUS [0.3] product id 0x4062, variant 1
TX 1f030100                         GET [31.3]
RX 1f03030101                       STATUS mode 1 (Aware)
TX 1f0a0100                         GET [31.10]
RX 1f0a03050601020101               cnc=6, autoCNC=1, spatial=2, wind=1, anc=1
TX 01070100                         GET [1.7]
RX 0107030cf60a0500f60a0001f60af702 B04: bass +5, mid 0, treble -9
TX 090202050180000026               SETGET [9.2] subscribe 1,2,5,31
RX 0902030480000026                 STATUS mask
TX 09020100                         GET [9.2] read-back
RX 0902030480000026                 subscription confirmed
TX 1f030100 / RX 1f03030101          baseline read: mode 1
TX 1f0a0100 / RX 1f0a03050601020101  baseline read: cnc 6
TX 01070100 / RX 0107030cf60a0500f60a0001f60af702  baseline read: EQ
```

Result: `DeviceReading(mode=AWARENESS, attenuation=6,
eq={BASS=5, MID=0, TREBLE=-9}, kind=PERSONAL_MUSIC)`; the baseline is
saved before any change. No `[31.3]`/`[31.10]`/`[1.7]` write occurs.

### L06 — evidenced mid-level change (synthetic state)

```text
TX 1f0305020100                     START [31.3] [1,0] -> Aware, silent
RX 1f03030101                       STATUS push (not the ack)
RX 1f03060101                       RESULT ack
TX 1f0a0100                         GET [31.10] fresh RMW source
RX 1f0a03050a01020101               cnc=10, autoCNC=1, spatial=2, wind=1, anc=1
TX 1f0a02050600020101               SETGET [31.10] cnc=6, autoCNC=0,
                                    spatial=2, wind=1, anc=1 (untouched)
RX 1f0a03050600020101               STATUS ack
TX 1f030100 / RX 1f03030101          read-back: mode 1
TX 1f0a0100 / RX 1f0a03050600020101  read-back: cnc 6
TX 01070100 / RX 0107030cf60a0000f60a0001f60a0002  read-back: EQ unchanged
```

Result: write confirmed only after the read-back; classification becomes
AWARENESS. The transmitted `[31.10]` payload preserves every field except
cnc and forces autoCNC 0.

### L12 — OFF during an in-flight write, partial restore, foreign value

Synthetic state: baseline mode 0 / cnc 10 / EQ (5,4,−9). The activation write
is held at the `[31.10]` ack while OFF is requested. After release the
controller restores; the mid-band restore is answered Runtime 8 and a
concurrent foreign treble value (+7) is left untouched:

```text
TX 1f0305020000                     START [31.3] [0,0] -> back to music
RX 1f03030100                       STATUS push
RX 1f03060100                       RESULT ack
TX 1f0a0100                         GET [31.10]
RX 1f0a03050600000001               current cnc 6
TX 1f0a02050a00000001               SETGET [31.10] baseline cnc 10 restored
RX 1f0a03050a00000001               STATUS ack
TX 01070100                         GET [1.7] pre-write
RX 0107030cf60a0000f60a0001f60a0702 foreign treble +7 visible
TX 010702020500                     SETGET [1.7] bass +5 (baseline)
RX 0107030cf60a0500f60a0001f60a0702 STATUS
TX 010702020401                     SETGET [1.7] mid +4 (baseline)
RX 0107040108                       ERROR Runtime 8 -> restore not confirmed
(no TREBLE write)                    foreign +7 is not overwritten
TX 1f030100 / RX 1f03030100          after-failed-restore read: mode 0
TX 1f0a0100 / RX 1f0a03050a00000001  read: cnc 10
TX 01070100 / RX 0107030cf60a0500f60a0001f60a0702 read: bass 5, mid 0, treble 7
```

Result: controller intent `0N!` (open restore); bass restored, mid restore
failed, foreign treble preserved, mode restored. No confirmation was
invented for the ERROR answer.

## 6. Verification

- `./gradlew :app:testDebugUnitTest --rerun-tasks` → **41 tests, 0 failures**;
  `BmapLivePathTest` → **12/12** (L01–L12).
- Published vectors B01–B05 are read from `app/src/test/resources/bmap.txt`
  in L01–L03; synthetic cases are marked in the test source.
- Evidence transcripts are regenerated by the tests into
  `app/build/live-evidence/l05.txt`, `l06.txt`, `l12.txt`.

## 7. Open risks / hardware phase

- No physical edith run yet; the GATT path, LE push delivery, the ~40 s idle
  timeout and the 133-retry pattern need on-device confirmation (r01 §9).
- `[1.7]` SETGET response shape (echo vs. full STATUS) is undocumented; the
  adapter always confirms via GET read-back (r02 §8 item 1).
- EQ write on edith and EQ persistence are hypotheses from the shared
  Settings layout; the app gates EQ writes behind explicit consent and the
  hardware gate (r02 §8 items 2–3).
- No source proves the device EQ affects the ambient/transparency path;
  `eqAffectsAmbientKnown=false` is reported so the UI can label it honestly
  (r02 §8 item 6).
- Effect of writing autoCNC=0 while the device reports 1 is undocumented
  (r02 §8 item 5); the write is still mandatory because 1 is rejected.
- `[1.5]` CNC is not used; the evidenced edith live path is `[31.10]`
  (r02 §3.3).
