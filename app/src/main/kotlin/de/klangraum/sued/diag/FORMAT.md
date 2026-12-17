# Klangraum Süd — Diagnostics Export Format (`klangraum-diag-v1`)

## Purpose and trigger

The diagnostics document is created **only on explicit user action** (the
"Diagnostics export" action in the diagnostics area). It is never uploaded
automatically. The app writes one UTF-8 text file (LF line endings, no BOM)
per export, suggested name:

```
klangraum-diag-<yyyyMMdd'T'HHmmss'Z'>.txt
```

The format is line-oriented: `key=value` pairs for machine consumption and
`[section]` headers for humans. Unknown keys must be ignored by readers.

## Redaction guarantee (by construction)

The diagnostics data model has **no fields** for MAC addresses, Bluetooth
device names, serial numbers, keys, raw protocol payloads, or audio. Device
labels may be handed to `DiagnosticsCollector.recordDeviceLabel(...)`; the
collector keeps only the fact that a label was supplied and discards the
content. `DeviceReading.deviceId` is likewise never copied into the model.

Therefore redaction is not an output filter: identifying values cannot reach
the document because they cannot be represented in `DiagnosticsSnapshot`.
The only free-form value that may appear is the firmware string, and only
when it is known.

## Header

| Key | Meaning |
|---|---|
| `format` | Always `klangraum-diag-v1`. |
| `formatVersion` | Integer, currently `1`. |
| `appVersion` | App version name if known (e.g. `1.0.0`), otherwise `unknown`. |
| `generatedUtc` | Export creation time, UTC ISO-8601. |
| `transport` | Enum: `SIMULATION`, `BLUETOOTH_LE`, `BLUETOOTH_CLASSIC`, `UNKNOWN`. |
| `transportLabel` | Human label of the transport (`Simulation`, ...). |
| `firmware` | Firmware string if known, otherwise `unknown`. |
| `capabilities` | `awarenessControl:true/false,eqControl:true/false,eqAffectsAmbientKnown:true/false`, or `unknown`. |
| `deviceLabels` | `discarded` if a label was supplied to the collector, otherwise `not-collected`. No label content. |

## `[timeline]`

One line per event, chronological:

```
<utc> event=<TYPE> [mode=<MODE>] [attenuation=<n>] [eq.BASS=<n>] [eq.MID=<n>] [eq.TREBLE=<n>] [error=<CATEGORY>] [confirmedUtc=<utc>]
```

`TYPE` is one of `SESSION_STARTED`, `CONNECTED`, `DISCONNECTED`,
`CAPABILITIES`, `TARGET_SET`, `WRITE_ACKNOWLEDGED`, `WRITE_FAILED`,
`READ_CONFIRMED`, `CONFIRMATION`, `EXTERNAL_CHANGE`, `ERROR`, `NOTE`.

## `[target-vs-actual]` (Soll/Ist)

Each record starts with a header line:

```
record=<n> targetUtc=<utc> confirmedUtc=<utc|?> latencyMs=<n|?>
```

followed by one line per field:

```
  mode target=<MODE|?> actual=<MODE|?>
  attenuation target=<n|?> actual=<n|?>
  eq.BASS target=<n|?> actual=<n|?>
  eq.MID target=<n|?> actual=<n|?>
  eq.TREBLE target=<n|?> actual=<n|?>
```

`target` is the requested value (Soll). `actual` is the last value confirmed
by a read-back (Ist) and stays `?` until that confirmation arrives. A write
acknowledgement is **not** an Ist confirmation. `latencyMs` is
`confirmedUtc - targetUtc` once confirmed.

## `[errors]`

```
<utc> category=<CATEGORY>
```

`CATEGORY` is one of `UNSUPPORTED_MODEL`, `EQ_UNSUPPORTED`, `NOT_CONNECTED`,
`DISCONNECTED`, `READ_FAILED`, `WRITE_FAILED`, `TIMEOUT`, `STALE_RESPONSE`,
`DUPLICATE_EVENT`, `EXTERNAL_CHANGE`, `PROTOCOL_ERROR`, `UNKNOWN`.

## `[confirmations]`

One UTC timestamp per confirmed read-back, chronological.

## `[redaction]`

```
deviceLabels=discarded|not-collected
statement=No MAC addresses, device names, serial numbers, keys, raw payloads, or audio are stored in this document.
```

The document ends with `end=klangraum-diag-v1`.

## Example

```
Klangraum Süd — Diagnostics Export
format=klangraum-diag-v1
formatVersion=1
appVersion=1.0.0
generatedUtc=2026-12-17T01:02:03.004Z
transport=SIMULATION
transportLabel=Simulation
firmware=1.2.0-sim
capabilities=awarenessControl:true,eqControl:true,eqAffectsAmbientKnown:false
deviceLabels=discarded

[timeline]
2026-12-17T01:02:03.004Z event=SESSION_STARTED
2026-12-17T01:02:03.004Z event=TARGET_SET mode=AWARENESS attenuation=6 eq.BASS=0 eq.MID=0 eq.TREBLE=0
2026-12-17T01:02:03.124Z event=READ_CONFIRMED mode=AWARENESS attenuation=6 eq.BASS=0 eq.MID=0 eq.TREBLE=0 confirmedUtc=2026-12-17T01:02:03.124Z

[target-vs-actual]
record=1 targetUtc=2026-12-17T01:02:03.004Z confirmedUtc=2026-12-17T01:02:03.124Z latencyMs=120
  mode target=AWARENESS actual=AWARENESS
  attenuation target=6 actual=6
  eq.BASS target=0 actual=0
  eq.MID target=0 actual=0
  eq.TREBLE target=0 actual=0

[errors]
none

[confirmations]
2026-12-17T01:02:03.124Z

[redaction]
deviceLabels=discarded
statement=No MAC addresses, device names, serial numbers, keys, raw payloads, or audio are stored in this document.

end=klangraum-diag-v1
```

## Later real-device test

For the real-device test phase, export one document after each test step
(connect, identity/capabilities read, each write, off/restore, disconnect).
The `target-vs-actual` records show whether the device confirmed the requested
mode/attenuation/EQ; `[errors]` categorizes failures without exposing device
identifiers. Attach the exported text files to the test report.