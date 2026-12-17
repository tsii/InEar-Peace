# External acceptance E1–E6 — evidence report

Date: 2026-12-17 (UTC). Device: **emulator-5570 only**, AVD `klangraum-sued`, API 35.
APK: `app/build/outputs/apk/debug/app-debug.apk`, SHA-256
`3745a8798e514c3bab58e09f91b4878feeb2e04ef0f7599759ae3aa0b3413b30`
(`acceptance/evidence/e1-apk.sha256`). Driver: `tools/e-flows.sh`. Every adb command used
`-s emulator-5570`; screenshots used `adb exec-out screencap -p`; UI trees used
`uiautomator dump`; all flow actions were external `input`/SystemUI interactions.

## Verdict summary

| Flow | Verdict | Main reason |
|---|---|---|
| E1 | PASS | Fresh install, permission denial, simulator selected in diagnostics, level 6 + Sprache confirmed in main view/diagnostics. |
| E2 | PASS | Only the off tile was added; two direct SystemUI taps, no MainActivity foreground, diagnostics shows off, export has only one off target. |
| E3 | PARTIAL / BLOCKED | Ambient tile added; both tiles visible (V5). The tile dialog crashes on API 35, so 7/Sprache/reopen/retention/off-via-dialog could not be exercised. |
| E4 | PARTIAL / BLOCKED | Persistent-settings disconnect/reconnect, DELAYED_RESPONSE and diagnostics export executed. Ambient surface and ambient/off alternation are blocked by the same dialog crash; off tile exposes no subtitle. |
| E5 | PASS WITH PLATFORM NUANCE | `am kill` really killed PID 17208; no process afterwards. Opening real QS bound the tile services and cold-started PID 17873 before the tap; no MainActivity, honest OFF. |
| E6 | PARTIAL / PASS FOR MAIN+EXPORT | FAILED_RESTORE produced `Aus · Rückkehr offen`, manual retry cleared it, export is redacted. Off tile shows no restore text; ambient tile surface cannot be opened (crash). |

## Per-flow record

### E1 — fresh install, no hardware, simulator, level 6 + Sprache

Start state: no app package (successful uninstall logged), no hardware used.
Steps:
1. `adb -s emulator-5570 uninstall de.klangraum.sued` → `Success`; then plain
   `adb -s emulator-5570 install app/build/outputs/apk/debug/app-debug.apk` → `Success`.
2. Launched via the visible launcher. Tapped **Meine Bose verbinden**; Android
   SystemUI permission dialog appeared. Captured it, then tapped **Don’t allow**.
3. Opened **Diagnose**, consciously enabled the **Simulation** switch. No simulator was
   auto-selected before that action.
4. In the main view selected **Sprache** and granted EQ consent. Captured V1 (off +
   Sprache row visible).
5. Dragged the main-view level slider from 0 to 6. Diagnostics confirmed
   `Stufe – gewünscht: 6 · bestätigt: 6`, `Profil: Sprache`, `Rückkehr offen: nein`.

Target vs actual: met. Simulator connected, level 6 confirmed, Sprache selected.
Evidence:
- `e1-uninstall.txt`, `e1-install.txt`, `e1-apk.sha256`
- `e1-05-permission-dialog.xml` (SystemUI), `v2-permission-light.png`,
  `e1-06-permission-denied.xml` (missing-permission state after denial)
- `e1-08-simulator-on.xml`, `e1-09-main-off.xml`, `e1-12-v1-ready.xml`
- `e1-17-diag-after-drag.xml` (6/6, Sprache), `v1-off-sprache-sim-dark.png`,
  `v3-active-level6-sprache-dark.png`
- `e1-21-custom-sliders.xml`, `v4-custom-eq-edit-light.png`

### E2 — add ONLY the off tile, tap twice, main view stays closed

Start state: E1 connected simulator, level 6, Sprache.
Steps:
1. Opened visible tile help and **Kacheln hinzufügen**. SystemUI prompt offered
   **Umgebung S**. Captured the prompt; tapped **Do not add tile**, so the app’s
   sequential prompt did not add the ambient tile.
2. Opened real quick settings → edit (pencil) → scrolled to available app tiles.
   Dragged only **0/10 · Aus S** into the active area. Did not drag **Umgebung S**.
3. Returned to QS; verified only the off tile existed (QS page 3), main view was in
   the background. Tapped the off tile twice, with a dump and `dumpsys window` after
   each tap.
4. Verified focus stayed `NotificationShade`, focused/top-resumed activity stayed
   NexusLauncher, never `de.klangraum.sued/.MainActivity`.
