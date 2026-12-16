package de.klangraum.sued

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text

/**
 * Launcher entry point. The full Compose UI is implemented by the UI workstream;
 * this minimal implementation only anchors the first installable build.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Text("Klangraum Süd") }
    }
}
