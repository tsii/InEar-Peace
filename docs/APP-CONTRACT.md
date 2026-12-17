# APP-CONTRACT — frozen integration points and package ownership

> Binding for all app-shell workstreams. Core (`de.klangraum.sued.core`) and this contract are
> FROZEN. Changes require an explicit contract amendment via the orchestrator.

## Package ownership (one owner per path)

| Package / path | Owner | Notes |
|---|---|---|
| `app/src/main/kotlin/de/klangraum/sued/core/` | FROZEN (WS3, done) | Controller, DevicePort, CoreModels, IntentState |
| `app/src/main/kotlin/de/klangraum/sued/app/AppContract.kt` | FROZEN | AppUiState, KlangraumActions, SimFault |
| `app/src/main/kotlin/de/klangraum/sued/app/` (rest) | WS5b | AppViewModel implements KlangraumActions, binds core.Controller; SessionBus single-instance guard; launcher-open detection; permission flow; DevicePortSource |
| `app/src/main/kotlin/de/klangraum/sued/device/` | WS5b (registry) / WS4 (transport+adapter) | WS5b: bonded-device registry, selection, identity display, "Verbindung prüfen". WS4: BMAP codec + BLE/RFCOMM transport + BoseAdapter : DevicePort |
| `app/src/main/kotlin/de/klangraum/sued/tiles/` | WS5b | AmbientTileService ("Umgebung S", dialog via `ui` component), OffTileService ("0/10 · Aus S", single-tap direct off) |
| `app/src/main/kotlin/de/klangraum/sued/sim/` | WS5c | SimEngine + SimPort : DevicePort, own command protocol, own storage |
| `app/src/main/kotlin/de/klangraum/sued/diag/` | WS5c | DiagnosticsCollector/Exporter (no MAC/name/serial/keys/raw payloads) |
| `app/src/main/kotlin/de/klangraum/sued/data/` | WS5b | SharedPreferences-backed StateStore (EQ consent, selected device hash, durable snapshot JSON, custom EQ, simulator flag) |
| `app/src/main/kotlin/de/klangraum/sued/ui/` + `MainActivity.kt` | WS5a (visual seat) | Screens, theme, tile dialog component, a11y, German strings in `res/values/strings.xml` |
| `res/values/strings.xml` | WS5a | only WS5a edits this file |
| `res/values/tile_strings.xml` | WS5b | tile labels live here ("Umgebung S", "0/10 · Aus S") |
| `app/src/main/AndroidManifest.xml` | WS5b | tile service entries incl. `android.permission.BIND_QUICK_SETTINGS_TILE` |
| `app/build.gradle.kts`, root gradle files | orchestrator | no new dependencies without escalation (no INTERNET, no RECORD_AUDIO ever) |

## Build coordination (one gradle build per tree)

- WS5c is the primary gradle user (`:app:testDebugUnitTest` only) until the integration wave.
- WS5a and WS5b may run ONLY `./gradlew :app:compileDebugKotlin` to check compilation, and only
  after verifying no other gradle process is active (`pgrep -f GradleDaemon`); never assemble/test.
- Integration builds are done by the integration seat only.

## The six client-mandated mutation entry points

`KlangraumActions` declares them with exact signatures; the implementing AppViewModel
(WS5b) keeps them in the regular event path: `setLevel(level: Int)`, `switchOff()`,
`onDeviceSessionStarted()`, `onLauncherOpen()`, `applySpeech()`, `retryRestore()`.

## UI test tags (WS5a, binding for U01–U24)

Every interactive element gets a `Modifier.testTag`/contentDescription with these exact names:
`btnConnect`, `btnCheckConnection`, `btnPermissionRetry`, `sliderLevel`, `btnMinus`, `btnPlus`,
`btnOff`, `presetNeutral`, `presetSprache`, `presetDröhnen` (as `presetDroehnen`), `presetHöhen`
(as `presetHoehen`), `btnCustomEq`, `btnEqConsent`, `simToggle`, `simFault_<FAULT>`,
`btnExportDiag`, `btnRetryRestore`, `txtLevel`, `txtStatus`, `txtErrorCause`, `labelDeviceName`,
`btnTileHelp`. Status is never conveyed by color alone.

## Amendment 2026-12-17 — tile-add user action and custom EQ activation

Authorized by the orchestrator in integration wave 1. `KlangraumActions` gains two
entry points; no existing signature, state field or test tag changes.

1. `fun requestAddTiles()` — the tile-help user action. On API 33+ it calls
   `StatusBarManager.requestAddTileService` for **both** tile services from the
   foreground activity (the app owns the activity-bound launcher in
   `KlangraumApplication`). Result codes 2 (added), 1 (already added), 0
   (declined) and errors 1000–1005 are handled; decline/error and API < 33 show
   the honest manual Quick-Settings edit-view instructions. The app never
   re-prompts on its own after a decline.
2. `fun applyCustomEq()` — conscious activation of the stored custom 3-band EQ
   draft through the same consent-gated write path as presets. The draft is
   never auto-activated; `resetCustomEq()` remains a draft-only reset.

UI glue is limited to the two buttons in the existing tile-help / custom-EQ
sections (`btnAddTiles`, `btnApplyCustomEq`); all binding tags are unchanged.

## Amendment 2026-12-17 (M6 U-test defect fixes)

Authorized by the orchestrator in the M6 defect-fix wave. No existing action
signature, state field or test tag changes.

1. **Simulator durable snapshot.** Simulator sessions persist the controller
   `DurableState` in the separate `klangraum_sim` SharedPreferences namespace
   (`sim_durable_controller_snapshot_json`), never in the real-device
   `klangraum_state` namespace. A simulator session therefore restores the
   saved baseline across reconnects and process death exactly like the real
   path; the simulator's own settings store is unchanged.
2. **Level draft.** `LevelControls` clears its local slider draft whenever the
   externally observed level changes, so an external OFF can never leave a
   stale draft number on the display.
3. **Requested level.** `syncFromController` writes the recomputed
   `requestedLevel` back into `AppUiState`; the status switches from
   "wird gesetzt" to "bestätigt" after the confirming read-back.
4. **Custom EQ reset.** `resetCustomEq()` remains draft-only while no custom EQ
   is applied. When a custom EQ is currently APPLIED (`activeCustomEq != null`),
   reset must revert the device EQ: it restores the session baseline captured
   before the first custom activation (port-level EQ override and logical
   bands), re-writes the current level and confirms by read-back exactly like
   the preset path, then clears `activeCustomEq`. The draft is reset in both
   cases.
5. **Diagnostics export.** The local fallback export writes to the app-specific
   external files directory (`getExternalFilesDir`, no permission required,
   user-accessible via file manager/USB). If external storage is unavailable it
   falls back to app-internal storage and says so in the surfaced export path
   message. Redaction is unchanged.

## Client rules restated (most-violated risks)

1. Simulator: only after conscious selection in the diagnostics area; never default on fresh
   install; clearly marked "Simulation" everywhere; separate storage; no simulated values in
   live mode; no BLE writes to a real device while simulating.
2. Launcher open ≠ rotation/resume/permission return/panel close; test warmstart semantics.
3. Off is never a toggle; idempotent in confirmed idle; wins against in-flight writes.
4. EQ writes only after explicit consent (`grantEqConsent`); unsupported fields get no fake slider.
5. No behavior on BuildConfig.DEBUG or emulator names.
