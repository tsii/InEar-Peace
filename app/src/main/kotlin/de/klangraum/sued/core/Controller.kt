package de.klangraum.sued.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Transport-agnostic logical controller for the Klangraum Süd awareness control
 * (docs/SPEC-core.md is binding).
 *
 * Responsibilities:
 *  - sessions/generations: every connection gets a fresh generation; responses
 *    for unknown/cancelled requests or old generations are ignored (STALE,
 *    DUP, OTHER never reset a running session);
 *  - intent and confirmed device state: state changes only after a confirmed
 *    read-back;
 *  - per-activation snapshot: taken (by reading) before the first write of a
 *    conscious activation, write-protected against later slider movements,
 *    durable across DOWN/COLD;
 *  - OFF semantics: immediate logical OFF, cancel in-flight ordering and
 *    drafts, re-read, restore only the app's own still-effective changes,
 *    verify, and correct a write that lands after OFF;
 *  - drafts with an injectable debounce clock ([scope]/[debounceMs]); no real
 *    sleeping in tests;
 *  - open restore (`0N!`) after one failing restore write, resolved only by a
 *    manual retry ([onRetry]); no automatic retries;
 *  - separable mode/attenuation vs EQ restores (per-field [ProfileChange]).
 */
class Controller(
    private val port: DevicePort,
    private val scope: CoroutineScope,
    private val debounceMs: Long = 300L,
    durable: DurableState? = null,
) : DevicePort.Callback {

    /**
     * Diagnostics hook: fires once per logical write attempt at the moment the
     * write is issued to the port (including attempts that will fail).
     */
    var writeObserver: ((target: String) -> Unit)? = null

    private var deviceId: String? = durable?.deviceId
    private var generation: Int = 0
    private var requestCounter: Long = 0

    /** All requests with id <= cancelledBelow are dead (OFF/DOWN cancelled them). */
    private var cancelledBelow: Long = 0

    private var intentState: IntentState = IntentState.Off
    private var appProfile: EqProfile = EqProfile.NEUTRAL

    /** EQ profile preselected for the next activation (see [preselectedProfile]). */
    private var preselection: EqProfile = EqProfile.NEUTRAL

    /** Last confirmed device profile; null = unknown ("?"). */
    private var deviceCache: DeviceReading? = null

    /** Restore baseline of the current activation; null = nothing to restore. */
    private var snapshot: DeviceReading? = durable?.snapshot

    /** Last confirmed app-applied profile change (own-change detection). */
    private var lastAppWrite: ProfileChange? = durable?.lastAppWrite

    /** OFF with an open (failed) restore, awaiting manual retry. */
    private var openRestore = false

    /** A foreign change touched only the EQ; EQ is excluded from the restore. */
    private var eqForeign: Boolean = durable?.eqForeign ?: false

    /** A cancelled APPLY write that may still land on the device. */
    private var possiblyLanding: ProfileChange? = null

    private var pendingDraft: Int? = null
    private var draftJob: Job? = null

    private var restoreCorrections = 0

    private enum class ReadPurpose {
        RECOVERY, OFF_CHECK, SNAPSHOT_FOR_SET, CONFIRM_APPLY, CONFIRM_RESTORE, AFTER_FAILED_RESTORE
    }

    private enum class WritePurpose { APPLY, RESTORE }

    private sealed class Pending {
        data class Read(
            val purpose: ReadPurpose,
            val expected: ProfileChange? = null,
            val level: Int? = null,
        ) : Pending()

        data class Write(
            val purpose: WritePurpose,
            val change: ProfileChange,
            val target: String,
            val level: Int? = null,
        ) : Pending()
    }

    private val pendingOps = HashMap<Long, Pending>()

    // ------------------------------------------------------------------ labels

    /** Trace/UI label of the intent ("0N", "6S", "10N", "0N!"). */
    val intentLabel: String
        get() = when (val i = intentState) {
            is IntentState.Off -> "0${appProfile.letter}"
            is IntentState.Active -> "${i.level}${i.profile.letter}"
            IntentState.OffOpenRestore -> "0N!"
        }

    /**
     * EQ profile preselected for the next activation. While OFF the intent
     * label always shows "0N" (Neutral preselected per SPEC); a profile chosen
     * while off is a PRESELECTION only (no write, no activation) and becomes
     * the profile of the next conscious activation.
     */
    val preselectedProfile: EqProfile
        get() = preselection

    /** Trace/UI label of the confirmed device profile ("M", "X", "?", "6N", "2S"). */
    val deviceProfileLabel: String
        get() = deviceCache?.let(::labelFor) ?: "?"

    private fun labelFor(reading: DeviceReading): String = when (reading.kind) {
        ProfileKind.PERSONAL_MUSIC -> "M"
        ProfileKind.FOREIGN_MUSIC -> "X"
        ProfileKind.AWARENESS -> "${reading.attenuation}${EqProfile.forBands(reading.eq)?.letter ?: "?"}"
    }

    // ------------------------------------------------------------ UI entry points

    /**
     * Conscious launcher call (OPEN). Exactly the app-controlled EQ profile goes
     * to Neutral: active with S -> one write `nN` (level kept); already N or
     * off -> no write (Neutral is only a preselection while off).
     */
    fun onOpen() {
        val active = intentState as? IntentState.Active ?: run {
            preselection = EqProfile.NEUTRAL // preselection only: no write, no activation
            return
        }
        if (appProfile == EqProfile.NEUTRAL) return
        cancelDraft()
        appProfile = EqProfile.NEUTRAL
        preselection = EqProfile.NEUTRAL
        applyLevel(active.level)
    }

    /** Opening the tile dialog only: never activates, never writes. */
    fun onPanel() = Unit

    /** Lifecycle event: not a launcher call, never activates. */
    fun onRotate() = Unit

    /** Lifecycle event: not a launcher call, never activates. */
    fun onResume() = Unit

    /** Conscious level n (SETn). Level <= 0 takes the OFF path. */
    fun onSetLevel(level: Int) {
        if (level <= 0) {
            offRequested()
            return
        }
        cancelDraft()
        if (openRestore) {
            // A conscious activation resolves the open-restore flag but KEEPS
            // the original pre-activation snapshot as restore baseline: never
            // re-baseline to the failed-restore device state (P2-3).
            openRestore = false
            intentState = IntentState.Off
        } else if (possiblyLanding != null) {
            // A new conscious activation supersedes the unresolved landing.
            clearRestore()
        }
        appProfile = preselection
        if (snapshot == null) {
            // Snapshot rule: read before the first write of the activation.
            issueRead(ReadPurpose.SNAPSHOT_FOR_SET, level = level)
        } else {
            applyLevel(level)
        }
    }

    /** Choose Sprache (SPEECH): keep level, switch the app profile to S. */
    fun onSpeech() {
        val active = intentState as? IntentState.Active ?: run {
            preselection = EqProfile.SPRACHE // preselection only; never activates, label stays "0N"
            return
        }
        cancelDraft()
        appProfile = EqProfile.SPRACHE
        preselection = EqProfile.SPRACHE
        applyLevel(active.level)
    }

    /**
     * Slider draft (DRAG). Buffered until the debounce clock expires; never
     * applied before DRAIN; cleared by OFF/DOWN; the snapshot stays untouched.
     */
    fun onDrag(level: Int) {
        pendingDraft = level
        draftJob?.cancel()
        draftJob = scope.launch {
            delay(debounceMs)
            val draft = pendingDraft ?: return@launch
            pendingDraft = null
            onSetLevel(draft)
        }
    }

    /** Off-tile command (OFF). Same path as slider zero. Never a toggle. */
    fun onOff() = offRequested()

    /** Slider position 0 (ZERO). Same path as the off tile. */
    fun onSliderZero() = offRequested()

    /** Manual retry of an open restore (RETRY). No-op in confirmed state. */
    fun onRetry() {
        if (!openRestore || snapshot == null) return
        startRestore()
    }

    /** Durable state for COLD restarts. */
    fun exportDurable(): DurableState = DurableState(deviceId, snapshot, lastAppWrite, eqForeign)

    // ------------------------------------------------------------------ OFF path

    private fun offRequested() {
        intentState = IntentState.Off
        appProfile = EqProfile.NEUTRAL
        preselection = EqProfile.NEUTRAL
        restoreCorrections = 0
        cancelTransient()
        if (snapshot != null) {
            // Re-read, then undo only the app's own still-effective changes.
            issueRead(ReadPurpose.OFF_CHECK)
        }
        // Confirmed idle state: idempotent, no write.
    }

    private fun cancelTransient() {
        val inFlightApply =
            pendingOps.values.filterIsInstance<Pending.Write>().firstOrNull { it.purpose == WritePurpose.APPLY }
        if (inFlightApply != null) possiblyLanding = inFlightApply.change
        cancelDraft()
        cancelledBelow = requestCounter
        pendingOps.clear()
    }

    private fun cancelDraft() {
        draftJob?.cancel()
        draftJob = null
        pendingDraft = null
    }

    private fun clearRestore() {
        snapshot = null
        lastAppWrite = null
        openRestore = false
        eqForeign = false
        possiblyLanding = null
        restoreCorrections = 0
        intentState = IntentState.Off
    }

    // --------------------------------------------------------------- port calls

    private fun issueRead(purpose: ReadPurpose, expected: ProfileChange? = null, level: Int? = null) {
        val id = ++requestCounter
        pendingOps[id] = Pending.Read(purpose, expected, level)
        port.requestRead(id, generation)
    }

    private fun issueWrite(purpose: WritePurpose, change: ProfileChange, target: String, level: Int? = null) {
        writeObserver?.invoke(target)
        val id = ++requestCounter
        pendingOps[id] = Pending.Write(purpose, change, target, level)
        port.requestWrite(id, generation, change)
    }

    private fun applyLevel(level: Int) {
        val change = ProfileChange(mode = Mode.AWARENESS, attenuation = level, eq = appProfile.bands)
        issueWrite(WritePurpose.APPLY, change, "$level${appProfile.letter}", level)
    }

    private fun startRestore() {
        val snap = snapshot ?: return
        val change = ProfileChange(
            mode = snap.mode,
            attenuation = if (snap.mode == Mode.AWARENESS) snap.attenuation else null,
            eq = if (eqForeign) emptyMap() else snap.eq,
        )
        issueWrite(WritePurpose.RESTORE, change, restoreTargetLabel(snap))
    }

    private fun restoreTargetLabel(snap: DeviceReading): String = labelFor(snap)

    // ------------------------------------------------------------- port events

    override fun onConnected(deviceId: String) {
        if (this.deviceId == null) this.deviceId = deviceId
        // Never apply an old snapshot to a newly identified device.
        if (snapshot != null && deviceId != this.deviceId) clearRestore()
        // Every real reconnect (LINK, COLD, PAIR) starts logically OFF.
        intentState = IntentState.Off
        appProfile = EqProfile.NEUTRAL
        preselection = EqProfile.NEUTRAL
        generation = port.createGeneration()
        cancelTransient()
        issueRead(ReadPurpose.RECOVERY)
    }

    override fun onDisconnected() {
        // DOWN: clear intent, drafts, deferred repeats; profile becomes "?".
        // The snapshot and lastAppWrite are durable and survive DOWN.
        intentState = IntentState.Off
        appProfile = EqProfile.NEUTRAL
        preselection = EqProfile.NEUTRAL
        deviceCache = null
        cancelTransient()
    }

    override fun onReadResult(requestId: Long, generation: Int, reading: DeviceReading?) {
        val op = pendingOps.remove(requestId) as? Pending.Read ?: return
        if (generation != this.generation || requestId <= cancelledBelow) return
        if (reading == null) return // read failed: keep the previous confirmed state
        deviceCache = reading
        when (op.purpose) {
            ReadPurpose.RECOVERY -> handleRecovery(reading)
            ReadPurpose.OFF_CHECK -> handleOffCheck(reading)
            ReadPurpose.SNAPSHOT_FOR_SET -> {
                snapshot = reading
                eqForeign = false
                applyLevel(op.level!!)
            }
            ReadPurpose.CONFIRM_APPLY -> handleConfirmApply(op.expected!!, reading, op.level!!)
            ReadPurpose.CONFIRM_RESTORE -> handleConfirmRestore(op.expected!!, reading)
            ReadPurpose.AFTER_FAILED_RESTORE -> handleAfterFailedRestore(reading)
        }
    }

    override fun onWriteResult(requestId: Long, generation: Int, change: ProfileChange, success: Boolean) {
        val op = pendingOps.remove(requestId) as? Pending.Write ?: return
        if (generation != this.generation || requestId <= cancelledBelow) return
        when (op.purpose) {
            WritePurpose.APPLY ->
                // Even a reported failure is verified by reading: the write may
                // have been transmitted and landed anyway.
                issueRead(ReadPurpose.CONFIRM_APPLY, expected = op.change, level = op.level)
            WritePurpose.RESTORE ->
                if (success) {
                    issueRead(ReadPurpose.CONFIRM_RESTORE, expected = op.change)
                } else {
                    issueRead(ReadPurpose.AFTER_FAILED_RESTORE)
                }
        }
    }

    override fun onNotification(generation: Int, deviceId: String, reading: DeviceReading) {
        if (deviceId != this.deviceId) return // OTHER: unrelated device
        if (generation != this.generation) return // STALE: old generation
        if (pendingOps.isNotEmpty()) return // mid-operation: notifications change nothing
        if (reading == deviceCache) return // DUP: a duplicate changes nothing (rule 2)
        when (intentState) {
            is IntentState.Active -> handleNotificationActive(reading)
            IntentState.Off -> handleNotificationOff(reading)
            IntentState.OffOpenRestore -> deviceCache = reading
        }
    }

    // ------------------------------------------------------------- read handlers

    private fun handleRecovery(reading: DeviceReading) {
        val snap = snapshot ?: return // fresh session: nothing to restore
        when {
            reading == snap -> if (possiblyLanding == null) clearRestore() // original already present
            lastAppWrite?.matches(reading) == true -> startRestore() // own changes still effective
            reading.mode == Mode.AWARENESS -> startRestore() // app-applied state
            else -> clearRestore() // foreign values win (LINK_X): no write
        }
    }

    private fun handleOffCheck(reading: DeviceReading) {
        val snap = snapshot ?: return
        when {
            reading == snap -> if (possiblyLanding == null) clearRestore() // already original
            lastAppWrite?.matches(reading) == true -> startRestore() // undo own changes
            reading.mode == Mode.AWARENESS -> startRestore()
            else -> clearRestore() // foreign values won: nothing to undo
        }
    }

    private fun handleConfirmApply(expected: ProfileChange, reading: DeviceReading, level: Int) {
        // Per-field confirm: mode+attenuation landed is enough for the write to
        // count as landed; a deviating EQ means a foreign EQ change raced the
        // write and is excluded from the coming restore (rule 10).
        val modeAttenuationLanded =
            (expected.mode == null || reading.mode == expected.mode) &&
                (expected.attenuation == null || reading.attenuation == expected.attenuation)
        if (!modeAttenuationLanded) return // write did not land: keep confirmed state
        if (expected.eq.isNotEmpty()) {
            if (reading.eq == expected.eq) {
                // The app re-asserted its own EQ and it confirmed: the EQ is
                // app-controlled again — a previous foreign EQ change is
                // resolved (P1-B), the next restore includes the EQ.
                eqForeign = false
            } else {
                // A foreign EQ change raced the write: the EQ is excluded from
                // the coming restore (rule 10).
                eqForeign = true
            }
        }
        lastAppWrite = expected
        if (!eqForeign) EqProfile.forBands(reading.eq)?.let { appProfile = it }
        intentState = IntentState.Active(level, appProfile)
    }

    private fun handleConfirmRestore(expected: ProfileChange, reading: DeviceReading) {
        if (expected.matches(reading)) {
            restoreCorrections = 0
            // Keep the restore target while a cancelled write may still land.
            if (possiblyLanding == null) clearRestore()
            return
        }
        when {
            reading.mode == Mode.AWARENESS && restoreCorrections < MAX_RESTORE_CORRECTIONS -> {
                // A write already transmitted landed after OFF: correct it.
                restoreCorrections++
                startRestore()
            }
            reading.mode != Mode.AWARENESS -> clearRestore() // foreign values won
            else -> {
                openRestore = true
                intentState = IntentState.OffOpenRestore
            }
        }
    }

    private fun handleAfterFailedRestore(reading: DeviceReading) {
        if (reading == snapshot) {
            clearRestore() // already back at the snapshot: open restore resolved
            return
        }
        // FAILOFF: device keeps the app state, restore write target recorded,
        // intent 0N! — resolved only by a manual retry.
        openRestore = true
        intentState = IntentState.OffOpenRestore
    }

    // ------------------------------------------------------- notification handlers

    private fun handleNotificationActive(reading: DeviceReading) {
        when {
            lastAppWrite?.matches(reading) == true -> deviceCache = reading // own state / DUP
            reading.mode == Mode.MUSIC -> {
                // EXTERNAL: any foreign music state while active — including an
                // external return to the snapshot M (P0: the app never fights a
                // foreign music state, even its own original one). Intent off,
                // foreign values win, no write, the saved restore is discarded.
                intentState = IntentState.Off
                appProfile = EqProfile.NEUTRAL
                preselection = EqProfile.NEUTRAL
                deviceCache = reading
                clearRestore()
            }
            else -> {
                // Awareness-mode deviation from what the app wrote.
                val last = lastAppWrite
                if (last != null && reading.attenuation == last.attenuation) {
                    // Foreign change of only the EQ: must not block reverting the
                    // attenuation; the EQ is excluded from the coming restore.
                    eqForeign = true
                } else {
                    // Foreign change of the attenuation (or of the whole
                    // awareness state): foreign values win, no fighting back.
                    // The app stops being active; the snapshot is kept so OFF can
                    // still undo the app's own still-effective changes.
                    intentState = IntentState.Off
                    appProfile = EqProfile.NEUTRAL
                    preselection = EqProfile.NEUTRAL
                }
                deviceCache = reading
            }
        }
    }

    private fun handleNotificationOff(reading: DeviceReading) {
        when {
            lastAppWrite?.matches(reading) == true -> deviceCache = reading // own echo / DUP
            reading == snapshot -> {
                deviceCache = reading
                if (possiblyLanding == null) clearRestore()
            }
            possiblyLanding != null && snapshot != null && reading.mode == Mode.AWARENESS -> {
                // Post-landing correction — ONLY for a cancelled own write that
                // landed after OFF (P1-A). Any other awareness echo in the
                // off state (e.g. a foreign attenuation state) is cache-only:
                // no unsolicited write without a user action (rule 2/8).
                possiblyLanding = null
                startRestore()
            }
            else -> {
                deviceCache = reading
                if (snapshot != null) clearRestore()
            }
        }
    }

    companion object {
        /** Upper bound for post-landing corrections within one OFF (deterministic guard). */
        const val MAX_RESTORE_CORRECTIONS = 2
    }
}
