package de.fgna.androidllmservice

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.font.FontWeight
import androidx.test.core.app.ApplicationProvider
import de.fgna.androidllmservice.ui.LlmServiceTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class OnDeviceResponseTest {
    @get:Rule val compose = createComposeRule()

    private fun renderResponse(answer: String) {
        val model = RegisteredModel(Uri.EMPTY, "test.litertlm", 1, "/models/test.litertlm")
        val source = FakeModels(listOf(model))
        val state = OnDeviceViewModel(ApplicationProvider.getApplicationContext<Application>(), source)
        compose.setContent {
            LlmServiceTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OnDeviceTab(state) { _, en -> en }
                }
            }
        }
        compose.runOnIdle {
            state.generate(model, "Test")
            source.answer.complete(GenerationResult(answer, 1, 2, false, "on-device", "test"))
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun tryItDisplaysStyledModelResponse() {
        renderResponse("An **offline** answer.")
        val text = compose.onNodeWithText("An offline answer.").fetchSemanticsNode().config[SemanticsProperties.Text].single()
        assertTrue(text.spanStyles.any {
            it.item.fontWeight == FontWeight.Bold && text.text.substring(it.start, it.end) == "offline"
        })
        compose.onNodeWithText("An **offline** answer.").assertDoesNotExist()
    }

    @Test
    fun tryItKeepsTheEmptyResponseMessage() {
        renderResponse(" \n ")
        compose.onNodeWithText("(Empty response)").assertExists()
    }
}
