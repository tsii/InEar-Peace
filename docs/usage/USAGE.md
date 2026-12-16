# Klangraum Süd — Usage Ledger (requests per agent and model)

> Per client brief. Values the runtime reports are recorded; everything else is `n. v.` —
> no estimates, no invented zeros. A model change creates its own row. Only project-related
> calls count. Data source: conversation runtime spawn/result notifications; billing cutoff:
> last notification before the final report (the final answer itself may be billed only after
> emission — if so, this is stated in the final report).

## 1. Per agent and actually used model

| Agent / group | Provider and model | Calls | Input total | of which cached | Input new | Cache write | Decode / output | Total |
|---|---|---|---|---|---|---|---|---|
| Orchestrator (this conversation) | (platform-assigned; not reported) | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. |
| WS3 core implementer | my/work-sipgate-coding-pro (thinking: high) | n. v. | 60.3 k | n. v. | n. v. | n. v. | 69.5 k | 129.8 k |
| Research R1 (BLE protocol) | (runtime default) | n. v. | pending | n. v. | n. v. | n. v. | pending | — |
| Research R2 (BMAP commands) | (runtime default) | n. v. | pending | n. v. | n. v. | n. v. | pending | — |
| Research R3 (Android platform) | (runtime default) | n. v. | pending | n. v. | n. v. | n. v. | pending | — |
| Research R4 (product/aware) | (runtime default) | n. v. | pending | n. v. | n. v. | n. v. | pending | — |
| WS5a UI (visual seat) | my/China-GLM5.4 | n. v. | pending | n. v. | n. v. | n. v. | pending | — |
| WS5b app shell | sipgate/Amazon-FMR/Ergo | n. v. | pending | n. v. | n. v. | n. v. | pending | — |
| WS5c simulator + diagnostics | sipgate/Amazon-FMR/Ergo | n. v. | pending | n. v. | n. v. | n. v. | pending | — |
| Core review | my/work-deepseek-ai-deepseek-v4.1-flash-1214-nautilus | n. v. | pending | n. v. | n. v. | n. v. | pending | — |

## 2. Per model across all agents

| Provider and model | Calls | Input total | of which cached | Input new | Cache write | Decode / output | Total |
|---|---|---|---|---|---|---|---|
| my/work-sipgate-coding-pro (WS3) | n. v. | 60.3 k | n. v. | n. v. | n. v. | 69.5 k | 129.8 k |
| (further models: pending result reports) | | | | | | | |

## 3. Grand total

| Group | Calls | Input total | of which cached | Input new | Cache write | Decode / output | Total |
|---|---|---|---|---|---|---|---|
| All project agents (reported so far) | n. v. | 60.3 k (partial sum) | n. v. | n. v. | n. v. | 69.5 k (partial sum) | 129.8 k (partial sum) |

## Notes

- **Routing note (logged in docs/ADVISORY_LOG.md):** the WS3 implement seat was started on the
  runtime's default route (`my/work-sipgate-coding-pro:high`) instead of the mapped
  `sipgate/Amazon-FMR/Ergo`. The result passed its objective acceptance (78-line trace byte-exact,
  pinned SHA, 6/6 tests). Running agents are never re-badged; later spawns pass the model
  explicitly.
- Sub-agent totals are appended from result notifications as agents complete.
