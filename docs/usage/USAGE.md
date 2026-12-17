# Klangraum Süd — Usage Ledger (requests per agent and model) — FINAL

> Per client brief. Values the runtime reports are recorded; everything else is `n. v.` —
> no estimates, no invented zeros. A model change creates its own row. Only project-related
> calls count. Data source: conversation runtime result notifications (cumulative per session).
> Billing cutoff: last notification before the final report; the final answer itself is billed
> only after emission (its tokens are therefore not included in these sums).

## 1. Per agent and actually used model

| Agent / group | Provider and model | Calls | Input total | of which cached | Input new | Cache write | Decode / output | Total |
|---|---|---|---|---|---|---|---|---|
| Orchestrator (this conversation, incl. all shell/build/mutation/mail work) | (platform-assigned; not itemized) | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. |
| WS3 core implementer (impl + 2 repair rounds, cumulative) | my/work-sipgate-coding-pro:high | n. v. | 161.0 k | n. v. | n. v. | n. v. | 93.0 k | 254.0 k |
| Research R1 (BLE protocol) | my/work-sipgate-coding-pro:high | n. v. | 108.1 k | n. v. | n. v. | n. v. | 75.8 k | 183.9 k |
| Research R2 (BMAP commands) | my/work-sipgate-coding-pro:high | n. v. | 115.4 k | n. v. | n. v. | n. v. | 33.4 k | 148.8 k |
| Research R3 (Android platform) | my/work-sipgate-coding-pro:high | n. v. | 103.3 k | n. v. | n. v. | n. v. | 35.0 k | 138.3 k |
| Research R4 (product/aware) | my/work-sipgate-coding-pro:high | n. v. | 49.4 k | n. v. | n. v. | n. v. | 17.2 k | 66.6 k |
| WS5a UI (visual seat) | my/China-GLM5.4:high | n. v. | 158.8 k | n. v. | n. v. | n. v. | 119.2 k | 278.0 k |
| WS5b app shell | sipgate/Amazon-FMR/Ergo:high | n. v. | 385.0 k | n. v. | n. v. | n. v. | 275.2 k | 660.2 k |
| WS5c simulator + diagnostics | sipgate/Amazon-FMR/Ergo:high | n. v. | 225.7 k | n. v. | n. v. | n. v. | 143.2 k | 368.9 k |
| WS4 live path (transport/adapter/L-tests) | sipgate/Amazon-FMR/Ergo:high | n. v. | 305.6 k | n. v. | n. v. | n. v. | 184.7 k | 490.3 k |
| Integration seat (wave 1) | sipgate/Amazon-FMR/Ergo:high | n. v. | 131.2 k | n. v. | n. v. | n. v. | 41.0 k | 172.2 k |
| M6 U-test seat | sipgate/Amazon-FMR/Ergo:high | n. v. | 479.1 k | n. v. | n. v. | n. v. | 155.8 k | 634.9 k |
| M6 defect repair wave | sipgate/Amazon-FMR/Ergo:high | n. v. | 395.3 k | n. v. | n. v. | n. v. | 50.0 k | 445.3 k |
| E-flow seat (incl. rerun round) | sipgate/Amazon-FMR/Ergo:high | n. v. | 707.6 k | n. v. | n. v. | n. v. | 119.5 k | 827.1 k |
| Tile-dialog lifecycle fix | sipgate/Amazon-FMR/Ergo:high | n. v. | 219.1 k | n. v. | n. v. | n. v. | 62.5 k | 281.6 k |
| Consent-gate fix (tile dialog) | my/China-GLM5.4:high | n. v. | 42.7 k | n. v. | n. v. | n. v. | 21.0 k | 63.7 k |
| V8 visual fix seat (incl. follow-up) | my/China-GLM5.4:high | n. v. | 238.4 k | n. v. | n. v. | n. v. | 120.1 k | 358.5 k |
| Visual verification (blocked attempt #1, image-blind) | my/work-sipgate-coding-pro:high | n. v. | 19.0 k | n. v. | n. v. | n. v. | 2.2 k | 21.2 k |
| Visual verification (canary-verified, V1–V8) | my/China-GLM5.4:high | n. v. | 66.9 k | n. v. | n. v. | n. v. | 19.7 k | 86.6 k |
| Vision canary probe | my/China-GLM5.4:high | n. v. | 8.6 k | n. v. | n. v. | n. v. | 0.6 k | 9.2 k |
| Design critique (V1/V3/V7, text-based) | openrouter/meta/muse-spark-1.3:high | n. v. | 13.8 k | n. v. | n. v. | n. v. | 2.1 k | 15.9 k |
| Core review attempts 1+2 (no output — failed spawns) | my/work-deepseek-ai-deepseek-v4.1-flash-1214-nautilus | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. |
| Core review (3 rounds, author ≠ reviewer; frozen PASS) | my/China-Deepseek-v4-pro:high | n. v. | 29.9 k | n. v. | n. v. | n. v. | 39.2 k | 69.1 k |

## 2. Per model across all agents

| Provider and model | Calls | Input total | of which cached | Input new | Cache write | Decode / output | Total |
|---|---|---|---|---|---|---|---|
| my/work-sipgate-coding-pro:high (WS3, R1–R4, blocked looker) | n. v. | 556.2 k | n. v. | n. v. | n. v. | 256.6 k | 812.8 k |
| sipgate/Amazon-FMR/Ergo:high (WS4, WS5b, WS5c, integration, U-tests, repair, E-flows, dialog fix) | n. v. | 2848.6 k | n. v. | n. v. | n. v. | 1031.9 k | 3880.5 k |
| my/China-GLM5.4:high (WS5a, consent fix, V8 fix, visual verification, canary) | n. v. | 515.4 k | n. v. | n. v. | n. v. | 280.6 k | 796.0 k |
| my/China-Deepseek-v4-pro:high (core review) | n. v. | 29.9 k | n. v. | n. v. | n. v. | 39.2 k | 69.1 k |
| openrouter/meta/muse-spark-1.3:high (design critique) | n. v. | 13.8 k | n. v. | n. v. | n. v. | 2.1 k | 15.9 k |
| my/work-deepseek-ai-deepseek-v4.1-flash-1214-nautilus (2 failed review spawns) | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. |

## 3. Grand total (subagent seat sums; partial sums — see limits)

| Group | Calls | Input total | of which cached | Input new | Cache write | Decode / output | Total |
|---|---|---|---|---|---|---|---|
| All project subagent seats (runtime-reported) | n. v. | 3963.9 k | n. v. | n. v. | n. v. | 1610.4 k | 5574.3 k |
| Orchestrator conversation + shell/build/mutation/mail work | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. |

**Limits (binding, no estimates):** call counts, per-request splits, cache values and the
orchestrator's own session are not itemized by the runtime → `n. v.`; sums marked above are
PARTIAL sums over runtime-reported seat totals only. Background/compression calls of the
orchestrator conversation are not itemized by the provider here → `n. v.`

## Notes

- **Routing notes (docs/ADVISORY_LOG.md):** (1) WS3 + research seats ran on the runtime
  default `my/work-sipgate-coding-pro` instead of mapped routes; results passed objective
  acceptance; running agents never re-badged; later spawns passed models explicitly. (2) Two
  simple-review spawns on DeepSeek v4.1 Flash Nautilus produced no output; fallback to the
  complex-review seat China-Deepseek-v4-pro (author ≠ reviewer preserved). (3) The runtime's
  multimodal-looker template is image-blind; visual work was redone on canary-verified
  GLM5.4 instances.
