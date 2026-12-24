package de.fgna.androidllmservice

import android.app.Application
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
                    AppScreen(OnDeviceViewModel(context, FakeModels(models)), NetworkClientGrant(context),
                        LanInferenceProvider(context), LanInferenceProvider(context, agent = true))
                }
            }
        }
        listOf("Modell hinzufügen", "Aktivieren", "Lokal ausführen", "API aktivieren").forEach { compose.onNodeWithText(it).assertExists() }
        listOf("Umbenennen", "Entfernen").forEach { compose.onAllNodesWithText(it).assertCountEquals(models.size) }
        compose.onNodeWithText("Remote").performClick()
        listOf("Speichern", "Verbindung testen", "LocalChat erlauben").forEach { compose.onNodeWithText(it).assertExists() }

        compose.onNodeWithText("Hilfe").performClick()
        compose.onNodeWithText("Tippe auf „Modell auswählen“", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Mehrere Modelle").performScrollTo().performClick()
        compose.onNodeWithText("Tippe auf „Modell hinzufügen“", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Tippe auf „Modell auswählen“", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Mehrere Modelle").performClick()
        compose.onNodeWithText("Tippe auf „Modell hinzufügen“", substring = true).assertDoesNotExist()
    }
}