5. Reopened app and diagnostics: `gewünscht: Aus`, `bestätigt: unbekannt`,
   `Rückkehr offen: nein`.
6. Exported diagnostics. Timeline contains the first off `TARGET_SET` at
   04:08:12.593 and `WRITE_ACKNOWLEDGED`; there is no second target/write for the
   second tap (idempotent).

Target vs actual: met.
Evidence:
- Prompt: `e2-03-tile-add-prompt.xml`, `e2-03-tile-add-prompt.png`
- Only off tile: `e2-12-after-motion-drag.xml`, `e2-15-qs-page3.xml`,
  `e2-15-qs-page3.png`
- Foreground checks: `e2-16-window-before-off-tap.txt`,
  `e2-17-window-after-first-off.txt`, `e2-18-window-after-second-off.txt`,
  `e2-18-activities-after-second-off.txt`
- Next-open diagnostics: `e2-24-diagnostics-after-two-offs.xml`
- Export: `e2-diagnostics.txt` (local copy of
  `/storage/emulated/0/Android/data/de.klangraum.sued/files/diagnostics/klangraum-diag-1797480567940.txt`)

### E3 — add ambient tile, use dialog, close/reopen, then off

Start state: E2 off state, main view closed.
Steps taken:
1. Opened real QS edit view, dragged **Umgebung S** into the active area next to the
   off tile, returned to QS. Both real tiles were visible on page 3; captured V5.
2. Tapped **Umgebung S** in real QS. The app process crashed immediately with
   `IllegalStateException: ViewTreeLifecycleOwner not found from
   androidx.compose.ui.platform.ComposeView`. Captured crash UI and logcat.
3. Retried the dialog after process restart; same crash. Therefore could not select
   7/Sprache, close/reopen to check retention, or end via the off tile in that dialog
   flow.

Target vs actual: **blocked by app defect**, not by an Android permission limit.
Evidence:
- Both tiles: `e3-04-after-ambient-drag.xml`, `e3-05-qs-both-tiles.xml`,
  `v5-both-real-tiles-qs-dark.png`
- Crash: `e3-09-dialog-retry.xml`, `e3-09-dialog-retry.png`,
  `e3-crash-logcat.txt` (FATAL EXCEPTION at log lines 180111–180145)

### E4 — persistent disconnect/reconnect, delayed timer, three surfaces

Start state: simulator reconnected after E3 crash, main view used because ambient
 dialog was unavailable.
Steps taken:
1. Set level 7 + Sprache in the main view (diagnostics confirmed 7/7).
2. In visible diagnostics fault UI enabled **Einstellungen bleiben erhalten**
   (PERSISTENT_SETTINGS) and **Verzögerte Antwort** (DELAYED_RESPONSE; there is no
   DRAIN-labelled control). Injected **Verbindung trennen**, then cleared that fault
   before reconnecting with the visible **Erneut verbinden** button.
3. Reconnect timeline shows persistent device state `AWARENESS attenuation=7`, then
   the app’s restore target to `MUSIC`; the app did not silently reactivate a level.
4. Re-armed level 7 + Sprache with DELAYED_RESPONSE active; measured window
   04:15:06–04:15:20 UTC; main view confirmed `Stufe 7 bestätigt`.
5. Checked SystemUI: off tile has only the constant label `0/10 · Aus S`; no subtitle
   or state text appears. Ambient surface cannot be opened (same crash as E3).
6. Exported diagnostics; timeline contains TARGET_SET/WRITE_ACKNOWLEDGED/
   READ_CONFIRMED and the persistent reconnect read.

Target vs actual: persistent disconnect/reconnect and delayed fault were executed and
exported. Full three-surface check is **partial**: main PASS, off subtitle NOT
IMPLEMENTED/observable, ambient dialog BLOCKED by crash.
Evidence:
- `e4-02-diag-active.xml` (7/7, Sprache), `e4-03-diag-faults.xml`,
  `e4-04-faults-armed.xml`, `e4-05-after-disconnect.xml`, `e4-08-after-reconnect.xml`
- `e4-12-main-delayed-active.xml`, `e4-12-main-delayed-active.png`
- `e4-15-off-tile-surface.xml`, `e4-15-off-tile-surface.png` (no state subtitle)
- `e4-14-export-snackbar-immediate.png` (visible export path), `e4-export-ls.txt`,
  `e4-diagnostics.txt` (local copy of
  `klangraum-diag-1797480934515.txt`; reconnect read at timeline line 24)

### E5 — warmstart, real process loss, tile re-entry before MainActivity

