# R04 — Product facts: QC Ultra Earbuds (2nd gen): Aware mode, transparency levels, ActiveSense, device-EQ scope

**Source analyzed:** `docs/research/sources/bose/qcue2-product.html` (550,822 bytes, bose.de product page, fetched by orchestrator **2026-12-16T23:33:00Z**, per `docs/research/sources/FETCHES.md`).
**Page identity (from the file itself):** canonical `<link rel="canonical" href="https://www.bose.de/p/earbuds/bose-quietcomfort-ultra-earbuds-2nd-gen/QCUE2-HEADPHONEIN.html"/>` (line 25); og:title "Bose QuietComfort Ultra Earbuds (2.&nbsp;Gen.) | Noise-Cancelling, Bluetooth" (line 31); product-id `QCUE2-HEADPHONEIN`, variant `QCUE2-HEADPHONEIN-DSGLD-WW`, item_name "Bose QuietComfort Ultra Earbuds (2. Gen.)" (line 9464). The page is server-rendered German (FAQ JSON-LD lines 503–600 + rendered FAQ lines ~7200–7470). All line numbers below refer to this file. Fetch URL per RECHERCHE.md start point: `https://www.bose.de/p/in-ear/bose-quietcomfort-ultra-earbuds-2nd-gen/QCUE2-HEADPHONEIN-DSGLD-WW.html`; the file's self-declared canonical is the QCUE2-HEADPHONEIN URL above.

## (a) Product facts: aware mode behavior, adjustable awareness levels, ActiveSense

1. **Three listening modes, named (documented):** FAQ answer (lines 566, 7412) — press-and-hold shortcut cycles "zwischen den drei Hörmodi": "Quiet-Modus (vollständiges Noise-Cancelling)", "Aware-Modus (vollständige Transparenz, um Umgebungsgeräusche zu hören)", "Immersion-Modus (vollständiges Noise-Cancelling mit 360-Grad-Sound)". Comparison table attributes confirm for QCUE2-HEADPHONEIN: "Mehrere Hörmodi → Quiet, Aware, Immersion" (lines 9787–9790). **Caution:** the second comparison block "Quiet, Aware, ANC-Einstellungen aus" (line 10295) belongs to the **Bose QuietComfort Earbuds** (product-id `QCEARB24-HEADPHONEIN`, line 9887), a different product — do not attribute to QCUE2.
2. **Aware mode behavior (documented, marketing section):** "Im Quiet-Modus genießen Sie Ihre Musik ohne störende Umgebungsgeräusche. Im Aware-Modus können Sie Ihre Umgebung wahrnehmen, während die ActiveSense-Technologie störende Lärmspitzen weiterhin sanft ausgleicht." (line 8322; Sie-form editorial copy — marketing register, not support spec).
3. **Adjustable awareness levels — NOT documented.** No number of discrete awareness levels, no level names, no slider description appear anywhere in the file. Closest statements: "Mit der Bose App kannst du zusätzliche Modi erstellen und ungewünschte Modi entfernen." (lines 566, 7412, FAQ) and app-marketing copy "Erstelle individuelle Hörmodi mit deiner bevorzugten Noise-Cancelling-Stufe" (line 8859; mixed du/Sie register, marketing). This implies custom modes with a chosen noise-cancelling level exist, but **the page names neither count, names, range, nor resolution** of any awareness/NC-level scale. → OPEN: needs the Bose app docs / support article.
4. **ActiveSense (documented, FAQ):** "ActiveSense ist eine Art adaptiver Aware-Modus, der auf sehr laute Außengeräusche lauscht und während dieser Geräusche selektiv kurzzeitig das Noise-Cancelling anwendet. Auf diese Weise kannst du deine Umgebung wahrnehmen, ohne dass deine Musik durch Unterbrechungen wie vorbeifahrende Fahrzeuge oder laute Motorengeräusche von Geräten wie einer Kaffeemühle oder einem Mixer übertönt wird. Durch dieses Update von ActiveSense wird das Hörerlebnis so optimiert, dass man es kaum noch wahrnimmt, wenn zwischen verschiedenen Noise-Cancelling-Stufen gewechselt wird. Dies trägt zu einem deutlich geschmeidigeren adaptiven Aware-Modus bei. ActiveSense kann in den Einstellungen des Aware-Modus aktiviert oder deaktiviert werden." (lines 534 and 7296, identical JSON-LD + rendered FAQ). **Reading:** ActiveSense's *intervention* is automatic (listens for loud outside noises, briefly applies NC); its *use* is a **user-settable on/off toggle** ("kann … aktiviert oder deaktiviert werden") within the Aware-mode settings. Also: 2nd gen advertises "Verbesserte ActiveSense (adaptive Noise-Cancelling)-Technologie" vs the 1st-gen Ultra Earbuds (lines 510, 7209).
5. **ANC mechanism (documented, FAQ):** passive (silicone seal, "ähnlich dem Tragen von Ohrstöpseln") + active with "Mikrofonen im Inneren und außerhalb der Earbuds", "erfasst Geräusche in fast jeder Umgebung und misst, vergleicht und reagiert … um ein entsprechendes Gegensignal zu erzeugen" (lines 558, 7383). CustomTune: "passt Klang und Geräuschunterdrückung an die Form Ihrer Ohren an" (line 9044); calibrates "Audiowiedergabe" per ear via welcome tone (lines 550, 7354). Spec table: "Mikrofone → integriertes Mikrofon" (lines 7051–7052) — no mic count given.

