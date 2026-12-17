package de.klangraum.sued

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.klangraum.sued.app.AppUiState
import de.klangraum.sued.app.AppViewModel
import de.klangraum.sued.app.ConnectionState
import de.klangraum.sued.app.DeviceCapabilities
import de.klangraum.sued.core.EqProfile
import de.klangraum.sued.ui.dialog.AmbientDialogContent
import de.klangraum.sued.ui.theme.KlangraumTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * U22: compact width + large font for the exact tile-dialog component.
 *
 * The layout fixture is deterministic (restore banner and all EQ presets
 * visible); the actions are the real process-wide AppViewModel. No device
 * writes are asserted here — the write-bearing cases are U01–U21/U23/U24.
 */
@RunWith(AndroidJUnit4::class)
class U22DialogLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun u22_schmalerDialogGrosserSchriftAlleAktionenErreichbar() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val actions = AppViewModel.getInstance(context)
        val state = AppUiState(
            connection = ConnectionState.CONNECTED,
            deviceLabel = "Simulation",
            isSimulator = true,
            capabilities = DeviceCapabilities(
                awarenessControl = true,
                eqControl = true,
                eqAffectsAmbientKnown = false,
            ),
            eqConsentGranted = true,
            intentLevel = 6,
            preselectedProfile = EqProfile.SPRACHE,
            confirmedLevel = 6,
            restoreOpen = true,
        )

        composeRule.setContent { 
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(base.density, fontScale = 1.5f),
            ) {
                Box(Modifier.width(300.dp)) {
                    KlangraumTheme {
                        AmbientDialogContent(
                            state = state,
                            actions = actions,
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val interactive = listOf(
            "btnCloseDialog",
            "btnRetryRestore",
            "btnOff",
            "sliderLevel",
            "btnMinus",
            "btnPlus",
            "presetNeutral",
            "presetSprache",
            "presetDroehnen",
            "presetHoehen",
        )
        for (tag in interactive) {
            composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        composeRule.onNodeWithTag("txtLevel").assertTextContains("6")
        composeRule.onNodeWithTag("btnOff").assertHasClickAction()
        composeRule.onNodeWithTag("btnRetryRestore").assertHasClickAction()
        composeRule.onNodeWithTag("btnCloseDialog")
            .assertContentDescriptionContains("Schließen", substring = true)
        composeRule.onNodeWithTag("sliderLevel")
            .assertContentDescriptionContains("Umgebungsstufe", substring = true)
        composeRule.onNodeWithTag("btnMinus")
            .assertContentDescriptionContains("Stufe", substring = true)
        composeRule.onNodeWithTag("btnPlus")
            .assertContentDescriptionContains("Stufe", substring = true)
        composeRule.onNodeWithTag("presetNeutral").assertTextContains("Neutral")
        composeRule.onNodeWithTag("presetSprache").assertTextContains("Sprache")
        composeRule.onNodeWithTag("presetDroehnen").assertTextContains("Weniger Dröhnen")
        composeRule.onNodeWithTag("presetHoehen").assertTextContains("Sanfte Höhen")
    }
}