Start state: level 7 active, main view closed.
Steps:
1. Warmstart via explicit launcher intent:
   `am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER
   -n de.klangraum.sued/.MainActivity`. App retained active level 7 (profile reset
   Neutral by the launcher-open contract).
2. Closed the activity with HOME. `pidof de.klangraum.sued` = 17208. Ran exactly
   `adb shell am kill de.klangraum.sued`; afterwards `pidof` was empty. This is a
   **real process death**, not `am force-stop`.
3. Opened real QS. Because both tiles are active, SystemUI bound the tile services
   while QS opened, cold-starting PID 17873 **before** the tap. Tapped the off tile;
   PID remained 17873. No app activity appeared: `mCurrentFocus=NotificationShade`,
   `mFocusedApp=NexusLauncher`.
4. Opened MainActivity afterwards and inspected diagnostics: `Simulation: ja`,
   `Verbindung: Simulation · Nicht verbunden`, `Stufe – gewünscht: Aus`,
   `bestätigt: unbekannt`, `Rückkehr offen: nein`. No activation occurred.

Android distinction: `am kill` kills a background/cached process only; package,
shared preferences, task records and simulator selection remain, and a later tile
service binding can cold-start a fresh process. `am force-stop` additionally puts
the package in the stopped state and removes tasks/alarms; it was not used for the
E5 process-loss measurement. (It was only used earlier to clean up the crash UI.)

Target vs actual: met, with the platform nuance that opening QS itself binds the
active tiles and starts the process; the subsequent tap does not create another
process.
Evidence:
- `e5-warmstart-am-start.txt`, `e5-02-warmstart-app.xml`
- `e5-pid-before-kill.txt` (17208), `e5-am-kill.txt`,
  `e5-pid-after-kill.txt` (empty), `e5-processes-after-kill.txt`
- `e5-pid-before-tile-reentry.txt` (17873), `e5-05-after-tile-reentry.xml`,
  `e5-window-after-tile-reentry.txt`, `e5-activities-after-tile-reentry.txt`
- `e5-06-first-main-after-kill.xml` / `e5-07-diag-after-kill.xml` (honest OFF)

### E6 — FAILED_RESTORE, open return, retry, redacted export

Start state: simulator reconnected, level 6 + Sprache active.
Steps:
1. In visible diagnostics fault UI enabled **Rückkehr schlägt fehl**
   (FAILED_RESTORE), returned to main view and tapped **Aus**.
2. Main view showed `Simulation · Verbunden · Aus · Rückkehr offen`, the error
   banner and **Erneut versuchen**. Captured V7.
3. Checked real QS: off tile label stays `0/10 · Aus S` with no restore text; the
   ambient surface is blocked by the dialog crash documented in E3.
4. Cleared FAILED_RESTORE in visible diagnostics, returned to the main banner and
   tapped **Erneut versuchen**. Banner disappeared; diagnostics then showed
   `Rückkehr offen: nein`.
5. Exported diagnostics via the visible **Diagnose exportieren** button. Snackbar
   showed local path:
   `/storage/emulated/0/Android/data/de.klangraum.sued/files/diagnostics/klangraum-diag-1797481232826.txt`.
6. Pulled that file and checked MAC-like patterns and device names (device_name,
   ro.product.model, ro.product.device, “Android Emulator”, “Pixel”): no matches.
   Export says `deviceLabels=not-collected` and contains the redaction statement.

Target vs actual: main restore/retry/export met. Tile display of the open return is
not met: off tile has no subtitle, ambient dialog is blocked by the crash.
Evidence:
- `v7-restore-error-main-dark.png`, `e6-08-restore-open.xml`,
  `e6-10-main-restore-still-open.xml`
- Tile check: `e6-11-tile-restore-open-surface.xml`,
  `e6-11-tile-restore-open-surface.png`
- Retry: `e6-13-main-back-from-recents.xml`, `e6-14-after-retry.xml`,
  `e6-15-diag-after-retry.xml` (`Rückkehr offen: nein`)
- Export: `e6-17-export-snackbar-immediate.png`, `e6-export-snackbar-ocr.txt`,
  `e6-export-ls.txt`, `e6-diagnostics.txt`, `e6-redaction-check.txt`
- Failure and successful retry in export timeline:
  `e6-diagnostics.txt` lines 23–30 (`WRITE_FAILED` then `WRITE_ACKNOWLEDGED`).

## V1–V8 screenshot register

No human and no visual-verification model has seen the pixels yet; the visual wave
is still pending. OCR was used only to index evidence, not as visual acceptance.

