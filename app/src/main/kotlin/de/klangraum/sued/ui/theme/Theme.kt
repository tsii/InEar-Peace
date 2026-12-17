package de.klangraum.sued.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

/** App theme: Material 3 with explicit light and dark schemes, sp-based type scale. */
@Composable
fun KlangraumTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = KlangraumTypography,
        shapes = KlangraumShapes,
        content = content,
    )
}
