package de.fgna.androidllmservice

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import de.fgna.androidllmservice.ui.LlmServiceTheme
import java.io.File
import java.util.Locale
import org.junit.Assume.assumeNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the real UI into the store metadata: `SCREENSHOTS=1 ./gradlew testDebugUnitTest --tests '*StoreScreenshots'`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StoreScreenshots {
    @get:Rule val compose = createComposeRule()

    @Before
    fun onlyOnRequest() = assumeNotNull(System.getenv("SCREENSHOTS"))

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h860dp-xxhdpi")
    fun english() = capture("en-US", "Remote")

    @Test
    @Config(qualifiers = "de-rDE-w400dp-h860dp-xxhdpi")
    fun german() = capture("de-DE", "Remote")

    private fun capture(locale: String, remoteTab: String) {
        Locale.setDefault(Locale.forLanguageTag(locale))
        val models = listOf("gemma-e4b", "qwen-4b").map {
            RegisteredModel(Uri.EMPTY, "$it.litertlm", 3_650_000_000, "/models/$it.litertlm")
        }
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        compose.setContent {
            LlmServiceTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppScreen(
                        initialModel = models.first(), initialModels = models,
                        networkGrant = NetworkClientGrant(context),
                        lanProvider = LanInferenceProvider(context),
                        agentProvider = LanInferenceProvider(context, agent = true),
                        onRegisterModel = {}, onClearModel = { _, _ -> }, onGenerate = { _, _, _ -> }, onDiagnose = { _, _ -> },
                    )
                }
            }
        }
        save(locale, 1)
        compose.onNodeWithText(remoteTab).performClick()
        save(locale, 2)
    }

    private fun save(locale: String, index: Int) {
        val file = File("../fastlane/metadata/android/$locale/images/phoneScreenshots/$index.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
