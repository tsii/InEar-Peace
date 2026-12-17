# TEST-REPORT.md — Klangraum Süd acceptance report (Prüfbericht)

> Generated 2026-12-17 by the orchestrator from the completed acceptance waves. Raw evidence
> under `acceptance/evidence/` (see `REPORT.md` index, `visual-verification.md`,
> `fix-dialog-verification.txt`), mutation results under `tools/mutation/results/`, byte-level
> live evidence in `docs/LIVE.md`, trace oracle in `acceptance/trace-expected.txt`.

## 1. Summary of all acceptance gates

| Gate | Requirement | Result |
|---|---|---|
| Trace acceptance (K01–K12) | productive controller + stateful virtual device, 78 lines | **PASS** — `docs/trace.txt` byte-identical to the oracle; SHA-256 `e46e36b353e0a98ec41ed203d27e5653acea797e6487a4d974a7b5599d0bb12e` matches the client-pinned hash; JVM test `TraceAcceptanceTest` pins it permanently |
| Live-code tests L01–L12 | test transport below the productive protocol, real encoders/decoders | **PASS 12/12** — `BmapLivePathTest` incl. B01–B05 vectors from `app/src/test/resources/bmap.txt`, byte-level assertions on transmitted frames, identity gate, read-back confirmations; evidence transcripts in `docs/LIVE.md` (marked test-transport) |
| Core review | author ≠ reviewer, independent | **PASS (frozen)** — 1 P0 + 4 P2 + 2 P1 found across rounds, ALL fixed with regression tests; final sign-off PASS; oracle unchanged throughout |
| Instrumented UI tests U01–U24 | real Compose interactions, device-side truth | **PASS 24/24 strictly** — incl. tightened assertions after the defect-fix round (U13 strict M-restore, U15 draft cleared, U02 confirmed state, U05 real reset write, U23 external export) |
| External flows E1–E6 | visible UI incl. SystemUI, adb/uiautomator, unlocked AVD (API 35) | **PASS 6/6** — E1 fresh install→sim→6+Sprache; E2 off-tile from real QS, main view never started, second tap no write; E3 dialog retention 7+Sprache; E4 three surfaces + command timeline incl. persistent-state reconnect; E5 warmstart + `am kill` process death + tile cold start (honest OFF, no activation); E6 restore-failure visible on all surfaces + retry + redacted export |
| Screenshots V1–V8 | light/dark mix, contrast/readability/clipping check | V1–V7 **fulfilled**; V8 present with 4 documented dialog defects → fix round (see §3); verified by a canary-verified seeing instance (GLM5.4), one honestly blocked attempt documented |
| Mutations M1–M6 | 6 individually mutated copies, same test set, controls green | **ALL 6 DETECTED** via subject-specific assertion failures: U02 (M1); U08+U11 (M2); U13 (M3); U06 exactly (M4); U04 (M5); U17 exactly (M6). Original controls green before AND after; source restored |
| Manifest + signature | merged APK checked with SDK tools + apksigner | **PASS** — `de.klangraum.sued` v1.0.0, label "Klangraum Süd", only `BLUETOOTH_CONNECT` (+ auto-generated DYNAMIC_RECEIVER signature permission), **no INTERNET, no RECORD_AUDIO**; both tile services with `BIND_QUICK_SETTINGS_TILE` + QS_TILE action + labels "Umgebung S"/"0/10 · Aus S"; debug-signed (client-permitted); `Klangraum-Sued.apk` SHA-256 `3904180aa540fb6101e6b884fcf1ef76d6cede503a56daf4e7d219bbee99c520` (41,980,953 bytes) |
| Design critique V1/V3/V7 | independent critique where available | `acceptance/evidence/design-critique.md` (text-based on the seeing instance's descriptions — design work, not acceptance) |

## 2. Status per user path (Nutzerwege)

| Path | Status | Evidence |
|---|---|---|
| Fresh install, no hardware, deny permission, honest state, no implicit sim | PASS | U01, E1 (`e1-06-permission-denied.png` …) |
| Select sim, slider 6, display 6N, device 6N, music volume stays 7 | PASS | U02 (strict), E1 |
| Minus/plus incl. bounds, no values outside 0–10 | PASS | U03 |
| Neutral→Sprache: 3 EQ values at device, level unchanged | PASS | U04 |
| Dröhnen/Sanfte Höhen/custom EQ + reset: real device changes | PASS | U05 (reset write verified after amendment) |
| Launcher reopen: Neutral exactly once, level kept | PASS | U06, E5 |
| Rotation/resume/dialog: no profile change, no extra writes | PASS | U07 |
| Off restores M; repeated off writes nothing | PASS | U08, E2 |
| Slider to 0: baseline incl. EQ; music volume untouched | PASS | U09 |
| Dialog controls; main view adopts without resume-reset | PASS | U10, E3 |
| Tile-off from active via productive tile entry, idempotent | PASS | U11, E2 |
| Conscious app call from OFF with personal EQ: no write | PASS | U12 |
| Disconnect→device keeps→reconnect→confirmed M, no activation | PASS | U13 (strict), E4 |
| Foreign X survives; next off restores X | PASS | U14 |
| Off during draft + delayed answer: no revival | PASS | U15 |
| Foreign takeover: no fighting, visible | PASS | U16 |
| One-time restore failure: "Rückkehr offen", retry, confirmed M | PASS | U17, E6 |
| Device without EQ: slider usable, no EQ command | PASS | U18 |
| Wrong model/denied access: safe limits, way back | PASS | U19 |
| DUP/other device: no effect | PASS | U20 |
| Sim/device data separate; no sim success after switch-back | PASS | U21 |
| Narrow + large font dialog: all primary actions reachable | PASS (reachability); visual defects documented + fix round | U22, V8 |
| Diagnostics redacted, local export on action | PASS | U23, E6 export file |
| Both tiles selectable in help; decline handled | PASS (app side + SystemUI where prompt reachable) | U24, E2/E3 |

## 3. Known open points (honest)

1. **Hardware phase open by design** (client: separate ≤4 h test after handover): all
   OPEN items from RECHERCHE.md §OPEN mapped to GERÄTETEST.md §6 — live-path code is fully
   implemented and test-transport-verified ("implementiert und mit Testtransport geprüft"),
   nothing was "am Gerät bestätigt" yet.
2. V8 dialog visual defects — fix round committed/reported separately (see ERROR-MATRIX.md
   last row); re-shot + re-verification noted there.
3. U24: the SystemUI add-tile prompt was not always reachable in the instrumented run
   (promptShown=false when tiles were already added); the app-side handling and the real
   QS add flow are proven by E2/E3; the decline-via-prompt path remains covered by the
   manual-instruction fallback (honest, no re-prompt spam).
4. Emulator BLE: official docs are silent (r03 §c); the live BLE path therefore cannot be
   *proven* on the emulator — exactly the emulator/hardware separation the client requires.
