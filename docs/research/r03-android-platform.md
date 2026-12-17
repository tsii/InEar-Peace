# R03 — Android Platform Research: Quick Settings Tiles, Bluetooth (API 31+), Emulator vs. Hardware, Instrumented Testing

Project: Klangraum Süd (de.klangraum.sued, minSdk 31, target/compile 35, Compose, JDK 17)
Provenance: official developer.android.com HTML copies fetched by the orchestrator on **2026-12-16T23:33:00Z**
(round 1: 7 pages) and **2026-12-16T23:37:56Z** (round 2: 9 additional pages), see
`docs/research/sources/FETCHES.md`, analyzed locally under `docs/research/sources/android-docs/`.
Citation format: `[file.html §section, line N]` refers to that local HTML copy. Claims NOT covered by these fetched
files are marked **OPEN** and must not be treated as verified.

Round 1 fetched-source URLs (from FETCHES.md):
- quicksettings-tiles.html — https://developer.android.com/develop/ui/views/quicksettings-tiles
- TileService.html — https://developer.android.com/reference/android/service/quicksettings/TileService
- StatusBarManager.html — https://developer.android.com/reference/android/app/StatusBarManager
- BluetoothDevice.html — https://developer.android.com/reference/android/bluetooth/BluetoothDevice
- bt-permissions.html — https://developer.android.com/develop/connectivity/bluetooth/bt-permissions
- connect-gatt-server.html — https://developer.android.com/develop/connectivity/bluetooth/ble/connect-gatt-server
- connect-bluetooth-devices.html — https://developer.android.com/develop/connectivity/bluetooth/connect-bluetooth-devices

Round 2 fetched (see FETCHES.md "Round 2 fetches"): BluetoothGatt.html, BluetoothGattCharacteristic.html,
BluetoothAdapter.html, transfer-ble-data.html, compose-testing.html, uiautomator.html, emulator.html,
instrumented-tests.html, bound-services.html — analyzed in the round-3 pass (this file will be updated).

---

## (a) Quick Settings TileService

### Manifest requirements [quicksettings-tiles.html §"Create and declare your TileService", L9584–9598; TileService.html §class overview, L33067–33070]
```xml
<!-- 18-character limit for android:label (doc-stated). -->
<service
    android:name=".MyQSTileService"
    android:exported="true"
    android:label="@string/my_default_tile_label"
    android:icon="@drawable/my_default_icon"
    android:permission="android.permission.BIND_QUICK_SETTINGS_TILE">
    <intent-filter>
        <action android:name="android.service.quicksettings.action.QS_TILE" />
    </intent-filter>
</service>
```
- The service must extend `TileService` [quicksettings-tiles.html L9549].
- `TileService` "will resolve against services that match the `.ACTION_QS_TILE` action and require the permission
  `android.permission.BIND_QUICK_SETTINGS_TILE`" [TileService.html L33067–33068]. `ACTION_QS_TILE` constant:
  "Action that identifies a Service as being a TileService" [TileService.html §ACTION_QS_TILE, L45303–45316].
- Manifest label + icon are the tile's default label + icon; overridable at runtime (see updates below)
  [quicksettings-tiles.html L9759–9762].
- Creating the TileService does NOT add it to the Quick Settings panel; the user must add it
  [quicksettings-tiles.html §note, L9522–9524].
- Tile icon: solid white, transparent background, 24x24dp VectorDrawable [quicksettings-tiles.html L9530–9534].
- Optional: category via meta-data `android.service.quicksettings.TILE_CATEGORY` with value such as
  `android.service.quicksettings.CATEGORY_CONNECTIVITY` — used by QS edit mode for grouping
  [quicksettings-tiles.html §"Categorize your tile", L9879–9919].
- Optional but recommended: activity with action `ACTION_QS_TILE_PREFERENCES` (tile settings; can be protected with
  BIND_QUICK_SETTINGS_TILE) [TileService.html §ACTION_QS_TILE_PREFERENCES, L45327–45351].

### Lifecycle [TileService.html §class overview, L33045–33066; quicksettings-tiles.html §"Manage your TileService", L9599–9645]
- `TileService` is a bound service; it "may be unbound during parts of its lifecycle"; each lifecycle event can happen
  independently in a separate binding/creation of the service [TileService.html L33049–33052].
