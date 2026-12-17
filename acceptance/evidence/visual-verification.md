# Visual verification V1–V8 — PERFORMED (canary-verified seeing instance)

Date: 2026-12-17 (UTC). Seat: GLM5.4 multimodal-looker, independently verified to
see (canary `canary-vision-test.png` described correctly before dispatch).
Project root `/home/dev/Klangraum-Legacy/klangraum-sued`. This record **replaces**
the earlier BLOCKED record (honest note at the bottom).

## Method

Every PNG below was opened with the image-reading tool and its pixels were actually
displayed to this instance (all eight reported `original 1080x2400`). Each finding is
grounded only in what was visible. German strings are quoted as read from pixels.
No UI-tree XML was used as a substitute. Hashes are from
`acceptance/evidence/screenshot-sha256.txt` and `rerun-screenshot-sha256.txt`.
Theme distribution seen: dark = V1, V3, V5, V7, V8 (system); light = V2, V4, V6.

## Overall verdict

| ID | File (acceptance/evidence/…) | SHA-256 (prefix) | Theme | V-content present? | Verdict |
|---|---|---|---|---|---|
| V1 | `v1-off-sprache-sim-dark.png` | `3ba83013…` | Dark | Yes | **FULFILLED** |
| V2 | `v2-permission-light.png` | `2702e24e…` | Light | Yes | **FULFILLED** (system dialog is English) |
| V3 | `v3-active-level6-sprache-dark.png` | `73e559fe…` | Dark | Yes | **FULFILLED** |
| V4 | `v4-custom-eq-edit-light.png` | `6288bd67…` | Light | Yes | **FULFILLED** |
| V5 | `v5-both-real-tiles-qs-dark.png` | `bd8a7c21…` | Dark | Yes — both tiles | **FULFILLED** (system-tile clipping flagged) |
| V6 | `v6-slider-dialog-rerun-light.png` | `0e79671f…` | Light | Yes — dialog over Settings | **FULFILLED** (title mid-word break) |
| V7 | `v7-restore-error-main-dark.png` | `8aaf3d19…` | Dark | Yes | **FULFILLED** |
| V8 | `v8-narrow-large-font-rerun-dark.png` | `377f79a2…` | Dark system, light dialog surface | Yes — but with defects | **PRESENT WITH DEFECTS** (contrast, title break, clipped chip row) |

Nothing required by V1–V7 is missing from the pixels. V8 shows the required narrow /
large-font dialog state but is not a clean pass (details below).

## Per-screenshot findings

### V1 — `acceptance/evidence/v1-off-sprache-sim-dark.png` (seen)

- (a) Composition top→bottom: status bar `4:03`; blue banner with flask icon
  `Simulation – keine Verbindung zu echten Geräten`; header `Klangraum Süd` (wave
  icon left, diagnostics magnifier icon right); `Gerät: Simulation`; amber info
  icon with `Simulation · Verbunden · Aus angefordert · Gerätestatus unbekannt`;
  card `Umgebung` with oversized `Aus`, filled amber pill `Aus` (power icon),
  `Musik wie zuvor`, slider at position 0 with scale
  `Aus wenig · 1 2 3 4 5 6 7 8 9 10 · viel`; buttons `Stufe senken` (disabled,
  grey) and `Stufe erhöhen` (teal, outlined); card `Geräte-EQ` with amber disclaimer
  `Geräte-EQ: Es ist nicht belegt, dass diese Einstellung die Umgebungswiedergabe
  ändert. Sie kann deine Musikwiedergabe ändern.`; radio rows `Neutral 0 / 0 / 0 —
  Standard – nichts verändert` (unselected) and `Sprache −2 / +2 / +1 — Stimmen
  klarer, weniger Bass – gut für Gespräche` (selected: amber border, filled radio).
- (b) Dark theme. (c) High contrast (light text on near-black; teal/amber accents);
  only the intentionally disabled `Stufe senken` is dimmed.
- (d) No clipping/overlap. The status line wraps to two lines; the lower edge of the
  view is a normal scroll cut (card continues below).
- (e) No notifications, no device identifiers. Status bar shows clock `4:03` plus a
  small square-outline system icon whose meaning is not determinable from pixels.
- (f) Off state + personal profile + simulation: **present** (`Aus`, `Musik wie
  zuvor`, `Gerät: Simulation`, `Sprache` selected).

### V2 — `acceptance/evidence/v2-permission-light.png` (seen)

- (a) App screen under a grey scrim: header `Klangraum Süd`, heading `Verbindung`,
  `Kein Gerät ausgewählt`, red icon `Berechtigung fehlt`, body `Die Berechtigung
  „Geräte in der Nähe verbinden" fehlt. Ohne sie darf die App nicht mit deinen
  Earbuds sprechen.` (last line partly behind the dialog), a dark teal two-line
  button of which only `Fe`/`yo` remain visible beside the dialog. Centred SystemUI
  dialog with blue diamond icon and English text `Allow Klangraum Süd to find,
  connect to, and determine the relative position of nearby devices?`, buttons
  `Allow` and `Don't allow`.
