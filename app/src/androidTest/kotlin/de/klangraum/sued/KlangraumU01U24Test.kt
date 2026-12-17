package de.klangraum.sued

import android.content.pm.ActivityInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.klangraum.sued.app.ConnectionState
import de.klangraum.sued.app.SimFault
import de.klangraum.sued.core.EqBand
import de.klangraum.sued.core.EqProfile
import de.klangraum.sued.core.Mode
import de.klangraum.sued.sim.SimEqState
import de.klangraum.sued.sim.SimMode
import de.klangraum.sued.tiles.OffTileService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class KlangraumU01U24Test {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private lateinit var h: Harness
    private lateinit var uiAuto: UiAuto

    @Before
    fun setUp() {
        h = Harness(composeRule)
        uiAuto = UiAuto()
    }

    @After
    fun tearDown() {
        h.shutdown()
    }

    private fun assertStatusContains(text: String) {
        composeRule.onNode(
            androidx.compose.ui.test.hasText(text, substring = true) and
                androidx.compose.ui.test.hasAnyAncestor(
                    androidx.compose.ui.test.hasTestTag("txtStatus"),
                ),
        ).assertExists()
    }

    // ------------------------------------------------------------------ U01

    @Test
    fun u01_ersterStartOhneHardwareBerechtigungVerweigert() {
        h.revokeBluetoothConnect()
        h.waitUntil { h.nodeExists("btnConnect") }
        assertFalse(h.viewModel.uiState.value.isSimulator)

        uiAuto.dismissSystemPrompts()
        h.click("btnConnect")
        val denied = uiAuto.clickAny(
            listOf("Don't allow", "Don’t allow", "Nicht zulassen", "Deny", "Ablehnen"),
            timeoutMs = 10_000,
        )
        assertTrue("real BLUETOOTH_CONNECT permission dialog was not reachable", denied)

        h.waitUntil {
            h.viewModel.uiState.value.connection == ConnectionState.NEEDS_PERMISSION
        }
        assertStatusContains("Berechtigung fehlt")
        h.node("btnPermissionRetry").assertIsDisplayed()
        assertFalse(h.viewModel.uiState.value.isSimulator)
        assertEquals("simulator must never start implicitly", 0, h.simProvider.createCount.get())
        assertFalse(h.nodeExists("bannerSimulation"))
    }

    // ------------------------------------------------------------------ U02

    @Test
    fun u02_simulationAuswaehlenUndStufeSechs() {
        h.startSimulatorWithConsent()
        val baseline = h.simProvider.lastPort!!.snapshot()
        assertEquals(SimMode.MUSIC, baseline.mode)
        assertEquals(SimEqState.PERSONAL, baseline.eq)
        assertEquals(7, baseline.mediaVolume)

        h.activateLevel(6)
        h.waitForSim { it.mode == SimMode.AWARENESS && it.attenuation == 6 }
        h.waitUntil { h.viewModel.uiState.value.confirmedLevel == 6 }

        h.node("txtLevel").assertTextContains("6")
        assertNull(h.viewModel.uiState.value.requestedLevel)
        assertEquals(6, h.viewModel.uiState.value.confirmedLevel)
        assertStatusContains("Stufe 6 bestätigt")
        println(
            "U02_STATE requested=${h.viewModel.uiState.value.requestedLevel} " +
                "confirmed=${h.viewModel.uiState.value.confirmedLevel} " +
                "intent=${h.viewModel.uiState.value.intentLevel}",
        )
        val device = h.simProvider.lastPort!!.snapshot()
        assertEquals(SimMode.AWARENESS, device.mode)
        assertEquals(6, device.attenuation)
        assertEquals(SimEqState.NEUTRAL, device.eq)
        assertEquals(7, device.mediaVolume)
        assertTrue(
            h.simProvider.lastPort!!.writes.any { it.mode == Mode.AWARENESS && it.attenuation == 6 },
        )
    }

    // ------------------------------------------------------------------ U03

    @Test
    fun u03_minusPlusUndGrenzen() {
        h.startSimulatorWithConsent()
        h.activateLevel(6)
        h.waitUntil { h.viewModel.uiState.value.confirmedLevel == 6 }

        for (expected in 7..10) {
            h.click("btnPlus")
            h.waitUntil { h.viewModel.uiState.value.intentLevel == expected }
        }
        h.node("txtLevel").assertTextContains("10")
        h.node("btnPlus").assertIsNotEnabled()

        for (expected in 9 downTo 0) {
            h.click("btnMinus")
            h.waitUntil { h.viewModel.uiState.value.intentLevel == expected }
        }
        h.node("txtLevel").assertTextContains("Aus")
        h.node("btnMinus").assertIsNotEnabled()
        h.waitForSim { it.mode == SimMode.MUSIC }

        val writes = h.simProvider.lastPort!!.writes
        assertTrue(writes.isNotEmpty())
        writes.forEach { change ->
            if (change.mode == Mode.AWARENESS) {
                val level = change.attenuation
                assertNotNull(level)
                assertTrue("level outside 1..10: $level", level!! in 1..10)
            }
        }
    }

    // ------------------------------------------------------------------ U04

    @Test
    fun u04_neutralZuSpracheGeraeteEqKorrekt() {
        h.startSimulatorWithConsent()
        h.activateLevel(5)
        h.waitUntil { h.viewModel.uiState.value.confirmedLevel == 5 }

        h.click("presetNeutral")
        h.click("presetSprache")
        h.waitForSim { it.eq == SimEqState(-2, 2, 1) }
        h.waitUntil { h.viewModel.uiState.value.preselectedProfile == EqProfile.SPRACHE }

        h.node("txtLevel").assertTextContains("5")
        h.node("presetSprache").assertIsSelected()
        val device = h.simProvider.lastPort!!.snapshot()
        assertEquals(5, device.attenuation)
        assertEquals(SimEqState(-2, 2, 1), device.eq)
        assertEquals(7, device.mediaVolume)
        val lastWrite = h.simProvider.lastPort!!.writes.last()
        assertEquals(EqProfile.SPRACHE.bands, lastWrite.eq)
        assertEquals(5, lastWrite.attenuation)
    }

    // ------------------------------------------------------------------ U05

    @Test
    fun u05_droehnenSanfteHoehenCustomEqUndReset() {
        h.startSimulatorWithConsent()
        h.activateLevel(4)
        h.waitUntil { h.viewModel.uiState.value.confirmedLevel == 4 }

        h.click("presetDroehnen")
        h.waitForSim { it.eq == SimEqState(-3, 0, 0) }
        assertEquals(SimEqState(-3, 0, 0), h.simProvider.lastPort!!.snapshot().eq)

        h.click("presetHoehen")
        h.waitForSim { it.eq == SimEqState(0, 0, -2) }
        assertEquals(SimEqState(0, 0, -2), h.simProvider.lastPort!!.snapshot().eq)

        h.click("btnCustomEq")
        h.setEqSlider(EqBand.BASS, -4)
        h.setEqSlider(EqBand.MID, 3)
        h.setEqSlider(EqBand.TREBLE, -2)
        val baselineEq = h.simProvider.lastPort!!.snapshot().eq
        h.click("btnApplyCustomEq")
        h.waitForSim { it.eq == SimEqState(-4, 3, -2) }
        val customWrite = h.simProvider.lastPort!!.writes.last()
        assertEquals(
            mapOf(EqBand.BASS to -4, EqBand.MID to 3, EqBand.TREBLE to -2),
            customWrite.eq,
        )

        // Applied custom EQ: reset must be a real device change back to the
        // session baseline (the preset active before the custom activation).
        val writesBeforeReset = h.writeCount()
        h.click("btnResetCustomEq")
        h.waitUntil { h.viewModel.uiState.value.customEq.values.all { it == 0 } }
        h.waitForSim { it.eq == baselineEq }
        h.awaitBusIdle()
        assertTrue("applied reset must write the device", h.writeCount() > writesBeforeReset)
        assertEquals(baselineEq, h.simProvider.lastPort!!.snapshot().eq)
        val resetWrite = h.simProvider.lastPort!!.writes.last()
        assertEquals(baselineEq.bass, resetWrite.eq[EqBand.BASS])
        assertEquals(baselineEq.mid, resetWrite.eq[EqBand.MID])
        assertEquals(baselineEq.treble, resetWrite.eq[EqBand.TREBLE])

        // Draft-only reset (no custom EQ applied): no device write at all.
        h.setEqSlider(EqBand.BASS, -4)
        val writesBeforeDraftReset = h.writeCount()
        val deviceBeforeDraftReset = h.simProvider.lastPort!!.snapshot().eq
        h.click("btnResetCustomEq")
        h.waitUntil { h.viewModel.uiState.value.customEq.values.all { it == 0 } }
        h.awaitBusIdle()
        Thread.sleep(300)
        assertEquals(writesBeforeDraftReset, h.writeCount())
        assertEquals(deviceBeforeDraftReset, h.simProvider.lastPort!!.snapshot().eq)
        println(
            "U05_RESET applied reset restored baseline $baselineEq with a real write; " +
                "draft-only reset left the device unchanged.",
        )
    }

    // ------------------------------------------------------------------ U06

    @Test
    fun u06_launcherOeffnenSetztNeutralGenauEinmal() {
        h.startSimulatorWithConsent()
        h.activateLevel(5)
        h.click("presetSprache")
        h.waitForSim { it.eq == SimEqState(-2, 2, 1) }
        val writesBefore = h.writeCount()

        h.relaunchViaLauncher()
        h.waitForSim { it.eq == SimEqState.NEUTRAL && it.mode == SimMode.AWARENESS }
        h.waitUntil { h.viewModel.uiState.value.preselectedProfile == EqProfile.NEUTRAL }

        assertEquals(writesBefore + 1, h.writeCount())
        val device = h.simProvider.lastPort!!.snapshot()
        assertEquals(5, device.attenuation)
        assertEquals(SimEqState.NEUTRAL, device.eq)
        h.node("txtLevel").assertTextContains("5")
    }

    // ------------------------------------------------------------------ U07

    @Test
    fun u07_rotationResumeUndKachelDialogSchreibenNicht() {
        h.startSimulatorWithConsent()
        h.activateLevel(4)
        h.waitUntil { h.viewModel.uiState.value.confirmedLevel == 4 }
        h.click("presetSprache")
        h.waitForSim { it.eq == SimEqState(-2, 2, 1) }
        val writesBefore = h.writeCount()
        val deviceBefore = h.simProvider.lastPort!!.snapshot()

        // Rotation recreates the activity with saved state, not a launcher open.
        composeRule.runOnUiThread {
            composeRule.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        h.waitUntil { composeRule.activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        composeRule.runOnUiThread {
            composeRule.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        h.waitUntil { composeRule.activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        Thread.sleep(300)

        // Resume without a launcher intent.
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        h.awaitBusIdle()
        Thread.sleep(300)

        assertEquals(writesBefore, h.writeCount())
        assertEquals(deviceBefore, h.simProvider.lastPort!!.snapshot())

        // The real tile-dialog content opens without any action.
        val dialog = h.showDialog()
        h.waitUntil { runCatching { h.dialogNode("btnCloseDialog").fetchSemanticsNode() }.isSuccess }
        h.dialogNode("txtLevel").assertTextContains("4")
        h.dialogNode("presetSprache").assertIsSelected()
        dialog.dismiss()
        h.awaitBusIdle()
        Thread.sleep(300)

        assertEquals(writesBefore, h.writeCount())
        assertEquals(deviceBefore, h.simProvider.lastPort!!.snapshot())
        h.node("txtLevel").assertTextContains("4")
        h.node("presetSprache").assertIsSelected()
    }

    // ------------------------------------------------------------------ U08

    @Test
    fun u08_ausStelltMWiederholtKeinSchreiben() {
        h.startSimulatorWithConsent()
        h.activateLevel(6)
        h.waitForSim { it.mode == SimMode.AWARENESS && it.attenuation == 6 }
        val writesBefore = h.writeCount()

        h.click("btnOff")
        h.waitForSim { it.mode == SimMode.MUSIC && it.eq == SimEqState.PERSONAL }
        h.waitUntil { h.viewModel.uiState.value.intentLevel == 0 }
        h.node("txtLevel").assertTextContains("Aus")
        assertEquals(7, h.simProvider.lastPort!!.snapshot().mediaVolume)
        val writesAfterFirstOff = h.writeCount()
        assertTrue(writesAfterFirstOff > writesBefore)

        // Confirmed idle: a repeated off is idempotent and issues no write.
        h.click("btnOff")
        h.awaitBusIdle()
        Thread.sleep(400)
        assertEquals(writesAfterFirstOff, h.writeCount())
        assertEquals(SimMode.MUSIC, h.simProvider.lastPort!!.snapshot().mode)
    }

    // ------------------------------------------------------------------ U09

    @Test
    fun u09_schiebereglerAufNullStelltBaselineWieder() {
        h.startSimulatorWithConsent()
        h.activateLevel(7)
        h.waitUntil { h.viewModel.uiState.value.confirmedLevel == 7 }
        h.click("presetSprache")
        h.waitForSim { it.mode == SimMode.AWARENESS && it.eq == SimEqState(-2, 2, 1) }

        h.setSlider(0)
        h.waitForSim { it.mode == SimMode.MUSIC && it.eq == SimEqState.PERSONAL }
        h.waitUntil { h.viewModel.uiState.value.intentLevel == 0 }

        h.node("txtLevel").assertTextContains("Aus")
        val device = h.simProvider.lastPort!!.snapshot()
        assertEquals(SimMode.MUSIC, device.mode)
        assertEquals(SimEqState.PERSONAL, device.eq)
        assertEquals(7, device.mediaVolume)
        val restore = h.simProvider.lastPort!!.writes.last()
        assertEquals(Mode.MUSIC, restore.mode)
        assertEquals(SimEqState.PERSONAL.bass, restore.eq[EqBand.BASS])
        assertNull(restore.attenuation)
        assertFalse(
            h.simProvider.lastPort!!.writes.any {
                it.mode == Mode.AWARENESS && it.attenuation == 0
            },
        )
    }

    // ------------------------------------------------------------------ U10

    @Test
    fun u10_kachelDialogSteuertUndHauptansichtUebernimmt() {
        h.startSimulatorWithConsent()
        h.activateLevel(4)
        h.waitUntil { h.viewModel.uiState.value.confirmedLevel == 4 }

        val dialog = h.showDialog()
        h.waitUntil { runCatching { h.dialogNode("btnCloseDialog").fetchSemanticsNode() }.isSuccess }
        h.setDialogSlider(8)
        h.waitUntil { h.viewModel.uiState.value.intentLevel == 8 }
        h.clickDialog("presetDroehnen")
        h.waitForSim { it.attenuation == 8 && it.eq == SimEqState(-3, 0, 0) }
        val writesAfterDialog = h.writeCount()
        assertTrue(writesAfterDialog > 0)

        dialog.dismiss()
        h.awaitBusIdle()
        Thread.sleep(400)

        // Mere resume of the main view adopts the values; no reset write.
        assertEquals(writesAfterDialog, h.writeCount())
        h.node("txtLevel").assertTextContains("8")
        h.node("presetDroehnen").assertIsSelected()
        assertEquals(8, h.simProvider.lastPort!!.snapshot().attenuation)
        assertEquals(SimEqState(-3, 0, 0), h.simProvider.lastPort!!.snapshot().eq)
    }

    // ------------------------------------------------------------------ U11

    @Test
    fun u11_produktiverAusKachelPfad() {
        h.startSimulatorWithConsent()
        h.activateLevel(6)
        h.waitForSim { it.mode == SimMode.AWARENESS && it.attenuation == 6 }
        val writesBefore = h.writeCount()

        val tile = OffTileService()
        tile.onClick()
        h.waitForSim { it.mode == SimMode.MUSIC && it.eq == SimEqState.PERSONAL }
        h.waitUntil { h.viewModel.uiState.value.intentLevel == 0 }
        val writesAfterFirst = h.writeCount()
        assertTrue(writesAfterFirst > writesBefore)

        // Off is idempotent, never a toggle.
        tile.onClick()
        h.awaitBusIdle()
        Thread.sleep(400)
        assertEquals(writesAfterFirst, h.writeCount())
        assertEquals(SimMode.MUSIC, h.simProvider.lastPort!!.snapshot().mode)
        assertEquals(7, h.simProvider.lastPort!!.snapshot().mediaVolume)
    }

    // ------------------------------------------------------------------ U12

    @Test
    fun u12_bewussterAppAufrufAusAusSchreibtNicht() {
        h.startSimulatorWithConsent()
        val baseline = h.simProvider.lastPort!!.snapshot()
        assertEquals(SimMode.MUSIC, baseline.mode)
        assertEquals(SimEqState.PERSONAL, baseline.eq)
        h.simProvider.lastPort!!.clearLog()

        h.relaunchViaLauncher()
        h.awaitBusIdle()
        Thread.sleep(500)

        assertTrue(h.simProvider.lastPort!!.writes.isEmpty())
        val device = h.simProvider.lastPort!!.snapshot()
        assertEquals(SimMode.MUSIC, device.mode)
        assertEquals(SimEqState.PERSONAL, device.eq)
        assertEquals(0, h.viewModel.uiState.value.intentLevel)
    }

    // ------------------------------------------------------------------ U13

    @Test
    fun u13_verbindungswegGeraetBehaeltAnpassungRueckkehrNachM() {
        h.startSimulatorWithConsent()
        h.activateLevel(6)
        h.waitForSim { it.mode == SimMode.AWARENESS && it.attenuation == 6 }

        h.injectFault(SimFault.DISCONNECT)
        h.waitUntil { h.viewModel.uiState.value.connection == ConnectionState.DISCONNECTED }
        val afterDown = h.simProvider.lastPort!!.snapshot()
        assertEquals(SimMode.AWARENESS, afterDown.mode)
        assertEquals(6, afterDown.attenuation)

        // Clear the injected fault, otherwise the new session would inject it
        // again. Reconnect through the regular UI path.
        h.injectFault(SimFault.DISCONNECT)
        val writesBeforeReconnect = h.allWrites().size
        h.click("btnConnect")
        h.waitUntil(12_000) { h.viewModel.uiState.value.connection == ConnectionState.CONNECTED }

        // Client expectation: the saved baseline M is restored on reconnect by
        // the controller's recovery path, without any activation by the app.
        h.waitForSim { it.mode == SimMode.MUSIC && it.eq == SimEqState.PERSONAL }
        h.awaitBusIdle()
        Thread.sleep(300)
        val reconnectWrites = h.allWrites().drop(writesBeforeReconnect)
        assertTrue("recovery must restore the saved baseline", reconnectWrites.isNotEmpty())
        assertTrue(
            "reconnect must not activate awareness",
            reconnectWrites.none { it.mode == Mode.AWARENESS },
        )
        val restore = reconnectWrites.last()
        assertEquals(Mode.MUSIC, restore.mode)
        assertNull(restore.attenuation)
        assertEquals(SimEqState.PERSONAL.bass, restore.eq[EqBand.BASS])
        assertEquals(SimEqState.PERSONAL.mid, restore.eq[EqBand.MID])
        assertEquals(SimEqState.PERSONAL.treble, restore.eq[EqBand.TREBLE])
        assertEquals(0, h.viewModel.uiState.value.intentLevel)
        val device = h.simProvider.lastPort!!.snapshot()
        assertEquals(SimMode.MUSIC, device.mode)
        assertEquals(SimEqState.PERSONAL, device.eq)
        assertEquals(7, device.mediaVolume)
    }

    // ------------------------------------------------------------------ U14

    @Test
    fun u14_fremdprofilBleibtUndAusStelltXWieder() {
        h.startSimulatorWithConsent()
        h.activateLevel(6)
        h.waitForSim { it.mode == SimMode.AWARENESS && it.attenuation == 6 }

        h.injectFault(SimFault.DISCONNECT)
        h.waitUntil { h.viewModel.uiState.value.connection == ConnectionState.DISCONNECTED }

        // Foreign takeover while the link is down, injected at the real input.
        h.simProvider.lastPort!!.injectFault(SimFault.EXTERNAL_CHANGE)
        h.waitForSim { it.mode == SimMode.MUSIC && it.eq == SimEqState.FOREIGN }
        val writesBeforeReconnect = h.allWrites().size

        h.injectFault(SimFault.DISCONNECT)
        h.click("btnConnect")
        h.waitUntil(12_000) { h.viewModel.uiState.value.connection == ConnectionState.CONNECTED }
        h.waitForSim { it.eq == SimEqState.FOREIGN }
        h.awaitBusIdle()
        Thread.sleep(400)
        assertEquals(writesBeforeReconnect, h.allWrites().size)
        assertEquals(SimEqState.FOREIGN, h.simProvider.lastPort!!.snapshot().eq)

        // OFF must not overwrite the foreign profile.
        h.click("btnOff")
        h.awaitBusIdle()
        Thread.sleep(400)
        assertEquals(writesBeforeReconnect, h.allWrites().size)
        val device = h.simProvider.lastPort!!.snapshot()
        assertEquals(SimMode.MUSIC, device.mode)
        assertEquals(SimEqState.FOREIGN, device.eq)
    }

    // ------------------------------------------------------------------ U15

    @Test
    fun u15_ausWaehrendSchiebereglerEntwurfKeineWiederbelebung() {
        h.startSimulatorWithConsent()
        h.activateLevel(5)
        h.waitUntil { h.viewModel.uiState.value.confirmedLevel == 5 }
        h.injectFault(SimFault.DELAYED_RESPONSE)

        // Draft only: do not finish the slider gesture, then go off.
        h.setProgressForTest(8)
        h.click("btnOff")
        h.awaitBusIdle()
        h.waitUntil { h.viewModel.uiState.value.intentLevel == 0 }

        // Drain delayed responses and debounce timers.
        Thread.sleep(1_200)
        h.awaitBusIdle()

        val device = h.simProvider.lastPort!!.snapshot()
        assertEquals(SimMode.MUSIC, device.mode)
        assertEquals(SimEqState.PERSONAL, device.eq)
        assertEquals(7, device.mediaVolume)
        assertFalse(
            h.simProvider.lastPort!!.writes.any {
                it.mode == Mode.AWARENESS && it.attenuation == 8
            },
        )
        assertEquals(0, h.viewModel.uiState.value.intentLevel)
        // The external OFF must clear the local slider draft: the display shows
        // the confirmed off state, never the dead draft 8.
        h.node("txtLevel").assertTextEquals("Aus")
    }

    // ------------------------------------------------------------------ U16

    @Test
    fun u16_fremdwechselKeineGegenwehrUndSichtbarerStatus() {
        h.startSimulatorWithConsent()
        h.activateLevel(5)
        h.waitUntil { h.viewModel.uiState.value.confirmedLevel == 5 }
        val writesBefore = h.writeCount()

        h.injectFault(SimFault.EXTERNAL_CHANGE)
        h.waitUntil { h.viewModel.uiState.value.intentLevel == 0 }
        h.awaitBusIdle()
        Thread.sleep(500)

        assertEquals(writesBefore, h.writeCount())
        val device = h.simProvider.lastPort!!.snapshot()
        assertEquals(SimMode.MUSIC, device.mode)
        assertEquals(SimEqState.FOREIGN, device.eq)
        h.node("txtLevel").assertTextContains("Aus")
        h.node("txtStatus").assertExists()
        assertEquals(0, h.viewModel.uiState.value.intentLevel)
    }

    // ------------------------------------------------------------------ U17

    @Test
    fun u17_gestoerteRueckkehrOffenUndRetry() {
        h.startSimulatorWithConsent()
        h.activateLevel(6)
        h.waitForSim { it.mode == SimMode.AWARENESS && it.attenuation == 6 }
        h.injectFault(SimFault.FAILED_RESTORE)

        h.click("btnOff")
        h.waitUntil { h.viewModel.uiState.value.restoreOpen }
        h.node("bannerRestoreOpen").assertIsDisplayed()
        h.node("btnRetryRestore").assertIsDisplayed()
        assertTrue(h.viewModel.uiState.value.restoreOpen)
        assertEquals(SimMode.AWARENESS, h.simProvider.lastPort!!.snapshot().mode)
        assertEquals(6, h.simProvider.lastPort!!.snapshot().attenuation)

        h.click("btnRetryRestore")
        h.waitForSim { it.mode == SimMode.MUSIC && it.eq == SimEqState.PERSONAL }
        h.waitUntil { !h.viewModel.uiState.value.restoreOpen }
        assertEquals(SimMode.MUSIC, h.simProvider.lastPort!!.snapshot().mode)
        assertEquals(7, h.simProvider.lastPort!!.snapshot().mediaVolume)
    }

    // ------------------------------------------------------------------ U18

    @Test
    fun u18_geraetOhneEqReglerNutzbarKeinEqKommando() {
        h.startSimulatorWithConsent()
        h.injectFault(SimFault.NO_EQ)
        h.waitUntil { !h.viewModel.uiState.value.capabilities.eqControl }
        h.node("txtEqUnsupported").assertIsDisplayed()
        h.simProvider.lastPort!!.clearLog()

        h.activateLevel(6)
        h.waitForSim { it.mode == SimMode.AWARENESS && it.attenuation == 6 }
        h.waitUntil { h.viewModel.uiState.value.confirmedLevel == 6 }

        val writes = h.simProvider.lastPort!!.writes
        assertTrue(writes.isNotEmpty())
        assertTrue("no EQ command allowed", writes.all { it.eq.isEmpty() })
        assertEquals(6, h.simProvider.lastPort!!.snapshot().attenuation)
    }

    // ------------------------------------------------------------------ U19

    @Test
    fun u19_falschesModellSichereGrenzenUndWegZurueck() {
        h.startSimulatorWithConsent()
        h.activateLevel(4)
        h.waitForSim { it.mode == SimMode.AWARENESS && it.attenuation == 4 }
        val writesBefore = h.writeCount()

        h.injectFault(SimFault.WRONG_MODEL)
        h.waitUntil { h.viewModel.uiState.value.connection == ConnectionState.UNSUPPORTED }
        h.awaitBusIdle()
        Thread.sleep(400)

        assertEquals(writesBefore, h.writeCount())
        assertEquals(ConnectionState.UNSUPPORTED, h.viewModel.uiState.value.connection)
        h.node("btnConnect").assertIsDisplayed()
        h.node("txtErrorCause").assertTextContains("Unsupported device model", substring = true)
        val device = h.simProvider.lastPort!!.snapshot()
        assertEquals(4, device.attenuation)
        assertEquals(7, device.mediaVolume)
    }

    // ------------------------------------------------------------------ U20

    @Test
    fun u20_dupUndOtherOhneWirkung() {
        h.startSimulatorWithConsent()
        h.activateLevel(4)
        h.waitUntil { h.viewModel.uiState.value.confirmedLevel == 4 }
        val writesBefore = h.writeCount()
        val deviceBefore = h.simProvider.lastPort!!.snapshot()

        h.simProvider.lastPort!!.requestNotification()
        h.simProvider.lastPort!!.requestNotification()
        h.simProvider.lastPort!!.emitOtherDevice()
        h.awaitBusIdle()
        Thread.sleep(500)

        assertEquals(writesBefore, h.writeCount())
        assertEquals(deviceBefore, h.simProvider.lastPort!!.snapshot())
        assertEquals(4, h.viewModel.uiState.value.intentLevel)
        assertEquals(4, h.viewModel.uiState.value.confirmedLevel)
        h.node("txtLevel").assertTextContains("4")
    }

    // ------------------------------------------------------------------ U21

    @Test
    fun u21_simulationZurueckKeineSimuliertenErfolge() {
        h.startSimulatorWithConsent()
        h.activateLevel(5)
        h.waitForSim { it.mode == SimMode.AWARENESS && it.attenuation == 5 }
        val writesBeforeSwitch = h.writeCount()

        h.openDiagnostics()
        h.click("simToggle")
        h.waitUntil { !h.viewModel.uiState.value.isSimulator }
        h.awaitBusIdle()
        Thread.sleep(400)

        assertFalse(h.viewModel.uiState.value.isSimulator)
        assertTrue(h.viewModel.uiState.value.connection != ConnectionState.CONNECTED)
        assertFalse(h.nodeExists("bannerSimulation"))
        val writesAfterSwitch = h.writeCount()
        assertTrue(writesAfterSwitch >= writesBeforeSwitch)
        // No simulated success display after the mode switch.
        assertEquals(ConnectionState.NO_DEVICE, h.viewModel.uiState.value.connection)
        h.node("txtStatus").assertExists()
        Thread.sleep(400)
        assertEquals(writesAfterSwitch, h.writeCount())
    }

    // ------------------------------------------------------------------ U23

    @Test
    fun u23_diagnoseRedaktionUndLokalerExport() {
        h.startSimulatorWithConsent()
        h.activateLevel(3)
        h.waitUntil { h.viewModel.uiState.value.confirmedLevel == 3 }
        h.openDiagnostics()

        val stateText = h.node("txtStatus").fetchSemanticsNode().config
            .toString()
        val errorText = h.node("txtErrorCause").fetchSemanticsNode().config
            .toString()
        val mac = Regex("(?i)\\b([0-9a-f]{2}:){5}[0-9a-f]{2}\\b")
        val serial = Regex("\\b(SN|Serial|serial)[A-Za-z0-9-]{4,}\\b")
        assertFalse("MAC in diagnostics state", mac.containsMatchIn(stateText))
        assertFalse("MAC in diagnostics error", mac.containsMatchIn(errorText))
        assertFalse("serial in diagnostics state", serial.containsMatchIn(stateText))
        assertFalse("serial in diagnostics error", serial.containsMatchIn(errorText))
        assertFalse(stateText.contains("sim-headphone"))
        assertFalse(errorText.contains("sim-headphone"))

        h.node("btnExportDiag").performScrollTo()
        h.click("btnExportDiag")
        val exportPath = h.awaitExportPath()
        assertNotNull("export path was not surfaced", exportPath)
        val file = java.io.File(exportPath!!)
        assertTrue("export file must exist: $exportPath", file.exists())
        println("U23_EXPORT_PATH=$exportPath")
        val externalRoot = h.instrumentation.targetContext.getExternalFilesDir(null)
        assertNotNull("app-specific external files dir unavailable", externalRoot)
        assertTrue(
            "export must live in the app-specific external files dir: $exportPath",
            file.absolutePath.startsWith(externalRoot!!.absolutePath),
        )
        println("U23_EXTERNAL_PATH=true path=${file.absolutePath}")
        val content = file.readText(Charsets.UTF_8)
        assertTrue(content.contains("klangraum-diag-v1"))
        assertFalse(mac.containsMatchIn(content))
        assertFalse(serial.containsMatchIn(content))
        assertFalse(content.contains("sim-headphone"))
        assertFalse(content.contains("AA:BB:CC:DD:EE:FF"))
        assertTrue(content.contains("[redaction]"))
    }

    // ------------------------------------------------------------------ U24

    @Test
    fun u24_beideKachelnHinzufuegenSystemdialogUndFallback() {
        h.startSimulatorWithConsent()
        h.node("btnTileHelp").performScrollTo()
        h.click("btnTileHelp")
        h.node("txtTileHelp").performScrollTo().assertIsDisplayed()
        h.node("btnAddTiles").performScrollTo()
        h.click("btnAddTiles")

        val promptLabels = listOf(
            "Cancel",
            "Abbrechen",
            "Don't allow",
            "Nicht zulassen",
            "Not now",
            "Nein danke",
            "Deny",
        )
        val promptSeen = uiAuto.waitForAny(promptLabels, timeoutMs = 6_000)
        val declined = if (promptSeen) uiAuto.clickAny(promptLabels, timeoutMs = 3_000) else false

        println("U24_PROMPT promptSeen=$promptSeen declined=$declined")
        if (declined) {
            h.waitUntil { h.viewModel.uiState.value.message != null }
            val message = h.viewModel.uiState.value.message.orEmpty()
            assertTrue(
                "manual fallback instructions expected, got: $message",
                message.contains("Schnelleinstellungen") || message.contains("Kacheln"),
            )
        } else {
            // Honest limit: if SystemUI shows no prompt or UiAutomation cannot
            // reach it, the app-side manual instructions are still the tested
            // fallback; the real system-dialog path remains an external E-test.
            h.node("txtTileHelp").assertIsDisplayed()
            h.node("btnAddTiles").assertIsDisplayed()
            val manualSteps = h.instrumentation.targetContext.getString(R.string.tile_help_steps)
            composeRule.onNodeWithText(manualSteps, substring = true).assertExists()
            println(
                "U24_LIMIT: SystemUI add-tile prompt not reachable/declinable " +
                    "(promptSeen=$promptSeen); manual app-side instructions verified. " +
                    "System prompt remains for external E-tests.",
            )
        }
    }
}