# Real-device debugging session — night 2026-12-17/18 (handoff for analysis)

Status: **paused** (left earbud battery empty). Nothing committed since `f9f035b`; the working
tree contains both real fixes and temporary debug/experiment code (see §6).

## 1. Environment

- Phone: Pixel 10 Pro XL (`mustang`), Android 17 (SDK 37), wireless ADB `<phone-ip>:<port>` (redacted)
  (port may change; `adb devices` also lists foreign emulators — only `emulator-5570` is ours).
- Phone local time = UTC+1 (logcat `03:06` = 02:06 UTC host).
- App: `de.klangraum.sued` (release build from the working tree, installed with `install -r`).
- Earbuds: Bose QC Ultra 2 Earbuds, listed as "Bosebuds III", MAC `68:F2:1F:7A:xx:xx` (redacted).
- **Firmware `4.9.30+g0ad5612`** (read `GET [0.5]` → `00 05 03 0f "4.9.30+g0ad5612"`).
  The reference research (depau bosectl) was done on **8.2.20 / 8.4.8** — protocol differences
  below are firmware-related, not necessarily bugs in our code.

## 2. Symptom

App connects over BLE/GATT, but the level control has no effect on the buds (they stayed at
max ANC). UI shows `Verbunden · Aus angefordert · Gerätestatus unbekannt` and
`Fehlerursache: Level change not confirmed by device`.

## 3. Instrument

Temporary `Log.d("KlangraumGatt", …)` in `transport/BluetoothGattChannel.kt` (TX/RX segment hex,
RX reassembled message hex, characteristic props, onDescriptorWrite status). Captured with
`adb logcat -s KlangraumGatt`.

BLE framing: every ATT write/notification = `[seg] + BMAP frame` where a BMAP response frame is
`[fblock][func][op][len][payload]` (requests additionally carry a leading `00` byte).
`op`: 1 GET, 2 SETGET, 3 STATUS, 4 ERROR, 5 START, 6 RESULT, 7 PROCESSING.

## 4. What the device actually answers

### 4.1 Identity + baseline (probe)

| Request | Response | Meaning |
|---|---|---|
| GET `[0.1]` | `00 01 03 05 31 2e 32 2e 30` | version "1.2.0" |
| GET `[1.2]` | `01 02 03 0d 00 "Bosebuds III"` | product name (renamed by user) |
| GET `[0.3]` | `00 03 03 03 40 62 02` | product 0x4062, variant 0x02 → edith ✓ |
| GET `[31.3]` | `1f 03 03 01 03` | current mode index **3** (Cinema) at session start |
| GET `[1.7]` | `01 07 03 0c f6 0a 00 00 f6 0a 00 01 f6 0a 00 02` | EQ 3 bands, min −10, max +10, cur 0 |
| SETGET `[9.2]` `01 80 00 00 26` | `09 02 03 04 80 00 00 26` | subscription OK |
| GET `[31.10]` | **`1f 0a 04 01 04`** | **ERROR 4 FuncNotSupp** |
| SETGET `[31.10]` `05 00 00 00 01` | **`1f 0a 04 01 04`** | **ERROR 4 FuncNotSupp** |

- CCCD write succeeds (`onDescriptorWrite status=0`); `setCharacteristicNotification` true.
- `characteristic.properties = 0x30` (NOTIFY|INDICATE) — note: r01 says
  read/write/write-no-rsp/notify; observed value differs (could be stale GATT cache).
- MTU 247, PHY 2/2.
- `GET [4.5]` → `04 05 04 01 06` ERROR 6 InvalidData.

### 4.2 `[31.10]` (AudioModesSettingsConfig) does not exist on this firmware

* GET `[31.10]` → ERROR 4 (see above).
* SETGET `[31.10]` → ERROR 4 (see above).
* `START [31.1]` (GetAll) dump **does not contain `[31.10]`**: it returns
  `[31.0]`="1.0.0", `[31.2]`=`04 07 00 00 00 17 02`, `[31.3]`=03, eleven `[31.6]` 48-byte
  ModeConfigs, `[31.8]`=`0b 00 07`, then `RESULT [31.1]` 00.
* Function scan (GET block 31 functions 0..14, excluding known): answering → 0, 2, 3, 6, 8;
  ERROR 4 → 5, 11, 12, 13, 14; ERROR 5 (OpNotSupp/auth) → 9; no reply/timeout → 4, 7.
  No other 5-byte live register found.