| ID | File | Mode | Content / status |
|---|---|---|---|
| V1 | `v1-off-sprache-sim-dark.png` | Dark | Simulator off state, selected Sprache profile row visible. |
| V2 | `v2-permission-light.png` | Light | Android SystemUI BLUETOOTH_CONNECT dialog; denial recorded in `e1-06-permission-denied.xml`. |
| V3 | `v3-active-level6-sprache-dark.png` | Dark | Main view `Stufe 6 bestätigt` with Sprache row visible. |
| V4 | `v4-custom-eq-edit-light.png` | Light | Custom EQ editing view: Bass/Mitten/Höhen sliders, reset and activate buttons. |
| V5 | `v5-both-real-tiles-qs-dark.png` | Dark | Real SystemUI QS page showing both `0/10 · Aus S` and `Umgebung S`. |
| V6 | `v6-slider-dialog-rerun-light.png` | Light | **RERUN PASS**: fixed slider dialog over Android Settings. The earlier `v6-slider-dialog-BLOCKED-crash.png` is retained only as pre-fix history. |
| V7 | `v7-restore-error-main-dark.png` | Dark | Main restore-error banner `Aus · Rückkehr offen` and retry button. |
| V8 | `v8-narrow-large-font-rerun-dark.png` | Dark, 540 density (320 dp), font 1.5 | **RERUN PASS**: usable fixed dialog with close, slider, level buttons and profile chips visible. The earlier `v8-narrow-large-font-BLOCKED-crash.png` is retained only as pre-fix history. |

## Android limits / blockers and environment notes

1. **Ambient tile dialog crashes on API 35** (`ViewTreeLifecycleOwner not found from
   ComposeView`). This blocks E3 dialog retention, E4 ambient surface/alternation,
   E6 tile restore surface, and successful V6/V8. No source change was made.
2. **Off tile has no dynamic subtitle** in this build. SystemUI dumps contain only
   the constant label `0/10 · Aus S`; no `Rückkehr offen` text appears.
3. **QS tile binding starts the process.** After `am kill`, opening QS cold-started
   the app via tile services before the tap. This is normal Android service binding,
   not a failure of `am kill`; the tap itself was still exercised.
4. **Emulator restart:** emulator-5570 disappeared after V6 at about 04:21:52 UTC.
   `/tmp/emulator-5570.log` showed the emulator shutdown sequence. Only AVD
   `klangraum-sued` was restarted on port 5570, without `-wipe-data`, to preserve
   app state. Other emulators/AVDs were not controlled. Display settings were
   restored to 420 density, font 1.0, night no after V8.
5. V6 and V8 are intentionally named `BLOCKED`: they are honest evidence of the
   failed dialog attempt, not successful acceptance screenshots.


## RERUN — fixed tile dialog (2026-12-17 05:01–05:13 UTC)

Fix under test: commit `82dd6d8` (`ComponentDialog` with a dialog-scoped
`LifecycleRegistry` and `ViewModelStore` in `AmbientTileService`). Installed APK
SHA-256 `c07d4dc771e089df60cc405a90951bc99b5b28e8050377e0c50d9636ef103f4b`
(`rerun-apk.sha256`). External rules unchanged: emulator-5570 only, `adb -s`,
real SystemUI, `exec-out screencap`, uiautomator dumps, no app-private commands.
The original E1 baseline had already granted EQ consent; the rerun restored that
baseline through the main view before operating the dialog.

### E3 completion — PASS

- Main view closed; opened real QS on the unlocked screen and opened
  **Umgebung S**.
- Chose **Sprache** and level **7** in the dialog:
  `rerun-e3-14-dialog-7-sprache.xml` contains
  `Simulation · Verbunden · Stufe 7 bestätigt` and the checked Sprache chip.
- Closed the dialog, reopened QS/dialog:
  `rerun-e3-17-dialog-retained.xml` still contains level 7 and checked Sprache.
- Closed again, reopened QS and immediately tapped **0/10 · Aus S**:
  `rerun-e3-18-qs-before-off.xml`, `rerun-e3-19-after-off.xml`,
  `rerun-e3-19-after-off.png`.
- Main view never started: `rerun-e3-19-window-after-off.txt` has
  `mCurrentFocus=NotificationShade` and
  `mFocusedApp=...NexusLauncherActivity`;
  `rerun-e3-19-activities-after-off.txt` has no Klangraum MainActivity in the
  resumed activity.

### E4 completion — PASS

Alternation:
- Ambient dialog set level 5 + Sprache:
  `rerun-e4-02-dialog-level5.xml`.
- Off tile ended it: `rerun-e4-03-qs-off.xml`,
  `rerun-e4-04-qs-after-off.xml`.