- `onTileAdded()`: called only when the user adds the tile (and again if removed/re-added); best place for one-time
  initialization; NOT called on reboot while the tile remains added; "not guaranteed to be called between
  `Service.onCreate()` and `onStartListening()`" [quicksettings-tiles.html L9626–9633; TileService.html §onTileAdded, L45881–45885].
- `onStartListening()` / `onStopListening()`: called when the tile becomes visible / not visible (non-active mode) —
  service stays bound between the two; "any listeners or callbacks needed to keep this tile up to date should be
  registered here and unregistered in onStopListening()" [quicksettings-tiles.html L9634–9637; TileService.html
  §onStartListening, L45834–45838; §onStopListening, L45862].
- `onClick()`: "Called when the user clicks on this tile." [TileService.html §onClick, L45788–45793].
- `onTileRemoved()`: called only if the user removes the tile; never called otherwise [quicksettings-tiles.html L9638–9645].
- Caution from guide: the phases may not occur consecutively; do not assume the service lives outside the
  onStartListening/onStopListening window [quicksettings-tiles.html L9641–9645, L9653–9654].
- Service lifecycle (`onCreate/onBind/onUnbind/onDestroy`) and tile lifecycle callbacks run on two separate
  asynchronous threads [quicksettings-tiles.html L9616–9620].

### Listening modes [quicksettings-tiles.html §"Select a listening mode", L9646–9692; TileService.html §META_DATA_ACTIVE_TILE, L45492–45511]
- **Active mode (recommended):** declare `<meta-data android:name="android.service.quicksettings.ACTIVE_TILE"
  android:value="true"/>`; the service keeps track of state in its own process; the system binds it only for
  onTileAdded/onTileRemoved/taps; app can push updates via static `TileService.requestListeningState(context,
  componentName)` [L9656–9678; L45506–45511].
- **Non-active mode (standard, no declaration):** service is bound whenever the tile is visible and unbound/destroyed
  when not visible [L9679–9692].

### Tile state + updates [quicksettings-tiles.html §"Tile states overview"/"Update your tile", L9694–9765]
- States: `STATE_ACTIVE` (on/enabled, interactive), `STATE_INACTIVE` (off/paused, interactive), `STATE_UNAVAILABLE`
  (temporarily unavailable, not interactive) [L9698–9719]. The system only sets the initial state; the app sets
  the rest [L9722–9723]. System may tint icon/background by state (hue vendor-specific) [L9725–9728].
- Update fields via `Tile`: `setContentDescription()`, `setIcon()`, `setLabel()`, `setState()`,
  `setStateDescription()`, `setSubtitle()`; retrieve the Tile with `getQsTile()`; then you **must call
  `updateTile()`** for the system to parse the data and update the UI [L9748–9765]. (Relevant for "Umgebung S"
  label/subtitle changes.)
- Update frequency: active mode — "you can update your tile exactly once" between listening callbacks; non-active
  mode — as many times as wanted between onStartListening/onStopListening [L9739–9745].

### showDialog(Dialog) and locked devices [TileService.html §showDialog, L45956–45985; §isLocked, L45679–45698]
- Signature (final method, API 24 class): `public final void showDialog (Dialog dialog)`.
- Documented behavior: "Used to show a dialog. **This will collapse the Quick Settings panel and show the dialog.**"
  [L45970–45972]. The dialog is a system-presented panel over QS, not a normal app Dialog.
- **Locked device:** "When a device is locked, then `showDialog(Dialog)` will not present a dialog, as it will be
  under the lock screen. If the behavior of the Tile is safe to do while locked, then the user should use
  `startActivity(Intent)` to launch an activity on top of the lock screen, otherwise the tile should use
  `unlockAndRun(Runnable)` to give the user their security challenge." [isLocked docs, L45685–45691].
- `unlockAndRun(Runnable)`: "Prompts the user to unlock the device before executing the Runnable… The Runnable will
  not be executed if the user fails to unlock the device or cancels the operation." [§unlockAndRun, L46079–46083].
  → For "Umgebung S": check `isLocked()` in `onClick()`; if locked, either skip the dialog or `unlockAndRun { showDialog(...) }`.
- `startActivityAndCollapse(Intent)` is **deprecated in API 34**; use `startActivityAndCollapse(PendingIntent)`
  instead [TileService.html L45989–46011].