- (b) Light theme (app screen and dialog). (c) Good contrast; scrim-dimmed text is
  still legible.
- (d) No clipping; the button/text fragments are occluded by the dialog (expected).
- (e) No notifications, no device identifiers. Clock `4:02` with the same small
  square-outline system icon as V1.
- (f) Missing-permission / first-connection state: **present**. Note: the permission
  dialog itself is in English (emulator system locale); the app strings are German.

### V3 — `acceptance/evidence/v3-active-level6-sprache-dark.png` (seen)

- (a) As V1 but active: green check with `Simulation · Verbunden · Stufe 6
  bestätigt`; card `Umgebung` showing `6` and `von 10`; amber pill `Aus`; slider
  thumb at 6 with teal fill up to 6; both `Stufe senken` and `Stufe erhöhen` enabled
  (teal outlined); `Geräte-EQ` card with the same disclaimer; `Neutral 0 / 0 / 0`
  unselected, `Sprache −2 / +2 / +1` selected (amber). A third card starts at the
  lower edge (scroll cut).
- (b) Dark. (c) High contrast, clearly readable. (d) No clipping/overlap.
- (e) No notifications, no device identifiers; clock `4:05`, square-outline icon.
- (f) Active state with `Sprache`: **present** (`Stufe 6 bestätigt`, Sprache selected).

### V4 — `acceptance/evidence/v4-custom-eq-edit-light.png` (seen)

- (a) Scrolled view: radio row `Sanfte Höhen 0 / 0 / −2 — Nimmt scharfe Höhen und
  Zischen zurück` (unselected); outlined pill `Eigener EQ (Entwurf)` with grid icon;
  note `Der Entwurf wird gespeichert und nicht automatisch aktiviert.`; sub-label
  `Bass / Mitten / Höhen`; three sliders `Bass`, `Mitten`, `Höhen`, each with value
  `0` on the right and thumb centred (teal left half, pale-amber dotted right half);
  text link `Entwurf zurücksetzen`; outlined button `Eigenen EQ aktivieren`; card
  `Informationen` with `Stufe 1 bis 10: wenig bis viel Umgebungsklang. „Aus" beendet
  die App-Steuerung – deine Earbuds kehren zum vorherigen Musikzustand zurück.` and
  `Die Medienlautstärke wird von der App nie verändert.`; outlined button `Kacheln
  für die Schnelleinstellungen`.
- (b) Light theme (pale blue banner `Simulation – keine Verbindung zu echten
  Geräten`). (c) Good contrast; the small grey `Bass / Mitten / Höhen` sub-label is
  lighter but legible.
- (d) The `Sanfte Höhen` card's top border is cut by the banner — a scroll-position
  cut, not a layout defect. No overlap.
- (e) No notifications, no device identifiers; clock `4:05`, square-outline icon.
- (f) Custom EQ view: **present**.

### V5 — `acceptance/evidence/v5-both-real-tiles-qs-dark.png` (seen)

- (a) Real SystemUI quick settings on black: large clock `4:10`, date `Thu, Dec 17`,
  carrier slot `T-Mobile`, right icons Wi-Fi / signal / charging battery `100%`; a
  light-blue pill with a settings gear at its right end and a short grey stub
  (SystemUI header element); tile row 1: grey system tile (shield icon) with visibly
  clipped text `acy` / `Securit` / `Check status` and chevron; dark tile with the
  app glyph `0/10 · Aus S` and chevron; tile row 2: dark tile with the app glyph
  `Umgebung S` and chevron; page dots (third of three active); pencil (edit) icon
  bottom-right; three round buttons (account, settings, power highlighted).
- (b) Dark. (c) Good contrast (white on black/dark grey).
- (d) Two SystemUI artefacts, not app content: the system `Privacy/Security` tile
  label is clipped on both sides; very faint ghost text (`Sound & vibration`, `Media,
  Calls…`) is visible near the bottom edge under the round buttons. The two Klangraum
  tiles are complete and unclipped.
- (e) No notification cards. No device identifier. Flagged for the board: the carrier
  slot reads `T-Mobile` (the emulator's virtual-SIM carrier string — a real-world
  brand string, though not a device identifier) and the system date is English.
- (f) BOTH real tiles in the system QS: **present** (`0/10 · Aus S`, `Umgebung S`).

### V6 — `acceptance/evidence/v6-slider-dialog-rerun-light.png` (seen)

- (a) Dialog card over a dimmed Android Settings screen (partly visible: large
  `Se…`, search bar, left icon rail, account icon top-right, `40% used - 4.77 GB
  free`, `Sound & vibration`, `Volume, haptics, Do Not Disturb`). Dialog content:
  wave icon; title broken mid-word as `Umgebu` / `ng S`; chip `Simulation`; close
  `×`; `Gerät: Simulation`; green check `Simulation · Verbunden · Stufe 7 bestätigt`;
  `7`, `von 10`; amber pill `Aus`; slider at 7 with scale `Aus wenig 1 … 10 viel`;
  outlined `−` and `+` buttons; section `Geräte-EQ` with chips `Neutral` (outlined),
  `Sprache` (selected, amber), `Weniger Dröhnen` (two lines), `Sanfte Höhen`;
  disclaimer `Geräte-EQ: Es ist nicht belegt, dass diese Einstellung die
  Umgebungswiedergabe ändert. Sie kann deine Musikwiedergabe ändern.`