* Block 1 scan (context): `[1.0]`="1.1.0", `[1.3]` 7 B, `[1.5]`, `[1.9]` buttons (2 frames),
  `[1.10]`, `[1.11]`, `[1.12]`, `[1.7]` EQ; `[1.1]`,`[1.4]`,`[1.6]`,`[1.8]` ERROR 4/5.

### 4.3 Pushes

* After `[9.2]` subscribe + mode switches: **no `[31.3]`/`[31.10]` STATUS pushes**, only RESULTs.
  (Re-selecting the same mode: `START [31.3]` → only `RESULT [31.3]`.)
* After activating the custom mode (see 4.4) pushes did arrive:
  `[5.15]` `05 0f 03 01 00`; battery `[2.5]` `02 05 03 01 01/00` repeatedly;
  `[2.2]` 12 B `3c ff ff 01 | 3c ff ff 04 | 14 ff ff 03` → right 60 %, combined 60 %,
  case 20 % (**no left** → left bud was empty); `[4.8]` 00; `[4.12]` 00.
* The `[9.2]` read-back mask changed from `80 00 00 26` to `80 04 02 37` after the mode
  activity (extra blocks 0,1,2,4,5,10,31 — probably the Bose app or the device itself).
  Our read-back check only requires desired bits ⊆ mask, so it still passes.
* r01 had already noted: "live push delivery over LE was subscribed but not yet observed".

### 4.4 ModeConfig path works (the only working CNC lever so far)

Preset/base ModeConfigs (48-byte STATUS, offsets per pybmap `parse_mode_config_48`:
`[0]` idx, `[3..5]` flags (3=editable, 4=configured, 5=?), `[6..37]` name(32), `[42]` cnc,
`[43]` autoCNC, `[44]` spatial, `[45]` mirror of editable, `[46]` windBlock, `[47]` ancToggle):

```
0 Quiet     flags 00 00 01   [38..41]=00 00 00 00   [42..47]=00 00 00 00 00 00
1 Aware     flags 00 00 01   [38..41]=00 00 00 02   [42..47]=0a 00 00 00 00 00   (cnc 10)
2 Immersion flags 00 00 01   [38..41]=00 00 00 00   [42..47]=00 00 02 00 00 00   (spatial 2)
3 Cinema    flags 00 00 00   [38..41]=00 00 00 00   [42..47]=00 00 01 00 00 00   (spatial 1)
4..10 None  flags 01 00 00   [38..41]=00 00 00 05   [42..47]=0a 00 00 01 00 00   (editable, unconfigured, cnc 10)
```

`SETGET [31.6]` 40-byte payload (`[0]` slot, `[1..2]` prompt, `[3..34]` name (32, null-padded),
`[35]` cnc 0–10, `[36]` autoCNC, `[37]` spatial, `[38]` wind, `[39]` ancToggle):

* slot 10, name "Klangraum", cnc=5 → STATUS: idx 10, flags `01 01 00` (configured),
  `[42..47]=05 00 00 01 00 00`.
* slot 10, cnc=10 → `[42..47]=0a 00 00 01 00 00`.
  Note: the sent `payload[39]=1` did **not** appear at STATUS `[47]` (0). Field mapping unclear.
* `START [31.3]` payload `[10,0]` → `RESULT [31.3] 0a`; then `GET [31.3]` → `0a` ✓.
* Audibility: at cnc=5 the user said "Vielleicht etwas" (maybe a slight difference);
  switched to cnc=10, verdict pending when the left bud died.

## 5. How this produced the observed app errors

* Probe: `awarenessControl = modeReadable && audio != null`. `audio` = parsed `[31.10]` →
  ERROR 4 → null → `awarenessControl=false`, `eqControl=true` (diagnostics export:
  `capabilities=awarenessControl:false,eqControl:true,eqAffectsAmbientKnown:false`).
* `readFullSnapshot()` returns null when `readAudioSettings` is null → `confirmedLevel` stays
  null → UI "Gerätestatus unbekannt"; no read/write ever proceeds (`performWrite` also refuses
  with `!capabilities.awarenessControl`).
* `setLevel` → `requestedLevel=1` → `scheduleConfirmationTimeout(5000)` → 5 s later
  `Level change not confirmed by device`.
* A temporary fallback `readAudioSettingsFromGetAll` waited 5 s inside the (single-thread)
  device dispatcher → `Command 'session-started' timed out` (normalCommand timeout 5 s).
  That fallback was already removed/replaced.