### requestAddTileService (API 33+) [quicksettings-tiles.html §"Prompt the user to add your tile", L9925–9970; StatusBarManager.html §requestAddTileService, L33966–34044]
- Exact signature:
  `public void requestAddTileService (ComponentName tileServiceComponentName, CharSequence tileLabel, Icon icon,
  Executor resultExecutor, Consumer<Integer> resultCallback)` [StatusBarManager.html L33975–33979]. All five
  parameters non-null [L34009–34043].
- Guide: "Starting on Android 13" [quicksettings-tiles.html L9938]. Constants are marked `data-version-added="33"`
  [StatusBarManager.html L33678 etc.].
- Prompt contents: application name, tile label, tile icon [L33992–33997; guide L9938–9942].
- Requirements: calling app must be foreground
  (`ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND`), the TileService must be exported, and the
  Context user must match the current user [L33999–34002].
- **Result codes** (Consumer<Integer> receives these; exact values from reference, L33811–33887):
  - `TILE_ADD_REQUEST_RESULT_TILE_ADDED` = **2**
  - `TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED` = **1** (user not prompted again)
  - `TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED` = **0**
  - Error codes (L33653–33808): `TILE_ADD_REQUEST_ERROR_MISMATCHED_PACKAGE` = 1000,
    `TILE_ADD_REQUEST_ERROR_REQUEST_IN_PROGRESS` = 1001, `TILE_ADD_REQUEST_ERROR_BAD_COMPONENT` = 1002,
    `TILE_ADD_REQUEST_ERROR_NOT_CURRENT_USER` = 1003, `TILE_ADD_REQUEST_ERROR_APP_NOT_IN_FOREGROUND` = 1004,
    `TILE_ADD_REQUEST_ERROR_NO_STATUS_BAR_SERVICE` = 1005 (e.g. SystemUI crashed — may be temporary).
- **Decline handling:** "The user can deny the request and the system can stop processing requests for a given
  ComponentName after a number of requests." / "the system can choose to auto-deny a request if the user has denied
  that specific request (user, ComponentName) enough times before." [StatusBarManager.html L33987–33990, L34004–34005;
  guide L9964–9967]. The exact denial-count threshold is **NOT documented — OPEN**. App strategy after
  `TILE_NOT_ADDED`: fall back to manual instructions (see below) and stop re-prompting; treat auto-deny risk as
  permanent (no API to reset — **OPEN**, not documented in fetched docs).
- Guide recommendation: call `requestAddTileService()` "only in context, such as when the user first interacts with
  a feature that your tile facilitates" [guide L9960–9962].
- **Pre-API-33 fallback (manual add):** "Swipe down to open the Quick Settings panel → Tap the edit button →
  scroll to locate the tile → hold down the tile and drag it to the list of active tiles" [guide L9927–9934].
  No programmatic API below API 33 — in-app instructions/illustrations are the only option (APIs shown are ≥33).

### Tile process cold start without MainActivity
- The system — not the app — binds the TileService when the tile is added/needs interaction
  [TileService.html L33055–33056 "its TileService will be bound"; quicksettings-tiles.html L9604–9606: TileService
  is a bound service, bound "when requested by your app or if the system needs to communicate with it"].
- Bound-services guide (fetched, guide URL after the 404 of the reference URL): a bound service is "an
  implementation of the Service class that lets other applications bind to it and interact with it… you implement
  the onBind() callback method" [bound-services.html §Basics, L8836–8840]. "The system calls the service's
  onBind() method to generate the IBinder only when the first client binds." [L8881–8887]. "When the last client
  unbinds from the service, the system destroys the service, unless the service was started using
  startService()." [L8889–8890; §Lifecycle L9429–9434]. When the Android system creates the client–service
  connection it calls `onServiceConnected()` on the client [L8874–8879].
- Combined with quicksettings-tiles.html L9604–9606 (TileService is a bound service; bound when the system needs
  to communicate) and TileService.html L33055–33056 (system binds on tile add/tap): the system is a client that
  binds the TileService on tile events; binding creates the service (onCreate→onBind) and destroys it on unbind.
  The fetched pages still do not contain a verbatim sentence that binding **starts the app's process** when no
  process existed — that one sentence remains **OPEN** (verify on emulator: add tile before ever launching the
  app, confirm Application.onCreate runs). Everything else about the cold-start chain is now doc-grounded.
