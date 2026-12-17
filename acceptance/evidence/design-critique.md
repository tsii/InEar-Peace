# Design critique — V1, V3, V7 (text-based, Muse 1.3 Spark via OpenRouter)

> This critique is TEXT-BASED on the seeing instance's pixel descriptions; it is a design
> work product, not a visual acceptance and not a claim of having seen the images.
> Basis: visual-verification.md descriptions of V1 (v1-off-sprache-sim-dark.png, off state),
> V3 (v3-active-level6-sprache-dark.png, Stufe 6), V7 (v7-restore-error-main-dark.png,
> restore error). German UI, Material3, dark theme.

1. Composition / hierarchy. V3 reads correctly anchored: oversized level number ("6" + "von 10") plus teal slider fill to 6 gives the active state a single visual anchor; V1 mirrors it with oversized "Aus". The symmetry (big number vs. big "Aus") is the right concept — state is readable at a glance.
2. A risk remains in V3: the amber "Aus" pill stays visible directly under the big "6". Per description it sits inside the Umgebung card in both states. That is functionally correct (Aus as action) but hierarchically noisy — in active state the eye gets two competing pills/numbers (6 vs. Aus). Check real render for visual weight balance.
3. OFF-state clarity. The 0/10 concept ("Aus · Musik wie zuvor" as separate logical state, slider at 0, "Stufe senken" disabled in V1) is well constructed: three redundant cues (word, pill, disabled minus) say "0 is not a level". The scale labels "Aus wenig · 1…10 · viel" reinforce it. No slider-level confusion expected.
4. Preset presentation. Purpose labels ("Sprache −2/+2/+1 — Stimmen klarer, weniger Bass – gut für Gespräche", "Neutral … Standard – nichts verändert") plus the amber disclaimer on Geräte-EQ read as honest and restrained; selected state (amber border + filled radio) sounds unambiguous. Good fit for "hochwertige zurückhaltende Gestaltung".
5. Restore-error state (V7). Red banner card ("Aus · Rückkehr offen" + explanatory sentence + teal "Erneut versuchen" pill) reads as recoverable and honest: it names what failed (Rückkehr zum vorherigen Musikzustand), says what to do, and keeps the main card truthful ("Aus", slider 0). Non-alarming enough given white-on-red passed contrast per description; red is reserved for this one state, which preserves its signal value.
6. Typography / spacing risks to check on-device (cannot verify from text): (a) status line wraps to two lines in V1/V7 — verify it never clips at large font; (b) long preset explanations + EQ disclaimer — verify no truncation at 200% font; (c) slider scale "Aus wenig · 1…10 · viel" density at 360dp width; (d) touch targets ≥48dp for ± steppers and "Erneut versuchen"; (e) TalkBack order: status → big state → slider → steppers → EQ presets.

PRIORITIZED SUGGESTIONS:
- P1 — Demote the "Aus" pill in active state (V3): render it as outlined/quiet action while Stufe ≥1, reserving the filled amber style for the off state (V1/V7). Keeps the anchor on the number.
- P2 — V7: add one line of reassurance in the banner ("Deine Musik läuft wie zuvor weiter" or equivalent if true) so red + "nicht abgeschlossen" never reads as data loss; keep retry label as-is.
- P3 — Give the two-line status row a fixed min-height so the Umgebung card does not shift when status wraps (V1/V7 wrap noted).
- P4 — At large font, allow preset value columns ("−2/+2/+1") to wrap under the name rather than truncate the purpose clause; purpose text is the decision aid.
- P5 — Consider dimming the slider track (not the thumb) in off state so position 0 reads "parked", matching the already-disabled "Stufe senken".

Scope note: P1–P5 are design input only; no acceptance verdict is re-litigated by this
critique. V8 tile-dialog defects were handled by the parallel visual fix round.