## (b) What the device EQ affects — documented vs. not documented

**Everything the page documents about the EQ (complete inventory, exactly two statements):**
1. "…greife auf die anpassbaren EQ-Einstellungen zu…" — Bose App marketing copy, line 8859 ("adjustable EQ settings" in the app; no scope, no bands named, no target signal named).
2. Battery-test footnote, line 10450: "Die Wiedergabelautstärke wurde auf 75 dB eingestellt, der 3-Band-EQ auf null im Quiet-Modus (volles Noise-Cancelling)." (repeated twice for 2nd gen, February 2025 tests) — proves only that a **3-band EQ exists** and was set to zero during playback tests.

**NOT documented anywhere in this source (explicit list):**
- Whether the device EQ affects **music/audio playback**, the **ambient pass-through (Aware path)**, or **both**. Zero statement in either direction.
- The three band names/frequencies, the adjustment range/steps of the 3-band EQ.
- Whether the EQ applies while no music plays (Aware mode without audio) — no statement.
- Any coupling (or explicit non-coupling) between EQ and the aware/ambient microphone path.
- Any measurement of the EQ's acoustic effect (frequency response, gain per band at the eardrum).

## (c) Amplification beyond natural hearing — statements or absence

- **No statement found** on this page that Aware mode amplifies ambient sound beyond natural open-ear hearing, nor any statement denying it. "Verstärkung" does not occur in the file (grep count 0); "lauter" in an awareness context: 0 occurrences.
- The only dB figures in the file are battery-test parameters ("Wiedergabelautstärke 75 dB", "RSSI-Signalstärke von 75 dBm", lines 10450) — playback test conditions, **not** awareness specs.
- No medical/hearing-aid statements, no suitability claims, no disclaimers on this page. (Do **not** infer from this silence that Bose claims or denies amplification — it is simply absent.)
- Awareness is described only as *perceiving* surroundings: "Aware-Modus (vollständige Transparenz, um Umgebungsgeräusche zu hören)" (lines 566, 7412) and "Ihre Umgebung wahrnehmen" (line 8322). "Vollständige Transparenz" is marketing wording, undefined acoustically.

## (d) Differentiation: more transparency vs. gain above natural level — and the acoustic measurement gap