- Consequence documented: in non-active mode the service "may be created and bound again at times beyond its
  control" and unbound/destroyed when the tile is not visible [guide L9681–9684] — i.e. persist tile state outside
  the service (SharedPreferences/DataStore), re-read in onStartListening.

---

## (b) Bluetooth on API 31+ (BLUETOOTH_CONNECT, GATT, RFCOMM)

### Permission model [bt-permissions.html §"Declare permissions", L9092–9200]
- App targets Android 12 (API 31)+: declare runtime permissions:
  - `BLUETOOTH_SCAN` — only if the app looks for Bluetooth devices [L9118–9119].
  - `BLUETOOTH_ADVERTISE` — only for discoverability [L9120–9121].
  - **`BLUETOOTH_CONNECT` — "If your app communicates with already-paired Bluetooth devices"** [L9122–9123].
- These are runtime permissions; the user must grant them before the app can scan/be discoverable/communicate;
  the system prompt is the "Nearby devices" dialog [L9134–9140]. Granting BLUETOOTH_CONNECT therefore requires an
  interactive request (e.g. `requestPermissions`) — the app cannot silently obtain it.
- Legacy permissions `BLUETOOTH`/`BLUETOOTH_ADMIN` only with `android:maxSdkVersion="30"` [L9124–9127, L9145–9149].
- No scan ⇒ no `BLUETOOTH_SCAN`; no location: only needed if scan results derive location [L9128–9131].
  → Klangraum Süd (bonded Bose only, no scanning): manifest needs only `BLUETOOTH_CONNECT` (legacy pair not needed
  with minSdk 31).
- `<uses-feature android:name="android.hardware.bluetooth_le" android:required="true"/>` marks BLE as required
  (hides app on Play for devices without it) [L9254–9269]. Klangraum Süd uses `required="false"` plus runtime
  capability handling instead (project decision — app must also run on devices without BT for simulator use).

### Getting a bonded device [BluetoothDevice.html §class overview, L32970–32976]
- Obtain a `BluetoothDevice` via `BluetoothAdapter.getRemoteDevice(String)` or "from the set of bonded devices
  returned by `BluetoothAdapter.getBondedDevices()`", then open a `BluetoothSocket` via
  `createRfcommSocketToServiceRecord(UUID)` over BR/EDR or `createL2capChannel(int)` over LE, or a GATT connection.
- `Set<BluetoothDevice> BluetoothAdapter.getBondedDevices()` — "Return the set of BluetoothDevice objects that
  are bonded (paired) to the local adapter. If Bluetooth state is not STATE_ON, this API will return an empty
  set. After turning on Bluetooth, wait for ACTION_STATE_CHANGED with STATE_ON to get the updated value."
  Permission: "For apps targeting Build.VERSION_CODES.S or higher, this requires the
  Manifest.permission.BLUETOOTH_CONNECT permission which can be gained with
  android.app.Activity.requestPermissions(String[],int). Requires BLUETOOTH_CONNECT."
  [BluetoothAdapter.html §getBondedDevices, L36187–36213]
  → BLUETOOTH_CONNECT (runtime) confirmed for getBondedDevices on API 31+;
  also: handle an empty set while BT is turning on.

### connectGatt [BluetoothDevice.html, L38060–38445]
- Signatures present in the fetched reference:
  - `connectGatt(Context, boolean autoConnect, BluetoothGattCallback)` [L38072; **deprecated in API 37**]
  - `connectGatt(Context, boolean, callback, int transport, int PHY, Handler)` [L38131]
  - `connectGatt(Context, boolean, callback, int transport, int PHY)` [L38221]
  - `connectGatt(BluetoothGattConnectionSettings, Executor, BluetoothGattCallback)` [L38304 — the API-37 replacement]
  - `connectGatt(Context, boolean, callback, int transport)` [L38395; **deprecated in API 37**]
- For an app with targetSdk 35 these remain the APIs to use (deprecation applies from API 37; on-device at API 35
  they are current). The guide explicitly says the example `connectGatt()` "is deprecated in API level 37. On API
  level 37 and higher, use the up-to-date connectGatt() method." [connect-gatt-server.html L9204–9206].