- (b) Light theme (dialog and background). (c) Good contrast; all controls legible.
- (d) One readability finding: the title `Umgebung S` is wrapped mid-word into two
  lines because the chip and close button take the row's width. No other clipping;
  the dialog fits the screen.
- (e) No notifications, no device identifiers. Clock `5:11` with a small shield
  system icon next to it (meaning not determinable from pixels).
- (f) Slider dialog over another (non-Klangraum) view: **present**.

### V7 — `acceptance/evidence/v7-restore-error-main-dark.png` (seen)

- (a) Status bar `4:19`; banner `Simulation – keine Verbindung zu echten Geräten`;
  header `Klangraum Süd`; `Gerät: Simulation`; red outlined icon with `Simulation ·
  Verbunden · Aus · Rückkehr offen`; red banner card: `Aus · Rückkehr offen`,
  `Die Rückkehr zum vorherigen Musikzustand ist nicht abgeschlossen. Tippe auf
  „Erneut versuchen".`, teal pill `Erneut versuchen`; card `Umgebung` with `Aus`,
  amber pill `Aus`, `Musik wie zuvor`, slider at 0, `Stufe senken` (disabled),
  `Stufe erhöhen`; card `Geräte-EQ` with the amber disclaimer (box reaches the lower
  scroll edge; text complete).
- (b) Dark. (c) High contrast; white-on-red banner and dark-on-teal button read well.
- (d) No clipping/overlap; status line wraps to two lines.
- (e) No notifications, no device identifiers; square-outline status icon as V1.
- (f) Restore-error state: **present** (`Aus · Rückkehr offen`, `Erneut versuchen`).

### V8 — `acceptance/evidence/v8-narrow-large-font-rerun-dark.png` (seen)

- (a) Black background with dimmed Settings text (`Notification history`,
  `conversations`) behind a dialog card. Status bar `5:12`, white on black.
  Dialog content: title broken mid-word over three lines `Umg` / `ebun` / `g S`;
  dark-blue chip `Simulation`; close `×`; `Gerät: Simulation`; status line
  `Simulation · Verbunden · Stufe 7 bestätigt` in very faint grey; `7`, `von 10`
  (faint); dark-amber pill `Aus`; slider at 7 (teal active part, dark-amber
  remainder); scale left label ellipsized to `A…`, numerals `1 … 10` faint;
  `wenig` / `viel` faint; outlined `−` and `+` buttons with pale glyphs; section
  `Geräte-EQ`; chips `Neutral` (outlined, faint label) and `Sprache` (selected,
  dark amber with light text).
- (b) System in dark mode; the dialog surface and primary text are rendered in
  light colours while accent components (Aus pill, Sprache chip, Simulation chip,
  inactive slider track) use dark variants — a visibly mixed palette.
- (c) **Contrast defect:** status line, `von 10`, scale numerals, `wenig`/`viel` and
  the `Neutral` label are light grey on the light surface and are barely legible.
- (d) **Clipping:** the first chip row's bottom edge is flush with the dialog's lower
  edge (chip bottoms cut); `Weniger Dröhnen`, `Sanfte Höhen` and the disclaimer seen
  in V6 are below the fold and not visible. Whether the dialog scrolls cannot be
  told from the pixels. Title mid-word break and `A…` ellipsis as noted.
- (e) No notifications, no device identifiers. Clock `5:12` with the small shield
  system icon.
- (f) Narrow + large-font state is **captured** and the close button, level, slider,
  ± controls and first chip row are visible, but the shot shows readability,
  contrast and clipping defects.

## Cross-cutting observations

1. All app strings are German in every shot; only system surfaces (V2 permission
   dialog, V5 quick settings) are English — emulator system locale, not an app defect.
2. No foreign notifications and no real device identifiers in any of the eight. The
   only real-world string is the emulator carrier label `T-Mobile` in V5.
3. Status-bar companion icons (square outline in V1–V4/V7, shield in V6/V8) are
   system icons; their meaning is not inferred here.
4. Open visual findings for the board: (i) V8 low-contrast secondary text and mixed
   light/dark palette in the tile dialog; (ii) dialog title breaks mid-word at
   normal font (V6) and severely at large font (V8); (iii) V8 chip row clipped at
   the dialog bottom; (iv) `Aus` scale label ellipsized in V8.

## Honest note — attempt #1 was BLOCKED

A first multimodal-looker instance could not receive image payloads
(`tool image omitted: model does not support images`) and wrote the previous
version of this file as **BLOCKED** with no visual claims. That was the correct,
honest behaviour for an image-blind instance. The present instance was
canary-verified to see before dispatch, opened all eight final PNGs named above,
and replaced the record with the pixel-grounded findings in this file.
