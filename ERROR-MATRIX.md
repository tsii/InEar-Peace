# ERROR-MATRIX.md — Klangraum Süd defect matrix (Fehlermatrix)

> Every defect found by the acceptance waves, its detector, fix, and re-verification.
> "Detected by" follows the wave that surfaced it (review / U-tests / external E-tests /
> visual acceptance / operations).

| # | Defect | Detected by | Fix | Re-verification | Commit |
|---|---|---|---|---|---|
| 1 | Core: external return to the saved snapshot while active did not drop the intent (P0); 4 further P2 semantics gaps | Independent core review (round 1) | Controller branch ordering fixed; per-field confirm; preselection field; snapshot kept on SET during open restore; eqForeign durable | Re-review: all repairs verified; oracle byte-exact | core repair (f8a72ed series) |
| 2 | Core: DUP after foreign attenuation change could trigger an unsolicited restore write (P1-A); eqForeign never reset on own EQ re-assert (P1-B) | Independent core review (re-review) | post-landing branch gated on cancelled own write; duplicate no-op guard; eqForeign cleared on confirmed own EQ | Final sign-off PASS; 13/13 semantics tests; oracle unchanged | f8a72ed |
| 3 | Sim session had no durable snapshot → reconnect did not restore M (U13 expectation) | U-test wave | Sim-scoped durable persistence in the separate `klangraum_sim` namespace | U13 strict-asserted: M-restore incl. EQ, no activation write | cd7a4bf |
| 4 | Slider kept a stale local draft after external OFF (U15) | U-test wave | Draft cleared via LaunchedEffect on the externally observed level | U15 asserts cleared display | cd7a4bf |
| 5 | `requestedLevel` never cleared after confirmation → status stuck "wird gesetzt" (U02) | U-test wave | Missing assignment added in syncFromController | U02 asserts requested=null + confirmed | cd7a4bf |
| 6 | Custom-EQ reset was draft-only although an applied custom EQ must revert on the device (U05) | U-test wave + contract review | Contract amendment: reset of an APPLIED custom EQ restores the session baseline EQ with read-back; draft-only otherwise | U05 asserts the real device write; amendment documented in APP-CONTRACT.md | cd7a4bf |
| 7 | Diagnostics export went to internal storage, not user-accessible (U23) | U-test wave | Export to app-specific EXTERNAL files dir with honest fallback message; redaction unchanged | U23 asserts external path + redaction | cd7a4bf |
| 8 | Tile dialog crashed (`ViewTreeLifecycleOwner not found from ComposeView`) when opened from real QS | External E-wave (E3) | ComponentDialog with a real dialog-scoped LifecycleRegistry + ViewModelStore; locked-guard unchanged | External re-verification: dialog opens, operable, no crash; off-tile honest states; 24/24+49/49 | 82dd6d8 |
| 9 | EQ-consent request from inside the tile dialog could throw BadTokenException (dialog-from-dialog) | External E-wave (V8 logcat) | Consent is given IN THE APP only: tile dialog gates EQ actions (disabled + honest hint), no nested dialog | Fix compiled; U22 reachability re-run in the wave; documented in report | 8140ab1 |
| 10 | Tile dialog visual defects at 320dp/fontScale 1.5/dark: mid-word title break, mixed night palette, low-contrast status text, chip clipping, "A…" ellipsis | Visual acceptance (canary-verified seeing instance) | Fix round in the dialog path (title wrap, correct night uiMode for the Compose content, contrast roles, scroll-from-top, no one-char ellipsis) | Re-shot + re-verification documented in the visual fix report | (see fix round commit) |
| 11 | Two review seats (DeepSeek v4.1 Flash Nautilus) produced no output at all in this runtime | Operations | Routing deviation to the complex-review seat (China-Deepseek-v4-pro), logged in ADVISORY_LOG + usage ledger | Review completed there (PASS) | — (log) |
| 12 | First multimodal-looker instance was image-blind in this harness | Vision canary governance | Honest BLOCKED record (no fabricated visual claims); canary probe built and GLM5.4 independently verified as seeing; visual acceptance redone on GLM5.4 | All 8 shots re-verified by the seeing instance | 8a747d6, 6327bcb |

**Mutation runs (defect-detection sensitivity, not defects):** all six mutations M1–M6 were
detected by the U-suite with the expected subject-specific failures (U02; U08+U11; U13; U06;
U04; U17) and green original controls before and after — the tests notice deliberately
injected faults (results: `tools/mutation/results/`, commit 8a747d6).
