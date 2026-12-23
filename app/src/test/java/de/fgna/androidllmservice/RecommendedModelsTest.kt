package de.fgna.androidllmservice

import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class RecommendedModelsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun opensTheDownloadInTheBrowser() {
        compose.setContent { RecommendedModels(expandedAtStart = false) { _, english -> english } }
        compose.onAllNodesWithText("Download").assertCountEquals(0)
        compose.onNodeWithText("Recommended models").performClick()
        compose.onAllNodesWithText("Download").assertCountEquals(RecommendedModel.entries.size)
        compose.onAllNodesWithText("Download").onFirst().performClick()
        val opened = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals(RecommendedModel.entries.first().downloadUrl, opened.dataString)
    }

    @Test
    fun everyModelNamesItsLicense() {
        RecommendedModel.entries.forEach {
            assertTrue(it.license.isNotBlank())
            assertTrue(it.downloadUrl.startsWith("https://huggingface.co/litert-community/") && ".litertlm" in it.downloadUrl)
        }
    }
}
