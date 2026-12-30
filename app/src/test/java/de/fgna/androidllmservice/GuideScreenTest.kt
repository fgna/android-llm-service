package de.fgna.androidllmservice

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class GuideScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun render(context: Application) {
        val models = listOf("a", "b").map { RegisteredModel(Uri.EMPTY, "$it.litertlm", 1, "/models/$it.litertlm") }
        compose.setContent {
            LlmServiceTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppScreen(OnDeviceViewModel(context, FakeModels(models)), NetworkClientGrant(context), NetworkServers(context))
                }
            }
        }
    }

    /** Every button the guide names must exist under exactly that name on a fresh install. */
    @Test
    @Config(qualifiers = "de-rDE-w400dp-h860dp-xxhdpi")
    fun guideOpensTopicsAndNamesRealButtons() {
        render(ApplicationProvider.getApplicationContext())
        fun exist(vararg labels: String) = labels.forEach { compose.onNodeWithText(it).assertExists() }
        exist("Empfohlene Modelle", "Modell hinzufügen", "Für andere Programme öffnen", "Server & Agenten", "App-Zugriff")
        compose.onNodeWithText("Server & Agenten").performClick()
        compose.onNodeWithText("Erweitert").performScrollTo().performClick()
        exist("Speichern und testen", "Bilder", "Nachdenken", "Modell", "Modell in Apps anbieten")
        compose.onNodeWithText("App-Zugriff").performClick()
        compose.onNodeWithText("Paketname manuell eingeben").performScrollTo().performClick()
        exist("Client-Paketname", "Diese App freigeben")
        compose.onNodeWithText("Netzwerkzugriff für LocalChat").assertDoesNotExist()

        compose.onNodeWithText("Hilfe").performClick()
        compose.onNodeWithText("Tippe auf „Modell hinzufügen“", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Eigener Server").performScrollTo().performClick()
        compose.onNodeWithText("Tippe auf „Speichern und testen“.", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Personal Library", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("trage bei „Client-Paketname“", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Tippe auf „Modell hinzufügen“", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Eigener Server").performScrollTo().performClick()
        compose.onNodeWithText("Tippe auf „Speichern und testen“.", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "de-rDE-w400dp-h860dp-xxhdpi")
    fun installedLocalChatKeepsItsNamedGrantSwitchAndRequiresApproval() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(context.packageManager).installPackage(PackageInfo().apply {
            packageName = NetworkClientGrant.CLIENT
            applicationInfo = ApplicationInfo().apply { packageName = NetworkClientGrant.CLIENT; uid = 13000; nonLocalizedLabel = "LocalChat" }
            requestedPermissions = arrayOf(NetworkClientGrant.PERMISSION)
            signingInfo = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(Signature("1234"))) }
        })
        val grants = NetworkClientGrant(context)
        assertFalse(grants.isGranted())
        render(context)
        compose.onNodeWithText("App-Zugriff").performClick()
        compose.onNodeWithText("LocalChat").performScrollTo().performClick()
        assertTrue(grants.isGranted())
        compose.onNodeWithText("LocalChat").performClick()
        assertFalse(grants.isGranted())
    }
}
