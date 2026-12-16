# Klangraum Süd — Measurements (time & usage)

> Mandatory self-reporting per client brief §"Verbrauch und Zeit". Machine-readable mirror:
> `docs/measurements.json`. Usage per agent/model: `docs/usage/USAGE.md`.

## Wall time

| Milestone | UTC | Elapsed (HH:MM:SS) |
|---|---|---|
| Project start (first project prompt processed) | 2026-12-16T22:03:02Z | 00:00:00 |
| First installable APK (app-debug.apk, skeleton build) | 2026-12-16T22:15:00Z (±1 min, job-log time) | 00:11:58 |
| Core acceptance (K01–K12 trace byte-exact, SHA match) | 2026-12-16T22:36:00Z | 00:32:58 |
| First complete acceptance | *(pending)* | — |
| Project end (final report sent) | *(pending)* | — |

Budget: 840 minutes (14 h) wall time. Parallel agents extend wall time only by actually elapsed time.

## Measurement provenance and limits

- Times from `date -u` / job logs in the build container (UTC).
- Token/request statistics: the runtime reports per-subagent totals (input/output) in result
  notifications; these are recorded in `docs/usage/USAGE.md`. Anything the runtime does not
  itemize (per-request splits, cache hits, calls, orchestrator conversation itself) is reported
  as **n. v.** (not available). No estimates, no invented zeros.
- Billing cutoff: last runtime notification before the final report. If the final answer itself is
  billed only after emission, that fact is stated in the final report.