- `autoConnect`: "Whether to directly connect to the remote device (false) or to automatically connect as soon as
  the remote device becomes available (true)" [L38426–38428].
- `transport`: "preferred transport for GATT connections to remote dual-mode devices: TRANSPORT_AUTO or
  TRANSPORT_BREDR or TRANSPORT_LE" [L38436–38438]; `TRANSPORT_LE` = constant value **2** [L37897–37918].
- Permission: "For apps targeting Build.VERSION_CODES.S or higher, this requires the
  Manifest.permission.BLUETOOTH_CONNECT permission which can be gained with
  android.app.Activity.requestPermissions(String[],int). Requires BLUETOOTH_CONNECT." [L38413–38416].
- Callback: "The callback is used to deliver results to Caller, such as connection status as well as any further
  GATT client operations." [L38408–38410]. `onConnectionStateChange()` fires on connect/disconnect with
  `BluetoothProfile.STATE_CONNECTED` / `STATE_DISCONNECTED` [connect-gatt-server.html L9156–9188].
- Close: "call the close() function on the BluetoothGatt object… to avoid draining the device battery"
  [connect-gatt-server.html §"Close GATT connection", L9365–9394].

### Characteristic writes [BluetoothGatt.html; BluetoothGattCharacteristic.html]
- **API 33 signature change (verified):**
  - Pre-33 (deprecated in API 33): `boolean writeCharacteristic(BluetoothGattCharacteristic characteristic)` —
    "deprecated in API level 33. Use BluetoothGatt.writeCharacteristic(BluetoothGattCharacteristic,byte[],int) as
    this is not memory safe because it relies on a BluetoothGattCharacteristic object whose underlying fields are
    subject to change outside this method." [BluetoothGatt.html §writeCharacteristic(BluetoothGattCharacteristic),
    L36278–36300; entry marked `data-version-deprecated="33"`]
  - API 33+: `int writeCharacteristic(BluetoothGattCharacteristic characteristic, byte[] value, int writeType)`
    [L36348–36350]. writeType is one of `WRITE_TYPE_DEFAULT` (= 2, "requesting acknowledgement by the remote
    device"), `WRITE_TYPE_NO_RESPONSE` (= 1, "without requiring a response"), `WRITE_TYPE_SIGNED`
    [L36381–36386; BluetoothGattCharacteristic.html §WRITE_TYPE_DEFAULT L35077–35083, §WRITE_TYPE_NO_RESPONSE
    L35103–35109].
  - Companion deprecations: `BluetoothGattCharacteristic.setValue(byte[])` deprecated in API 33
    [BluetoothGattCharacteristic.html L35844–35850]; `setWriteType(int)` still present (no deprecation shown).
    Pre-33 flow is setValue+setWriteType → writeCharacteristic(characteristic); since minSdk 31,
    Klangraum Süd branches on SDK 33 or targets the 33+ signature with a compat shim.
- **Return codes (33+), documented set:** `BluetoothStatusCodes.SUCCESS`, `ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION`,
  `ERROR_PROFILE_SERVICE_NOT_BOUND`, `ERROR_GATT_WRITE_NOT_ALLOWED`, `ERROR_GATT_WRITE_REQUEST_BUSY`,
  `ERROR_UNKNOWN` [L36393–36402]. (Numeric values are on the BluetoothStatusCodes page — not fetched; OPEN.)
  `ERROR_GATT_WRITE_REQUEST_BUSY` documents that a busy write can be rejected — practical consequence: one
  write at a time, retry on BUSY. Throws IllegalArgumentException if characteristic or value are null [L36407–36411].
- **Completion callback:** "Once the write operation has been completed, the
  BluetoothGattCallback.onCharacteristicWrite callback is invoked, reporting the result of the operation." [L36355–36358]
- Permission per operation: writeCharacteristic/writeDescriptor/setCharacteristicNotification all state
  "For apps targeting Build.VERSION_CODES.S or higher, this requires the Manifest.permission.BLUETOOTH_CONNECT
  permission which can be gained with android.app.Activity.requestPermissions(String[],int). Requires
  BLUETOOTH_CONNECT." [L36360–36363; L36500–36503; L36181–36186]

### Enabling notifications via the CCCD [transfer-ble-data.html; BluetoothGatt.html]
- `boolean setCharacteristicNotification(BluetoothGattCharacteristic characteristic, boolean enable)`: "Enable or
  disable notifications/indications for a given characteristic. Once notifications are enabled…, an
  onCharacteristicChanged(BluetoothGatt,BluetoothGattCharacteristic,byte[]) callback will be triggered if the
  remote device indicates that the given characteristic has changed." Requires BLUETOOTH_CONNECT (same wording as
  above) [BluetoothGatt.html §setCharacteristicNotification, L36169–36186].
