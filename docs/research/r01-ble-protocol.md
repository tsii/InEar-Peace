# r01 — Bose BLE/GATT control-channel transport (reference: depau/bosectl-android)

Scope: transport/framing/identification only (BMAP command semantics and Android platform
APIs are separate seats). Target: Bose QC Ultra Earbuds 2nd gen, app minSdk 31 / target 35.

> Delivered by research seat R1 (first round, 2026-12-17): framing semantics derived from the
> client acceptance vectors; upstream-dependent items marked OPEN. A second round with the
> locally fetched original sources (see `sources/FETCHES.md`) supersedes the OPEN sections.

## 0. Session provenance statement (binding context)

- **No sources were fetched from public URLs during the first-round session.** The seat is a
  read-only sandbox with network egress blocked at the harness level; fetch attempts via
  `curl` (raw.githubusercontent.com, api.github.com), `wget`, `git ls-remote`, `gh api`
  and `python3 urllib.request` were all denied. Therefore **no claim in this file cites a public
  URL as "fetched"** — unreachable sources are marked per the task's rule.
- **No material from the parallel comparison run was used.** Facts previously read from
  files under other Klangraum* project directories were discarded per the orchestrator's
  binding provenance requirement (2026-12-17) and are deliberately NOT repeated here.
- Legitimate sources used in that session:
  1. The client brief / task text (acceptance vectors B01–B05, project constraints).
  2. Project-internal transcription of those vectors:
     `klangraum-sued/app/src/test/resources/bmap.txt` (read in that session,
     2026-12-17; line content B01–B05 as quoted below). Project-internal file, not a
     public source; it anchors the client-brief vectors.
- Consequence: this file contains (i) a framing derivation **from the acceptance vectors
  only**, explicitly labeled where it is inference, and (ii) a structured OPEN-QUESTIONS
  list with the exact upstream URLs that a network-enabled seat must fetch before any
  UUID, timing, license or RFCOMM fact may enter the implementation. **No protocol values
  beyond the acceptance vectors are asserted.**

## 1. Upstream sources — status (first round)

| Source | URL | Status first round |
|---|---|---|
| depau/bosectl-android repository | https://github.com/depau/bosectl-android | **UNREACHABLE from the seat** (network blocked) — not fetched |
| docs/PROTOCOL.md §1 (connecting) and §15 (BLE/GATT) — per client brief the focus sections | https://github.com/depau/bosectl-android/blob/main/docs/PROTOCOL.md · raw: https://raw.githubusercontent.com/depau/bosectl-android/main/docs/PROTOCOL.md | **UNREACHABLE — not fetched** (fetched afterwards by the orchestrator, see sources/FETCHES.md) |
| BLE transport source files (BLE connection manager / packet segmentation) | under https://github.com/depau/bosectl-android (app source tree) | **UNREACHABLE — not fetched** (now local: sources/bosectl-android/) |
| LICENSE of depau/bosectl-android | https://github.com/depau/bosectl-android/blob/main/LICENSE | **UNREACHABLE — not fetched** (now local: sources/bosectl-android/LICENSE) |
| aaronsb/bosectl (referenced reference implementation) | https://github.com/aaronsb/bosectl | **UNREACHABLE — not fetched** (now local: sources/bosectl-main/, sources/bosectl-integration/) |
| Acceptance vectors (client brief) | project-internal `klangraum-sued/app/src/test/resources/bmap.txt` | read 2026-12-17 |

## 2. BLE frame/segmentation byte format — derived from the acceptance vectors

Source: client brief + `bmap.txt` (project-internal, read 2026-12-17). Status of each
statement: **[derived]** = follows necessarily from the vectors; **[hypothesis]** =
consistent with the vectors but not decidable from them; **[open]** = requires upstream
confirmation.

Vectors (hex):
```
B01|BLE|0000010305312e322e30|VERSION=1.2.0
B02|BLE|100001030531+112e322e30|VERSION=1.2.0        (two segments)
B03|BLE|112e322e30|NO_COMPLETE_FRAME
B05|BLE|00010305312e32|NO_COMPLETE_FRAME
```

### 2.1 Two-layer layout [derived]

B02's two segments, after removing one leading byte from each, concatenate to
`00 01 03 05 31 2e 32 2e 30` — byte-identical to B01 with its first byte removed.
Therefore every BLE packet (ATT write/notification payload) is:

```
[segment-header (1 byte)] + [chunk of the inner frame]
```

and the receiver reassembles chunks in arrival order into the inner (BMAP) frame.

### 2.2 First-byte (segment-header) semantics [derived]

| Byte | Meaning (established by) |
|---|---|
| `0x00` | complete message in a single segment (B01: decodes alone; B05: inner length check fails, not the segmentation) |
| `0x10` | first segment of a multi-segment message, more follow (B02 segment 1) |
| `0x11` | continuation segment of a multi-segment message (B02 segment 2; B03: cannot stand alone → NO_COMPLETE_FRAME) |

Bit reading consistent with all vectors: bit 4 (`0x10`) = start-of-segmented-message,
bit 0 (`0x01`) = continuation. **[hypothesis]** whether the nibbles encode
"segment index / last-segment index" (generalizing to 0x20/0x21/0x22 for 3+ segments) or
are 1-bit flags cannot be decided from two-segment examples alone — **[open]**: confirm
the exact formula (and any MTU-derived chunk size and max-segment count) from the
upstream BLE transport code before implementing segment counts > 2.

### 2.3 Inner frame layout [derived for the length byte; rest hypothesis]

From B01 the inner frame is `00 01 03 05 31 2e 32 2e 30` and decodes VERSION="1.2.0":

```
offset 0..1:  00 01      function/block identification — exact semantics [hypothesis]
offset 2:    03         opcode/flags byte — this frame is a response carrying the
                        version, so 0x03 is presumably a response/status opcode
                        [hypothesis; the request opcode for a version GET is unknown
                        from the vectors — [open]]
offset 3:    05         payload length in bytes — [derived]: B01 payload "1.2.0"
                        is 5 bytes ASCII (31 2e 32 2e 30); B05 confirms (below)
offset 4..:  payload    ASCII version string "1.2.0" here
```

- **[derived]** the length field sits at inner offset 3 and counts **payload bytes only**
  (total inner frame = length + 4): B05 `00 | 01 03 05 31 2e 32` has length byte `0x05`
  but only 3 payload bytes follow → length check fails → NO_COMPLETE_FRAME. This is the
  documented failure semantics of B05 and simultaneously confirms the field position.
- **[derived]** B03 `11 | 2e 32 2e 30` is a continuation segment with no preceding start
  segment → no complete frame can be reassembled → discard, never parse the chunk
  (it is a mid-frame fragment, not a frame).
- Byte order: all header fields shown are single bytes (no endianness question); the
  payload here is ASCII. Multi-byte integer endianness elsewhere in the protocol:
  **[open]** — upstream.
- Operator semantics (GET/STATUS/ERROR values), device/port flag layout in offset 2:
  **[open]** — upstream (do not hardcode before verification).

### 2.4 Framer rules for the Kotlin implementation [derived from §2.1–§2.3]

1. Strip byte 0 of every BLE packet as the segment header.
2. `0x00` → treat the remainder as one complete inner frame; go to 5.
3. `0x10` → open/replace a reassembly buffer, append remainder, expect continuation(s).
4. `0x11` → append remainder to the open buffer; if no buffer is open (B03 case) →
   NO_COMPLETE_FRAME, drop silently. Completion rule for the buffer: from B02 the frame
   completes on the `0x11` segment; the general rule (last-index equality vs flag bit)
   is **[open]** — must match upstream before release.
5. Validate the inner frame: length byte (offset 3) must equal remaining bytes − 4;
   otherwise NO_COMPLETE_FRAME (B05 case). Only then hand the frame to the BMAP parser.
6. Never surface a partial buffer to the parser; on a new `0x10` or `0x00` while a
   buffer is open, discard the stale buffer first (stale-generation handling stays with
   the session layer).

## 3. (a) BLE service/characteristic UUIDs, properties, encryption/bonding — OPEN (first round)

**No UUIDs are asserted in this file.** A network-enabled pass must extract from
depau/bosectl-android (docs/PROTOCOL.md §15 and the BLE transport source): GATT service
UUID, write characteristic UUID, notify characteristic UUID, their GATT properties, which
characteristic is the control channel, the bonding/encryption prerequisite, and behavior of
the unencrypted path (which requests, if any, succeed). Record: source path + provenance
(commit 1ece0cd68e9b35496361ef3b186aa4af0783e7b7, fetch 2026-12-16T23:33:00Z per
sources/FETCHES.md) + code-verified or doc-verified.
Until then the implementation must not hardcode any BLE UUID.

