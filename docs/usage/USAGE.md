# Klangraum Süd — Usage Ledger (requests per agent and model)

> Per client brief. Provider statistics per request are **not exposed** by this agent runtime;
> values the runtime does report are recorded here. Missing values are shown as `n. v.` —
> no estimates, no invented zeros. A model change creates its own row. Only project-related
> calls count. Data source: conversation runtime spawn/result notifications; billing cutoff:
  last notification before the final report (the final answer itself may be billed only after
  emission — if so, this is stated in the final report).

## 1. Per agent and actually used model

| Agent / group | Provider and model | Calls | Input total | of which cached | Input new | Cache write | Decode / output | Total |
|---|---|---|---|---|---|---|---|---|
| Orchestrator (this conversation) | sipgate/Amazon-FMR/Ergo | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. |
| Research R1 (BLE protocol) | (runtime default: main conversation model) | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. |
| Research R2 (BMAP commands) | (runtime default: main conversation model) | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. |
| Research R3 (Android platform) | (runtime default: main conversation model) | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. |
| Research R4 (product/aware) | (runtime default: main conversation model) | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. |
| Implement WS3 (core + trace) | (runtime default: main conversation model) | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. |

## 2. Per model across all agents

| Provider and model | Calls | Input total | of which cached | Input new | Cache write | Decode / output | Total |
|---|---|---|---|---|---|---|---|
| sipgate/Amazon-FMR/Ergo (orchestrator + defaults) | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. |

## 3. Grand total

| Group | Calls | Input total | of which cached | Input new | Cache write | Decode / output | Total |
|---|---|---|---|---|---|---|---|
| All project agents | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. | n. v. |

## Notes

- The runtime reports background/compression calls only implicitly (context compaction of this
  conversation is not itemized by the provider here) → `n. v.`
- Sub-agent token counts are added here when the runtime reports them in results.
