package de.fgna.androidllmservice

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

internal class FakeModels(initial: List<RegisteredModel> = emptyList()) : OnDeviceModels {
    private val models = initial.toMutableList()
    private var active = initial.firstOrNull()
    val answer = CompletableDeferred<GenerationResult>()
    override val importState = MutableStateFlow<ModelImportState>(ModelImportState.Idle)

    override fun all() = models.toList()
    override fun current() = active
    override fun startImport(uri: Uri) = error("Unexpected model import")
    override fun acknowledgeImport() { importState.value = ModelImportState.Idle }
    override fun activate(model: RegisteredModel) { active = model }
    override suspend fun remove(model: RegisteredModel) {
        models -= model
        active = models.firstOrNull()
    }
    override suspend fun generate(model: RegisteredModel, prompt: String) = answer.await()
    override suspend fun diagnose(model: RegisteredModel): ModelDiagnosticResult = error("unreadable")
    fun imported(model: RegisteredModel) {
        models += model
        active = model
        importState.value = ModelImportState.Done(model)
    }
}

@RunWith(RobolectricTestRunner::class)
class OnDeviceViewModelTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val models = listOf("a", "b", "c").map { RegisteredModel(Uri.EMPTY, it, 1, "/models/$it.litertlm") }
    private val source = FakeModels(models.take(2))
    private val state = OnDeviceViewModel(app, source)
    private val status get() = state.status { _, en -> en }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun importActivationAndRemovalUpdateTheState() {
        source.importState.value = ModelImportState.Running(0.5f)
        idle()
        assertTrue(state.busy)
        assertEquals("Importing model … 50 %", status)
        source.imported(models[2])
        idle()
        assertFalse(state.busy)
        assertEquals(models[2], state.current)
        assertNull(state.importing)
        assertEquals("Model imported", status) // Acknowledging must not clear the message.
        state.activate(models[1])
        assertEquals(models[1], state.current)
        state.remove(models[1])
        idle()
        assertEquals(listOf(models[0], models[2]), state.models)
        assertEquals(models[0], state.current)
    }

    @Test
    fun runsOneTaskAtATimeAndReportsFailure() {
        state.generate(models[0], "Hi")
        idle()
        state.diagnose(models[0])
        idle()
        assertTrue(state.busy)
        source.answer.complete(GenerationResult("Hello", 1, 2, false, "on-device", "a"))
        idle()
        assertEquals("Hello", state.response)
        assertEquals("Warm · Init 1 ms · Generation 2 ms", status)
        state.diagnose(models[0])
        idle()
        assertTrue(state.failed)
        assertEquals("unreadable", status)
    }

    @Test
    fun promptAndTabSurviveRotationAndTabsCloseTheGuide() {
        compose.onNodeWithText("Help").performClick()
        compose.onNodeWithText("Getting started", ignoreCase = true).assertExists()
        compose.onNodeWithText("Remote").performClick()
        compose.onNodeWithText("Direct LAN model", ignoreCase = true).assertExists()
        compose.onNodeWithText("On-device").performClick()
        androidx.lifecycle.ViewModelProvider(compose.activity)[OnDeviceViewModel::class.java].prompt = "My question"
        compose.onNodeWithText("My question").performScrollTo()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("My question").assertExists()
    }
}
