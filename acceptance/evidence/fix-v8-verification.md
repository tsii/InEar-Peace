# Tile-dialog visual fix (fix-v8) — implemented and re-shot on emulator-5570

Date: 2026-12-17 (UTC). Seat: implement subagent (visual seat, image-seeing; every PNG below was
opened and its pixels displayed to this instance). Builds under test: `app-debug.apk` sha256
`f8d2c47ef442e298…afc734d` (fix-v8-10..14) and, for the approved scale-label follow-up,
`83d29f6a437f5059…9aab4da` (fix-v8-15). Method identical to rerun V8:
`wm density 540` (320dp), `font_scale 1.5`, `cmd uimode night yes`; dialog opened from the real
QS tile ("Umgebung S" added with `cmd statusbar add-tile` after the previous test run had
uninstalled the app); state: Simulation · Verbunden · Stufe 7 bestätigt, EQ consent granted.
Display restored afterwards (density 420, font 1.0, night no).

## Root causes (differ from the task's assumption)

1. The Compose colour scheme in the tile dialog **was already dark** in night mode (the dark
   `secondaryContainer`/`tertiaryContainer` accents in V8 prove it). What stayed light was the
   **dialog window background** from the light-only XML theme (`Theme.Material.Light`, no
   `values-night`), and the content was never wrapped in a Material3 `Surface`, so
   `LocalContentColor` fell back to **black** (MainActivity gets it from `Scaffold`).
   Result: black title/labels + dark-scheme grey (`onSurfaceVariant`/`onSurface`) text on a light
   window = the "mixed palette" and the contrast defect (one root cause for defects 2 and 3).
2. The `Simulation` chip and the close button squeezed the weighted title to ~35–56dp; a single
   word ("Umgebung") wider than its line is broken mid-word by the text engine.
3. The "A…" is the left-most **slider scale label** (`ScaleLabels` in
   `ui/components/LevelControls.kt`), not a chip: 11 equal cells in 208dp cannot hold "Aus" at
   16.5sp.

## Fixes (files: `ui/dialog/AmbientDialogContent.kt`, `tiles/AmbientTileService.kt`)

- `AmbientDialogContent` is now rooted in a Material3 `Surface` (`surface`/`onSurface`,
  `shapes.large`) → theme-correct surface, content colour and contrast in both themes for any host.
- `AmbientTileService` re-colours the dialog window background to the same surface colour,
  keeping the theme drawable's insets and `?android:attr/dialogCornerRadius` (removes the 1px
  light hairline of the light window edge in night mode; geometry unchanged — a transparent
  background was tried and rejected because it changes the dialog size).
- Title: icon + title (full remaining width) + close on one row; `Simulation` mark on its own
  row. The title uses `BasicText` + `TextAutoSize.StepBased(11.sp … 22.sp)` on one line, so it
  shrinks instead of breaking mid-word (end-ellipsis only if even 11sp does not fit).

## Evidence (acceptance/evidence/)

| Defect | Before | After |
|---|---|---|
| 1 title break | `v6-slider-dialog-rerun-light.png`, `v8-narrow-large-font-rerun-dark.png` | `fix-v8-13-dialog-light-normal.png` (V6 condition: "Umgebung S" one line), `fix-v8-10-dialog-dark-narrow-largefont.png` (V8 condition: one line) |
| 2 night palette | `v8-…-dark.png` (light surface, dark accents) | `fix-v8-10-…png`, `fix-v8-12-dialog-dark-normal.png`: dark surface, dark accents, no light edge (corner crops inspected at 6×; straight edges transition scrim (11,11,13) → surface (14,21,20) with no intermediate pixel) |
| 3 contrast | status line, "von 10", scale, "Neutral" faint | `fix-v8-10/11/12`: white / light-grey text on #0E1514; light theme unchanged (`fix-v8-13`, `fix-v8-14`) |
| 4a scroll / clipping | first chip row cut at the dialog bottom | `fix-v8-11-dialog-dark-narrow-largefont-scrolled.png` + `.xml`: after one swipe all four chips ("Neutral", "Sprache", "Weniger Dröhnen", "Sanfte Höhen") and the disclaimer are visible; no chip ellipsis. The window height cap is SystemUI's (unchanged); the content scrolls from the top (U22 asserts reachability of every interactive tag). |
| 4b "A…" scale label | `A… 1 2 … 10` | **Fixed** in the approved follow-up (see below): `fix-v8-15-dialog-dark-narrow-largefont.png` shows `Aus 1 2 … 10`; the label is auto-sized to its cell (glyph 74×30 px inside the 78 px cell), numerals/"wenig"/"viel" unchanged. Main screen unaffected: `fix-v8-15-main-light-normal.png`, `fix-v8-15-main-light-largefont.png` (nominal size kept, layout unchanged). |

Bonus: `fix-v8-14-dialog-light-narrow-largefont.png` (light theme at 320dp/1.5).

## Approved follow-up: slider scale label (scope extension to `ui/components/LevelControls.kt`)

`ScaleLabels`: the 11 tick labels are `BasicText` with `TextAutoSize.StepBased(7.sp, 11.sp)`
(`maxFontSize` = the `labelSmall` size), same style/colour/alignment/`maxLines = 1` as before.
Where the label fits at 11 sp nothing changes (main screen at any font scale); where it does not
fit (tile dialog at 320dp / font scale 1.5) it shrinks instead of ellipsizing to "A…".
Re-shot in the V8 condition (`wm density 540`, `font_scale 1.5`, night yes, real QS tile, Stufe 7,
"Sprache" selected): `fix-v8-15-dialog-dark-narrow-largefont.png` (title one line, dark surface,
straight edges scrim (11,11,13) → surface (14,21,20) with no intermediate pixel, no bright pixel
in the top-corner bands) and `fix-v8-15-dialog-dark-narrow-largefont-scrolled.png` (all four preset
chips and the disclaimer reachable). `:app:compileDebugKotlin` + `assembleDebug` green; the
instrumented suite was not re-run for this step (text semantics unchanged; it would also uninstall
the app again).

sha256: see `acceptance/evidence/fix-v8-sha256.txt`.

## Regression check

`ANDROID_SERIAL=emulator-5570 ./gradlew :app:connectedDebugAndroidTest`: 24/24 ok, 0 failed
(`fix-v8-connected-android-test-results.xml`), incl. `u22_schmalerDialogGrosserSchriftAlleAktionenErreichbar`,
`u07`, `u10`. The test run uninstalled the app from the emulator (standard Gradle behaviour).
