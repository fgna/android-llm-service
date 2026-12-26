package de.fgna.androidllmservice

import android.app.Application
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import de.fgna.androidllmservice.ui.LlmServiceTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
/** Uses the default screen: with another size, Robolectric never gets idle for a text field in a dialog. */
class ModelCardTest {
    @get:Rule val compose = createComposeRule()
    private val models = listOf("Alpha", "Beta").map { RegisteredModel(Uri.EMPTY, it, 1L shl 30, "/models/$it.litertlm") }
    private val source = FakeModels(models).apply { memory = DeviceMemory(2L shl 30, 8L shl 30) }
    private lateinit var state: OnDeviceViewModel

    @Before
    fun show() {
        state = OnDeviceViewModel(ApplicationProvider.getApplicationContext<Application>(), source)
        compose.setContent { LlmServiceTheme { Column(Modifier.verticalScroll(rememberScrollState())) { ModelCard(state) { _, en -> en } } } }
    }

    private fun choose(model: String, option: String) {
        compose.onNodeWithContentDescription("Options for $model").performScrollTo().performClick()
        compose.onNodeWithText(option).performClick()
    }

    @Test
    fun tappingAModelUsesIt() {
        compose.onNodeWithText("Alpha").assertIsSelected()
        compose.onNodeWithText("Beta").performScrollTo().performClick()
        compose.onNodeWithText("Beta").assertIsSelected()
        assertEquals("Beta", state.current?.displayName)
    }

    @Test
    fun renamesAnInactiveModelButNotToATakenName() {
        choose("Beta", "Rename")
        compose.onNode(hasSetTextAction()).performTextReplacement("alpha")
        compose.onNodeWithText("Another model already has this name.").assertExists()
        compose.onNodeWithText("Apply").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("Gamma")
        compose.onNodeWithText("Apply").performClick()
        compose.onNodeWithText("Gamma").assertExists()
        compose.onNodeWithText("Beta").assertDoesNotExist()
        assertEquals("Alpha", state.current?.displayName)
    }

    @Test
    fun removesOnlyAfterConfirmation() {
        choose("Beta", "Remove")
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(models, state.models)
        choose("Beta", "Remove")
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle()
        assertEquals(listOf(models[0]), state.models)
    }

    @Test
    fun showsSizeStateAndMemoryNote() {
        compose.onAllNodesWithText("1.0 GB").fetchSemanticsNodes().let { assertEquals(2, it.size) }
        source.runtimeState.value = RuntimeState(loadingId = "Alpha")
        compose.onNodeWithText("1.0 GB · Loading …").assertExists()
        source.runtimeState.value = RuntimeState(loadedId = "Alpha", backends = mapOf("Alpha" to "GPU"))
        compose.onNodeWithText("1.0 GB · Loaded · GPU").assertExists()
        source.memory = DeviceMemory(1, 8L shl 30)
        source.runtimeState.value = RuntimeState(backends = mapOf("Alpha" to "GPU"))
        compose.onNodeWithText("1.0 GB · Last on GPU").assertExists()
        compose.onAllNodesWithText("Little memory is free. Close other apps.").fetchSemanticsNodes().let { assertEquals(2, it.size) }
        source.memory = DeviceMemory(1, 2)
        compose.runOnIdle { state.refreshMemory() }
        compose.onAllNodesWithText("Too large for this phone").fetchSemanticsNodes().let { assertEquals(2, it.size) }
    }
}
