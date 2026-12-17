# Klangraum Süd — Measurements (time & usage)

> Mandatory self-reporting per client brief §"Verbrauch und Zeit". Machine-readable mirror:
> `docs/measurements.json`. Usage per agent/model: `docs/usage/USAGE.md`.

## Wall time

| Milestone | UTC | Elapsed (HH:MM:SS) |
|---|---|---|
| Project start (first project prompt processed) | 2026-12-16T22:03:02Z | 00:00:00 |
| First installable APK (skeleton build) | 2026-12-16T22:15:00Z (±1 min, job-log time) | 00:11:58 |
| Core acceptance (K01–K12 trace byte-exact, SHA match) | 2026-12-16T22:36:00Z | 00:32:58 |
| First full acceptance (all gates green on final code) | 2026-12-17T08:40:00Z | 10:36:58 |
| Delivery 1 (strict STARTTLS; failed at cert verification, 3 attempts) | 2026-12-17T08:40–08:42 | 10:37–10:39 |
| Delivery 2 (client instruction: sender lab@ii.de; plaintext fallback after logged STARTTLS-verification failure) — **DELIVERED**, `250 2.0.0 Ok: queued as A5959838822` | 2026-12-17T09:13:39Z | 11:10:37 |
| Project end (final report emitted) | 2026-12-17T09:02:15Z | 10:59:13 |

Budget: 840 minutes (14 h) wall time. Used at project end: 10:59:13 (659 min = 78.5 % of the 840-min budget).
Parallel agents extend wall time only by actually elapsed time; agent runtimes were NOT added.

## Measurement provenance and limits

- Times from `date -u` / job logs in the build container (UTC).
- Token/request statistics: the runtime reports per-subagent cumulative totals (input/output)
  in result notifications; these are recorded in `docs/usage/USAGE.md`. Per-request splits,
  cache values, call counts and the orchestrator conversation itself are NOT itemized by the
  runtime → reported as `n. v.` — no estimates, no invented zeros.
- The mutation runs and all shell/build work (adb, gradle invocations, mail sending) consume
  no subagent tokens; they ran under the orchestrator's own session (not itemized → n. v.).
- Billing cutoff: last runtime notification before the final report. The final answer itself
  is billed only after emission — the closing numbers therefore exclude the final report turn.