- The guide's documented procedure adds the descriptor write:
  `gatt.setCharacteristicNotification(characteristic, enabled)` then
  `descriptor = characteristic.getDescriptor(UUID.fromString(SampleGattAttributes.CLIENT_CHARACTERISTIC_CONFIG))`,
  `descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE`, `gatt.writeDescriptor(descriptor)`
  [transfer-ble-data.html, Kotlin sample L9352–9360].
- Descriptor write, API 33 change (verified): `writeDescriptor(BluetoothGattDescriptor)` (deprecated in API 33)
  → `int writeDescriptor(BluetoothGattDescriptor descriptor, byte[] value)`, returns the same
  BluetoothStatusCodes set as writeCharacteristic; `onDescriptorWrite` callback reports the result
  [BluetoothGatt.html §writeDescriptor, L36480–36533].
- **Caveats (documented facts only):** the literal CCCD UUID `00002902-0000-1000-8000-00805f9b34fb` and the byte
  values of `ENABLE_NOTIFICATION_VALUE` are NOT in the fetched files — they live in the BluetoothLeGatt sample
  (SampleGattAttributes) and on the BluetoothGattDescriptor reference page (not fetched). **OPEN** for byte-level
  verification; the procedure itself is fully documented as above. (Cross-source note: r01 cites the CCCD UUID
  from the code-verified reference implementation `GattTransport.kt:33` — code-verified there.)

