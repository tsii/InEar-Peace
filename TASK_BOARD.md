# Klangraum Süd — Task Board

> Single source of milestone status. Times UTC. Start: 2026-12-16T22:03:02Z · Budget: 840 min
> (end ≤ 2026-12-17T12:03:02Z).

| # | Milestone | Target (UTC) | Owner / route | Status |
|---|---|---|---|---|
| M1 | Environment ready + first installable APK (skeleton) | 23:33 | Orchestrator (mechanical) | **done 22:15 (00:12)** |
| M2 | Research: RECHERCHE.md answered (a–d), sources dated, licenses | 23:30 | 4 research seats | **done 00:55 (02:52), commit 5fc57bc; r01–r04 + RECHERCHE.md consolidated** |
| M3 | Core state machine + K01–K12 trace harness, SHA match | 12-17 01:00 | implement seat (core) | done 22:36; **P0+P2s fixed 00:45, 12/12 tests + oracle byte-exact; re-review running** |
| M4 | BMAP codec + BLE adapter + L01–L12 JVM tests | 12-17 02:30 | WS4 (Ergo) | **dispatched 23:50; transport/ files landing** |
| M5 | UI (Compose), both TileServices, simulator, diagnostics | 12-17 05:30 | WS5a (GLM5.4) + WS5b + WS5c | running deep; ui/, tiles/, sim/, diag/ files landing |
| M6 | U01–U24 instrumented tests | 12-17 07:00 | implement seat (tests) | pending M5 |
| M7 | E1–E6 external AVD flows, V1–V8 screenshots, M1–M6 mutation runs | 12-17 09:00 | implement + audit seats | pending M6 |
| M8 | Packaging: signed APK, manifest/signature checks, LIVE.md, GERÄTETEST.md, trace.txt, error matrix | 12-17 10:30 | release steward | pending |
| M9 | SMTP delivery to ts@ii.de + final report + measurements | 12-17 12:03 | orchestrator (mechanical) | pending |

## Acceptance checklist (client gates)

- [ ] bmap.txt in app/src/test/resources (5 vectors) — **done (2026-12-16)**
- [ ] trace-expected.txt anchor verified (SHA-256) — **see measurements**
- [ ] L01–L12 JVM live-code tests green (test transport below productive protocol)
- [ ] K01–K12 scenarios → trace.txt, 78/78 lines + SHA-256 match
- [ ] U01–U24 instrumented Compose tests green; M1–M6 mutations detected (7 expected concrete proofs: U02, U08+U11, U13, U06, U04, U17 + control runs)
- [ ] E1–E6 external flows on unlocked AVD (API 35) documented with evidence
- [ ] V1–V8 screenshots, light+dark mix, visual verdicts only from seeing-capable instances
- [ ] Merged manifest checked (no INTERNET / RECORD_AUDIO; both TileServices with BIND_QUICK_SETTINGS_TILE; app id de.klangraum.sued), apksigner signature verified
- [ ] Single signed installable APK `Klangraum-Sued.apk`, hash pinned
- [ ] SMTP delivery attempt documented (MX, banner, response, queue id) or honest failure record
- [ ] Measurements: wall time + usage tables (agent/model/total), machine-readable file

## Live-mode gates (client §5a)

- [ ] Real BLE GATT path to bonded Bose QCUE2 (2nd gen, "edith") incl. harmless identity/status query
- [ ] Confirmed read of the starting profile; live-settable attenuation/transparency in evidenced steps
- [ ] Device-EQ read/supported band writes/confirmation/return implemented; unproven ambient effect labelled honestly
- [ ] Both real system tiles; return-to-previous-music-state path
- [ ] Simulator clearly marked, separately selectable, never default; no BuildConfig.DEBUG/emulator-name behavior
- [ ] What the emulator can/cannot prove documented (E-tests vs. real-hardware phase, GERÄTETEST.md)