## 4. (c) Session / keep-alive / idle-timeout / connection rebuild — OPEN (first round)

Not derivable from the acceptance vectors. To extract upstream: idle-timeout behavior of
the LE link, recommended keep-alive request and interval, reconnect behavior right
after a disconnect (retry count/backoff), per-connection notification-subscription
requirements, and response-vs-push matching rules.

## 5. (d) Product identification via a harmless read — partially OPEN (first round)

Established from the vectors **[derived]**: a read-only request exists whose response is
the inner frame `00 01 03 05 "1.2.0"` — a version GET is decodable, harmless (changes no
device state) and is therefore suitable as the first probe; B01/B02 prove a correct
control-channel response format. Per the client brief: an open connection alone is NOT
proof of control-channel reachability — a harmless read that yields a *correct, matching
response* is required before any write, and model identity (QC Ultra Earbuds 2nd gen,
client-brief product line "edith") must additionally be verified by a read-only product
identifier (product ID / product-name register or advertisement field) — **[open]**:
which register carries the product ID and the expected value on this model must be
extracted upstream (PROTOCOL.md §15 and the referenced aaronsb/bosectl model definitions).

## 6. (e) RFCOMM alternative — OPEN (first round)

Not derivable here. To extract upstream (PROTOCOL.md §1 per the client brief): SPP/BMAP
SDP UUID, correct vs advertised RFCOMM channel, the documented wrong-channel failure
case, connect-flakiness/retry behavior, and practical usability differences vs BLE on
Android API 31–35 (public vs hidden APIs, audio-stealing/multipoint side effects).

## 7. (f) License and reuse — OPEN (first round), conservative default applies

The LICENSE of depau/bosectl-android could not be fetched in the first round. Until the
license is recorded (source: sources/bosectl-android/LICENSE, provenance per
sources/FETCHES.md), the **conservative assumption is copyleft (GPL-family)**: no source
code from the repository may be copied into Klangraum Süd; only independently verified
protocol facts (formats, UUIDs, register semantics) may be used, each with a citation.
This default must be revisited once the local LICENSE file is analyzed.

## 8. Verification ledger (first round)

| Claim | Source | Fetched (UTC) | Type |
|---|---|---|---|
| Vectors B01–B05 as quoted | client brief; `klangraum-sued/app/src/test/resources/bmap.txt` (project-internal) | read 2026-12-17 | project-internal ground truth |
| Two-layer packet layout `[seg]+chunk` | derived from B01/B02 | 2026-12-17 | derived (no upstream needed) |
| seg semantics 0x00/0x10/0x11 | derived from B01/B02/B03 | 2026-12-17 | derived |
| length byte at inner offset 3, payload-only count, mandatory length check | derived from B01+B05 | 2026-12-17 | derived |
| inner offsets 0–2 semantics (function id, opcode) | — | — | hypothesis — open |
| general segmentation rule beyond 2 segments; MTU/chunk size | — | — | open (upstream code) |
| all UUIDs, encryption/bonding, session/keepalive, product-ID register, RFCOMM details, license | — | — | **open — upstream unreachable from that seat** |

## 9. Fetch checklist (blocking for release) — executed by the orchestrator 2026-12-16T23:33Z

1. `https://github.com/depau/bosectl-android` → local clone `sources/bosectl-android/`
   @ commit 1ece0cd68e9b35496361ef3b186aa4af0783e7b7 (incl. docs/PROTOCOL.md, LICENSE,
   full app source tree).
2. BLE transport sources: analyze segment-header construction/parsing, MTU handling, max
   segments, GATT service/characteristic constants from the local clone.
3. `LICENSE` → local: `sources/bosectl-android/LICENSE`.
4. aaronsb/bosectl model definitions for QC Ultra Earbuds 2nd gen ("edith"): local clones
   `sources/bosectl-main/` and `sources/bosectl-integration/` @ d712d959030cb283b15459878fdf49427c96b400.
5. Second research round fills §3–§7 from the local clones; provenance: sources/FETCHES.md.