- Ambient dialog set level 7 + Sprache again:
  `rerun-e4-06-dialog-active7.xml`.
- Visible diagnostics fault UI enabled PERSISTENT_SETTINGS and
  DELAYED_RESPONSE, then DISCONNECT:
  `rerun-e4-09-faults.xml`, `rerun-e4-10-disconnected.xml`. Cleared the
  disconnect fault and used the visible reconnect button:
  `rerun-e4-11-connect.xml`, `rerun-e4-12-after-reconnect.xml`.

All three surfaces after reconnect:
1. Main view: `rerun-e4-13-main-surface.png` — connected, honest OFF.
2. Off tile in QS: `rerun-e4-14-off-surface.xml` /
   `rerun-e4-14-off-surface.png` — label `0/10 · Aus S`, subtitle
   `Simulation · Verbunden`.
3. Ambient dialog via QS: `rerun-e4-15-ambient-surface.xml` /
   `rerun-e4-15-ambient-surface.png` —
   `Simulation · Verbunden · Aus angefordert · Gerätestatus unbekannt`, no
   auto-activation.

Actual command timeline (`rerun-e4-diagnostics.txt`, local copy of
`/sdcard/Android/data/de.klangraum.sued/files/diagnostics/klangraum-diag-1797484114498.txt`;
visible snackbar in `rerun-e4-18-export-snackbar.png`):
- 05:04:23 TARGET_SET AWARENESS/7 → WRITE_ACKNOWLEDGED;
- 05:05:22 TARGET_SET MUSIC (off) → WRITE_ACKNOWLEDGED;
- 05:05:59 TARGET_SET AWARENESS/5 → WRITE_ACKNOWLEDGED;
- 05:06:18 TARGET_SET MUSIC (off) → WRITE_ACKNOWLEDGED;
- 05:06:37 TARGET_SET AWARENESS/7 → WRITE_ACKNOWLEDGED;
- 05:06:54 neutral-profile write → WRITE_ACKNOWLEDGED;
- 05:07:18 DISCONNECTED;
- 05:07:37 reconnect, persistent read `AWARENESS attenuation=7`, then app
  restore target MUSIC and final `READ_CONFIRMED mode=MUSIC` at 05:07:38.314.

### E6 tile-display portion — PASS

- Armed FAILED_RESTORE through the visible diagnostics UI, then tapped OFF.
- Main: `rerun-e6-09-restore-open-main.xml` /
  `rerun-e6-09-restore-open-main.png` —
  `Simulation · Verbunden · Aus · Rückkehr offen`, banner and retry.
- Real QS: `rerun-e6-10-qs-restore-open.xml` /
  `rerun-e6-10-qs-restore-open.png` — off tile label `0/10 · Aus S` and
  subtitle **`Aus · Rückkehr offen`**. The QS ambient tile itself keeps the
  constant label `Umgebung S`.
- Ambient dialog from QS: `rerun-e6-11-dialog-restore-open.xml` /
  `rerun-e6-11-dialog-restore-open.png` — `Aus · Rückkehr offen`, explanatory
  text and `Erneut versuchen`.
- Cleared the fault and retried via the main view:
  `rerun-e6-15-after-retry.xml`.

### V6 and V8 confirmation

- **V6** `v6-slider-dialog-rerun-light.png`: light mode, real QS opened over
  Android Settings (`rerun-v6-02-settings.xml`,
  `rerun-v6-03-qs-over-settings.xml`), fixed ambient dialog visible over that
  non-Klangraum background. `rerun-v6-04-dialog-over-settings.xml` shows
  level 7, slider, close, level buttons and profiles.
- **V8** `v8-narrow-large-font-rerun-dark.png`: dark mode, method
  `adb shell wm density 540` (1080 px / 540 dpi = 320 dp), `settings put
  system font_scale 1.5`, `cmd uimode night yes`. The dialog opens and its
  close button, level display, slider, ± controls and profile chips are
  reachable; see `rerun-v8-02-dialog.xml`. Display restored to 420 / 1.0 /
  night no (`rerun-final-display-settings.txt`).

### Remaining limits

- For a fresh/no-consent state, opening the EQ consent dialog from inside the
  tile dialog can throw `WindowManager.BadTokenException` and kill the app
  (`rerun-v8-logcat.txt` 05:02:43). The E1 baseline already had EQ consent, so
  this rerun restored that consent through the main view before the dialog
  tests; no later FATAL appears in the log. The consent-from-tile path remains
  an app defect outside the completed acceptance baseline.
- The ambient QS tile itself has no dynamic subtitle; honest restore detail is
  exposed by the off-tile subtitle and by the ambient dialog.
