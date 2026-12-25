package de.fgna.androidllmservice

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatStreamTest {
    private val tokens = mutableListOf<String>()
    private val stream = ChatStream { tokens += it }

    private fun read(body: String, type: String = "text/event-stream; charset=utf-8", status: Int = 200) = runCatching {
        runBlocking { readLanResponse(Reply(body, type, status), stream = stream) }
    }

    private fun Result<LanHttpResponse>.answer() = JSONObject(getOrThrow().body)
        .getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")

    @Test
    fun readsDeltasAndIgnoresEverythingElse() {
        val answer = read("""
            : keep-alive

            data: {"choices":[{"delta":{"role":"assistant","content":null}}]}

            data: {"choices":[{"delta":{"reasoning_content":"hm"}}]}
            data: {"choices":[{"delta":{"content":"Grü"},"finish_reason":null}]}
            data:{"choices":[{"delta":{"content":"ße"}}]}
            data: {"choices":[{"delta":{},"finish_reason":"stop"}]}
            data: {"choices":[],"usage":{"total_tokens":3}}
            data: [DONE]
        """.trimIndent()).answer()
        assertEquals("Grüße", answer)
        assertEquals(listOf("Grü", "ße"), tokens)
    }

    @Test
    fun completeAnswerOfTheAgentReplacesTheStreamedText() {
        assertEquals("Final", read("""
            data: {"choices":[{"delta":{"content":"Searching"}}]}
            data: {"choices":[{"delta":{},"message":{"content":"Final"},"finish_reason":"stop"}]}
        """.trimIndent()).answer())
    }

    private fun chunks(key: String, text: String) = text.chunked(7).joinToString("\n") {
        "data: " + JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("delta", JSONObject().put(key, it))))
    }

    @Test
    fun endlessAnswerIsCutAfterTheFirstRepetition() {
        val start = "Swedish has two genders. Learn each noun with its article. "
        val loop = "And practise every day with a friend who speaks it. "
        assertEquals(start + loop.trim() + ChatStream.CUT_OFF, read(chunks("content", start + loop.repeat(2_000))).answer())
        assertTrue(tokens.sumOf { it.length } < 3_000)
    }

    @Test
    fun endlessReasoningIsAnError() {
        val failure = read(chunks("reasoning_content", "Wait, let me check again. ".repeat(2_000))).exceptionOrNull() as ProviderException
        assertEquals(ProviderErrorCodes.GENERATION_FAILURE, failure.errorCode)
        val pondering = (1..4_000).joinToString(" ") { "Or use example $it?" }
        assertTrue(ChatStream {}.runCatching { chunks("reasoning_content", pondering).lines().forEach(::line) }.exceptionOrNull() is ProviderException)
    }

    @Test
    fun longAnswersWithSimilarLinesAreNotCut() {
        val table = "| Month | Task |\n|---|---|\n" + (1..900).joinToString("\n") { "| Week $it | water the garden |" } + "\n" + "-".repeat(500)
        val end = "\ndata: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}"
        assertEquals(table, read(chunks("content", table) + end).answer())
        val numbered = (1..9_000).joinToString(" ") { "Step $it of many." }
        assertTrue(read(chunks("content", numbered)).answer().length <= RepetitionGuard.MAX_CHARS + ChatStream.CUT_OFF.length)
    }

    @Test
    fun truncatedStreamIsANetworkFailure() {
        val failure = read("""data: {"choices":[{"delta":{"content":"Half"}}]}""").exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(listOf("Half"), tokens)
    }

    @Test
    fun errorsAreReportedWithoutServerDetails() {
        val failure = read("""data: {"error":{"message":"secret path"}}""").exceptionOrNull() as ProviderException
        assertEquals(ProviderErrorCodes.GENERATION_FAILURE, failure.errorCode)
        assertTrue("secret" !in failure.message.orEmpty())
        assertEquals(ProviderErrorCodes.GENERATION_FAILURE, (read("data: nonsense").exceptionOrNull() as ProviderException).errorCode)
    }

    @Test
    fun plainJsonAnswersStillWork() {
        assertEquals("Hi", read("""{"choices":[{"message":{"content":"Hi"}}]}""", "application/json").answer())
        assertTrue(tokens.isEmpty())
    }

    @Test
    fun onlyRefusedStreamingRequestsAreRepeated() = runBlocking {
        for ((status, attempts) in listOf(400 to 2, 422 to 2, 200 to 1, 401 to 1, 502 to 1, 503 to 1)) {
            val sent = mutableListOf<Boolean>()
            postWithStreamingFallback(stream) { sent += it != null; LanHttpResponse(status, "") }
            assertEquals("$status", listOf(true, false).take(attempts), sent)
        }
        var calls = 0
        postWithStreamingFallback(null) { calls++; LanHttpResponse(400, "") }
        assertEquals(1, calls)
    }

    private class Reply(private val body: String, private val type: String, private val status: Int) :
        HttpURLConnection(URL("http://localhost")) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getContentType() = type
        override fun getInputStream(): InputStream = body.byteInputStream()
    }
}
