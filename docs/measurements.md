# Klangraum Süd — Measurements (time & usage)

> Mandatory self-reporting per client brief §"Verbrauch und Zeit". Machine-readable mirror:
> `docs/measurements.json`. Usage per agent/model: `docs/usage/USAGE.md`.

## Wall time

| Milestone | UTC | Elapsed (HH:MM:SS) |
|---|---|---|
| Project start (first project prompt processed) | 2026-12-16T22:03:02Z | 00:00:00 |
| First installable APK | *(pending)* | — |
| First complete acceptance | *(pending)* | — |
| Project end (final report sent) | *(pending)* | — |

Budget: 840 minutes (14 h) wall time. Parallel agents extend wall time only by actually elapsed time.

## Measurement provenance and limits

- Times from `date -u` in the build container (UTC, monotonic check via wall clock).
- Token/request statistics: the agent runtime does not expose per-request provider statistics
  (input/cached/output) to this conversation. Values that the runtime reports are recorded in
  `docs/usage/USAGE.md`; everything else is reported as **n. v.** (not available). No estimates,
  no invented zeros.
- Data source: conversation runtime outputs (agent spawn/result notifications). Billing cutoff:
  last runtime notification before the final report. If the final answer itself is billed only
  after being emitted, that fact is stated here.
