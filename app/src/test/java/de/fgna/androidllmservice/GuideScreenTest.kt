package de.fgna.androidllmservice

import android.app.Application
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import de.fgna.androidllmservice.ui.LlmServiceTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class GuideScreenTest {
    @get:Rule val compose = createComposeRule()

    /** Every button the guide names must exist under exactly that name. */
    @Test
    @Config(qualifiers = "de-rDE-w400dp-h860dp-xxhdpi")
    fun guideOpensTopicsAndNamesRealButtons() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val models = listOf("a", "b").map { RegisteredModel(Uri.EMPTY, "$it.litertlm", 1, "/models/$it.litertlm") }
        compose.setContent {
            LlmServiceTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppScreen(OnDeviceViewModel(context, FakeModels(models)), NetworkClientGrant(context), NetworkServers(context))
                }
            }
        }
        fun exist(vararg labels: String) = labels.forEach { compose.onNodeWithText(it).assertExists() }
        exist("Empfohlene Modelle", "Modell hinzufügen", "Für andere Programme öffnen", "Agenten")
        compose.onNodeWithText("Server").performClick()
        compose.onNodeWithText("Erweitert").performScrollTo().performClick()
        exist("Speichern und testen", "Bilder", "Nachdenken", "Modell", "In Apps anzeigen", "Netzwerkzugriff für LocalChat")

        compose.onNodeWithText("Hilfe").performClick()
        compose.onNodeWithText("Tippe auf „Modell hinzufügen“", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Eigener Server").performScrollTo().performClick()
        compose.onNodeWithText("Tippe auf „Speichern und testen“.", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Tippe auf „Modell hinzufügen“", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Eigener Server").performClick()
        compose.onNodeWithText("Tippe auf „Speichern und testen“.", substring = true).assertDoesNotExist()
    }
}