- **Documented:** more transparency in the Bose model = **less noise cancelling on the ambient path** (perceive surroundings instead of blocking them); ActiveSense temporarily re-adds NC during loud peaks (lines 534, 8322). The page never frames Aware mode as amplification/gain.
- **Not documented:** whether any level of the awareness scale (if such a scale exists, see a-3) produces an ambient level **louder than open-ear natural hearing** (i.e., positive gain on the pass-through path). No dB, no SPL, no frequency-response data exists in this source for the Aware path.
- **Acoustic measurement gap (binding for app labelling):** a BLE protocol **register value change (e.g., an awareness/NC level or EQ band value) proves only that a device-internal setting changed** — it proves **no acoustic effect at the eardrum**: no change in attenuation, no change in pass-through gain, no EQ effect on either path. Without acoustic measurement (e.g., ear-simulator/open-ear comparison measurements of the aware path with EQ on/off), the app must label the ambient-path effect of the device EQ as unproven ("Geräte-EQ") and must make **no** dB or amplification claims and **no** hearing-aid suitability claims.

## (e) Claim ledger

| Claim | Source file + line | Provenance | Evidence type | Limits |
|---|---|---|---|---|
| Modes: Quiet / Aware / Immersion (named, 3) | bose/qcue2-product.html L566, L7412, L9787–9790 | FETCHES.md, 2026-12-16T23:33:00Z | exact quote, FAQ + attribute table | FAQ is marketing-register text; no acoustic definition |
| Aware mode = perceive surroundings; ActiveSense smooths peaks | L8322 (editorial) | same | exact quote, marketing section | Sie-form marketing copy |
| ActiveSense = adaptive aware mode, brief NC on loud outside noise | L534, L7296 | same | exact quote, FAQ | no threshold/dB/attack-time spec |
| ActiveSense: user on/off in Aware-mode settings | L534, L7296 ("kann … aktiviert oder deaktiviert werden") | same | exact quote, FAQ | intervention itself automatic; no hysteresis spec |
| App can create/remove listening modes; custom mode = preferred NC level | L566/L7412 (FAQ), L8859 (app marketing) | same | exact quote | no count/names/range of levels — OPEN |
| 3-band EQ exists; "anpassbare EQ-Einstellungen" in app | L10450, L8859 | same | exact quote (battery footnote + marketing) | EQ target path (music vs ambient vs both) NOT documented |
| EQ effect on ambient pass-through | — | — | **absent** | no statement either way |
| Awareness amplification beyond natural hearing | — | — | **absent** | no positive or negative statement; no dB |
| CustomTune adapts sound + NC to ear shape | L550/L7354, L9044 | same | exact quote, FAQ | about playback calibration, not aware path |

**Reachability note:** All statements above come from the single local snapshot `bose/qcue2-product.html`. No other Bose source was fetchable by this seat (read-only, network-blocked); everything beyond that file is marked absent/OPEN, not guessed.

**Additional official sources a network-enabled fetch should capture (URLs unverified candidates — mark unreachable until fetched):**
1. `https://www.bose.com/support/articles/en_us/catalog/product/earbuds/qc_ultra_earbuds_2/awaremode.html` — "Using Aware Mode" support article for QCUE2 (2nd gen): expected to document awareness levels/adjustability.
2. Bose support: "Creating and editing custom modes in the Bose app" (search: `site:bose.com custom listening modes quiet comfort ultra earbuds 2`).
3. Bose support: "Adjusting the EQ in the Bose app" / 3-band EQ article (search: `site:bose.com 3-band EQ Bose app`).
4. Bose Community/engineering statements on ActiveSense thresholds (search: `Bose Community ActiveSense aware mode threshold`).
5. bose.com (EN) product page variant for cross-check of wording: `https://www.bose.com/p/earbuds/bose-quietcomfort-ultra-earbuds-2nd-gen/QCUE2-HEADPHONEIN.html`.