### GATT callback threading and timeouts — partially OPEN
- The fetched reference pages (BluetoothGatt/BluetoothGattCharacteristic) contain **no statement** about which
  thread callbacks are delivered on, and no statement about operation serialization; there is also no documented
  GATT-operation timeout. Only indirectly: `ERROR_GATT_WRITE_REQUEST_BUSY` implies one write in flight
  [L36401]. → Threading/serialization/timeout behavior stays **OPEN** (BluetoothGattCallback reference page not
  fetched). The only officially documented Bluetooth timeout in the fetched corpus remains the RFCOMM
  `connect()` ~12 s timeout [connect-bluetooth-devices.html L9166]. (Cross-source note: r01 documents the
  reference implementation's own timeouts as code facts.)

### RFCOMM / classic Bluetooth [connect-bluetooth-devices.html §"Connect as a client", L9144–9172; BluetoothDevice.html §createRfcommSocketToServiceRecord, L38741–38802]
- Client procedure: get a `BluetoothSocket` via `device.createRfcommSocketToServiceRecord(UUID)`; the UUID "must
  match the UUID used by the server device… hard-code the UUID string into your app" [L9149–9158].
- `socket.connect()`: "a blocking call. After a client calls this method, the system performs an SDP lookup to find
  the remote device with the matching UUID. If the lookup is successful and the remote device accepts the
  connection, it shares the RFCOMM channel… and connect() returns. If the connection fails, or if the connect()
  method **times out (after about 12 seconds)**, then the method throws an IOException." [L9159–9167]
  → Run on a worker thread, not the UI thread [L9170–9172].
- Reference: createRfcommSocketToServiceRecord creates "an RFCOMM socket ready to start a secure outgoing
  connection to this remote device using SDP lookup of uuid… connect()… will also perform an SDP lookup of the
  given uuid to determine which channel to connect to. The remote device will be authenticated and communication
  on the socket will be encrypted." Throws IOException "on error, for example Bluetooth not available, or
  insufficient permissions" [L38755–38798].
- **Well-known SPP UUID (doc-pinned): `00001101-0000-1000-8000-00805F9B34FB`** [L38774–38776]
  ⚠ Correction to the original task brief: the UUID `0000110b-…` is NOT SPP per the official docs; the doc-pinned
  SPP UUID is 00001101-…. Bose earbuds expose vendor-specific RFCOMM channels (see r01 §6: BMAP SDP UUID
  `00000000-deca-fade-deca-deafdecacaff`, advertised channel 14 is the status beacon, real BMAP channel 2).
- Cancel discovery before connecting: "Cancel discovery because it otherwise slows down the connection"
  [connect-bluetooth-devices.html L9188, example L9186–9197].
- Pairing is automatic and implicit: "If the two devices have not been previously paired, then the Android framework
  automatically shows a pairing request notification or dialog… your RFCOMM connection attempt gets blocked until
  the user has successfully paired the two devices, and the attempt fails if the user rejects pairing, or if the
  pairing process fails or times out." [L8953–8959]
- Closing/cancellation: socket close semantics for an in-progress blocking `connect()` — **round-3 check pending.**

---

## (c) Emulator reality — fetched official evidence
- **Exact finding: the fetched emulator page contains NO statement about Bluetooth at all** — neither a
  capabilities claim nor a limitation claim (case-insensitive search for "bluetooth": zero hits).
  Therefore the official docs fetched so far neither confirm nor deny BLE/GATT support on the emulator image.
  [emulator.html, verified 2026-12-16; grep 'bluetooth' → 0 matches]
- Consequence: every claim about emulator BLE behavior (virtual controller/"root canal", pairing with host or
  virtual devices, GATT to real earbuds impossible) remains **experiment-pending** — to be closed by an actual
  API 35 google_apis emulator session (BluetoothAdapter presence, getBondedDevices on emulator, tile add flow),
  not by citation. What remains safely testable on the emulator per the fetched docs: instrumented tests in
  general ("can be run on real devices or emulators" [instrumented-tests.html L8599]) incl. tiles, UI, state
  machine via the in-app simulator; screenshot capture via emulator extended controls or UI Automator
  takeScreenshot [emulator.html L9437–9440; uiautomator.html L8871–8898].
- Real-hardware-only (per project release gate): actual GATT/RFCOMM to the bonded earbuds.

## (d) Instrumented testing — essentials from the fetched official docs

### Runner + project wiring [instrumented-tests.html]
- "Instrumented tests run on Android devices, whether physical or emulated. As such, they can take advantage of
  the Android framework APIs… they run much more slowly." [L8473–8476]. Also: "Instrumented tests can be run on
  real devices or emulators." [§Run instrumented tests, L8597–8600].
- Instrumented tests are "initialized in a special environment that gives them access to an instance of
  Instrumentation. This class provides access to the application context and APIs to manipulate the app under
  test." [L8481–8484]. Test sources live in `module-name/src/androidTest/java/` [L8487–8489].
- JUnit 4: specify `testInstrumentationRunner "androidx.test.runner.AndroidJUnitRunner"` in
  `defaultConfig` [L8515–8524]; test classes use `@RunWith(AndroidJUnit4::class)` [L8530–85334].
  AndroidX Test bundles the JUnit 4 runner plus "APIs for functional UI tests such as Espresso, UI Automator and
  Compose test." [L8491–8494].

### Compose testing [compose-testing.html]
- Dependencies: `androidTestImplementation("androidx.compose.ui:ui-test-junit4:…")`; `ui-test-manifest` is
  "Needed for createComposeRule(), but not for createAndroidComposeRule<YourActivity>()" (debugImplementation)
  [L10059–10064].
- The module "includes a ComposeTestRule and an implementation for Android called AndroidComposeTestRule. Through
  this rule you can set Compose content or access the activity. You construct the rules using factory functions,
  either createComposeRule or, if you need access to an activity, createAndroidComposeRule." [L10066–10070]
- Typical test pattern (doc sample): `composeTestRule.setContent { … }`, then
  `composeTestRule.onNodeWithText("Continue").performClick()`,
  `composeTestRule.onNodeWithText("Welcome").assertIsDisplayed()` [L10075–10092].
- Sub-docs referenced but NOT fetched → **OPEN**: onNodeWithTag/testTag semantics (semantics + testing-apis
  subpages), synchronization behavior of the rule (synchronization subpage).

### UI Automator [uiautomator.html — documents the MODERN API (uiautomator 2.4.0-alpha05, L8564–8576)]
- Entry point: wrap test logic in the `uiAutomator { … }` scope ("uiAutomator test scope"); older API was
  `UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())` (migration table) [L8584–8586, L8939–8953].
- Finding/waiting: `onElement { predicate }` returns the first matching element "within a default timeout" and
  throws if none found; `onElementOrNull { predicate }` returns null instead of throwing (optional elements)
  [L8608–8631]. Predicates on text (`textAsString()`), content description, and `viewIdResourceName` [L8603–8623].
- App lifecycle: `startApp(pkg)`, `startActivity(Activity::class.java)`, `startActivityIntent(intent)`,
  `clearAppData()` [L8731–8742].
- Watchers (useful for the BLUETOOTH_CONNECT dialog): `watchFor(PermissionDialog) { clickAllow() }` (or
  `clickDeny()`) handles permission dialogs during the flow [L8744–8775].
- Screenshots: `device.activeWindow().takeScreenshot()` (whole active window) and `onElement { … }.takeScreenshot()`,
  then `bitmap.saveToFile(File("/sdcard/Download/…png"))` [§Screenshots and visual assertions, L8871–8898].
  Multi-window inspection: `windows()` [L8851–8869].
- **Quick Settings automation: NOT in the fetched doc.** `openQuickSettings()` (older UiDevice API) does not
  appear in uiautomator.html; no QS-specific API is documented there. → QS access must be verified against the
  UiDevice reference page (not fetched) or done by coordinate swipes/notification-shade expansion — **OPEN**.
- adb `screencap`/`screenrecord`: not in the fetched files → **OPEN** (adb doc not fetched). The emulator
  extended controls "Take screenshot" button is documented [emulator.html L9437–9440].

## (e) Background execution restrictions relevant to tiles/GATT — OPEN (scoped)
- None of the fetched pages state background-execution rules for tiles/GATT (no Doze content in bound-services.html
  or emulator.html). bound-services.html only cross-links the FGS restriction pages in its navigation
  ("Restrictions on starting a foreground service from the background", L4312–4314) without stating the rules.
  → Item stays **OPEN**; needs a targeted fetch of /develop/background-work/services/fgs/restrictions-bg-start
  and /training/monitoring-device-state/doze-standby. Doc-grounded adjacent fact: a purely bound service is
  destroyed when the last client unbinds [bound-services.html L8889–8890] — i.e. TileService teardown between
  listening windows is expected behavior, so GATT handles must not be owned by the TileService instance.

---

## Corrections vs. original task brief
1. SPP UUID: official doc pins `00001101-0000-1000-8000-00805F9B34FB` (not `0000110b-…`).
2. `connectGatt(Context, boolean, callback[, transport])` is deprecated in API 37 in favor of
   `connectGatt(BluetoothGattConnectionSettings, Executor, callback)` — irrelevant for target 35 but avoid the
   pattern in future upgrades.
3. The fetched current reference shows `TileService.onClick()` without a privacy parameter; locked-device handling
   goes through `isLocked()`/`unlockAndRun(Runnable)`, both documented (see (a)).

## OPEN items (remaining, after round-3 deltas)
1. requestAddTileService auto-deny threshold after repeated user denials — not documented (stays OPEN).
2. BluetoothStatusCodes numeric values (page not fetched); CCCD UUID/byte values from official sample
   (byte-level verification OPEN; cross-covered code-verified via r01 `GattTransport.kt:33`).
3. GATT callback threading/serialization/timeout official statements (BluetoothGattCallback page not fetched;
   cross-covered by r01 code facts).
4. Compose onNodeWithTag/synchronization subpages (not fetched; standard semantics assumed).
5. UiDevice `openQuickSettings()` existence in current API (not in fetched modern UI Automator doc); adb
   screencap details (adb doc not fetched — but adb screencap is proven working on our emulator, see
   acceptance/evidence/boot-sanity.png).
6. Emulator BLE/GATT capabilities — official doc silent (zero bluetooth mentions in emulator.html);
   experiment-pending (planned in the E-test wave).
7. Doze/FGS background restrictions for tile-triggered GATT — targeted fetch pending.
8. Exact Bose earbuds service/characteristic UUIDs — answered by r01 (not a platform-doc question).
9. TileService process cold start sentence (binding starting a process) — emulator experiment pending.