* An earlier disconnect at 03:08:18 (GATT `status=257` after ~100 s, after a session that had
  no successful read/write) was never explained; later sessions with logging stayed connected
  (keepalive GET `[0.1]` every 20 s).

## 6. Working-tree state (uncommitted, HEAD `f9f035b`)

Real fixes from the same night (keep):
* `app/.../app/AppContract.kt`, `AppViewModel.kt`, `ui/screens/ConnectScreen.kt`,
  `res/values/strings.xml`: conscious device selection among multiple bonded QC Ultra 2
  matches (`DeviceCandidate`, `selectDevice`), and EQ-consent no longer blocks level control
  (`stripEq` only strips EQ).

Temporary debug/experiment code (MUST be removed/reworked before commit):
* `transport/BluetoothGattChannel.kt`: `import android.util.Log`, `Log.d("KlangraumGatt", …)`
  in `handleNotification` (RX seg + RX msg), `writeSegment` (TX seg), after
  `setCharacteristicNotification` ("char props=… cccd=…"), in `onDescriptorWrite` ("status=…").
* `device/adapter/BoseAdapter.kt`:
  - `readAudioSettings` now falls back on ERROR 4 to `readAudioSettingsViaModeStart`
    (re-issues `START [31.3]` with the current mode; waits 400 ms for a `[31.10]` push that
    never comes → returns null). Effectively useless, adds 400 ms per read.
  - `probe()` uses `readAudioSettings(activeLink)` (instead of the earlier direct `[31.10]` GET).
  - `readModeIndex` now stores `lastModeIndex`.
  - **TEMP experiment still active**: in `probe()`, when audio == null:
    `SETGET [31.6]` slot 10 "Klangraum" cnc=10 + `START [31.3]` → 10. **This runs on every
    connect** (rewrites the config and switches to mode 10).
* Tests (`:app:testDebugUnitTest`, `connectedDebugAndroidTest`) not re-run after these edits.

## 7. Why it stopped

* User: "Der linke Bud ist alle" (left earbud battery empty) → test paused.
  Battery push confirms: only right 60 %, combined 60 %, case 20 %, no left value.
* Pending: user verdict whether cnc=10 sounds different (vs cnc=5 "vielleicht etwas").

## 8. Open questions for the analysing agent

1. With `[31.10]` gone: is ModeConfig `[31.6]` SETGET + `START [31.3]` the intended path on
   firmware 4.9.30? Is there another supported way (GET `[31.6]`? something in the scan)?
2. What exactly is required to make the custom slot audibly work (cnc, autoCNC=0, spatial,
   wind, anc)? Why did payload[39]=1 not appear at STATUS[47]?
3. Is modifying slot 10 durable, and does switching back (`START [31.3]` → baseline mode 3)
   restore the previous state? What should serve as the baseline for "Aus / Musik wie zuvor"?
4. Can the current live CNC be read at all without switching modes?
5. Which slots may the app use (4..10 all "None"/editable/unconfigured)? Naming/ownership?
6. Push semantics: which pushes exist on this firmware (we saw `[5.15]`, `[2.5]`, `[2.2]`,
   `[4.8]`, `[4.12]` but never `[31.3]`/`[31.10]`)? What changed the `[9.2]` mask to
   `80 04 02 37`?
7. Why was characteristic `properties=0x30` (NOTIFY|INDICATE) with a working write?
8. Design for the app: capabilities/`awarenessControl` determination, read/confirm model
   ("read-back" not available → SETGET STATUS reply as confirmation?), restore semantics,
   and keeping the frozen 78-line trace acceptance intact (adapter-level change only).

## EQ live test (later session, same day, port 44603)

- `GET [1.7]` returned the 3 bands (min -10, max +10, current 0).
- Tapping the "Sprache" preset (consent already granted) wrote
  `ProfileChange(mode=AWARENESS, attenuation=1, eq={BASS=-2, MID=+2, TREBLE=+1})`;
  the adapter's per-band `SETGET [1.7]` + read-back returned `success=true`
  (about 1.4 s). Diagnostics screen: `Profil: Sprache`, `EQ-Einwilligung: ja`.
- **Listener verdict: the EQ does not affect the ambient/transparency sound** —
  it is a stream-path (BT audio) EQ. No separate ambient EQ register exists in
  the documented BMAP interface. `eqAffectsAmbientKnown` stays `false`
  (single subjective observation, no measurement rig).
