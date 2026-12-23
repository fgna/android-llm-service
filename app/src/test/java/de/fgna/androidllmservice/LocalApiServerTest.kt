package de.fgna.androidllmservice

import android.net.Uri
import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.awaitCancellation
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LocalApiServerTest {
    private val prompts = mutableListOf<Pair<String, String>>()
    private val streamed = mutableListOf<Boolean>()
    private var hang = false
    private var fail = false
    private val cancelled = CountDownLatch(1)
    private val models = listOf("one", "two").map {
        RegisteredModel(Uri.EMPTY, "$it.litertlm", 1, File("/models/$it.litertlm").path)
    }
    private lateinit var server: LocalApiServer

    @Before
    fun start() {
        server = LocalApiServer(LocalApiConfig(enabled = true, port = freePort(), authToken = TOKEN), object : LocalApiBackend {
            override fun models() = this@LocalApiServerTest.models
            override fun activeModel() = this@LocalApiServerTest.models[1]
            override suspend fun generate(modelId: String, prompt: String, onToken: ((String) -> Unit)?): GenerationResult {
                streamed += onToken != null
                prompts += modelId to prompt
                if (fail) throw IllegalStateException("secret internal path")
                onToken?.invoke("Hallo ")
                if (hang) try { awaitCancellation() } finally { cancelled.countDown() }
                onToken?.invoke("Wörld")
                return GenerationResult("Hallo Wörld", 0, 1, false, "on-device", modelId)
            }
        }, requestTimeoutMillis = 1_000)
        server.start()
    }

    @After
    fun stop() = server.close()

    private fun freePort() = java.net.ServerSocket(0).use { it.localPort }

    private fun connect() = Socket(InetAddress.getByName("127.0.0.1"), server.port).apply { soTimeout = 5_000 }

    private fun raw(request: String): String = connect().use { socket ->
        socket.getOutputStream().write(request.toByteArray())
        socket.getInputStream().readBytes().toString(Charsets.UTF_8)
    }

    private fun request(method: String, path: String, body: String = "", token: String? = TOKEN): String =
        raw(buildString {
            append("$method $path HTTP/1.1\r\nHost: localhost\r\n")
            if (token != null) append("Authorization: Bearer $token\r\n")
            append("Content-Length: ${body.toByteArray().size}\r\n\r\n$body")
        })

    private fun String.status() = split(' ')[1].toInt()
    private fun String.json() = JSONObject(substringAfter("\r\n\r\n"))
    private fun chat(content: String, extra: String = "") =
        """{"model":"auto","messages":[{"role":"user","content":$content}]$extra}"""

    @Test
    fun everyEndpointRequiresTheToken() {
        assertEquals(401, request("GET", "/v1/models", token = null).status())
        assertEquals(401, request("GET", "/v1/models", token = "wrong").status())
        assertEquals(401, request("POST", "/v1/chat/completions", chat("\"hi\""), token = null).status())
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun listsModelsAndCompletesWithTheActiveModel() {
        val data = request("GET", "/v1/models").json().getJSONArray("data")
        assertEquals(listOf("one", "two"), (0..1).map { data.getJSONObject(it).getString("id") })
        val response = request("POST", "/v1/chat/completions", chat("\"Grüße\""))
        assertEquals(200, response.status())
        assertEquals("Hallo Wörld", response.json().getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content"))
        assertEquals(listOf("two" to "Grüße"), prompts)
        assertEquals(listOf(false), streamed) // Lets the runtime fall back to the CPU.
        assertFalse(response.contains("Access-Control-Allow-Origin"))
    }

    @Test
    fun selectsAModelByNameAndKeepsTheConversation() {
        val body = """{"model":"one.litertlm","messages":[{"role":"system","content":"Be brief."},
            {"role":"user","content":"A"},{"role":"assistant","content":"B"},
            {"role":"user","content":[{"type":"text","text":"C"}]}]}"""
        assertEquals(200, request("POST", "/v1/chat/completions", body).status())
        val (model, prompt) = prompts.single()
        assertEquals("one", model)
        assertTrue(prompt.startsWith("Be brief."))
        assertTrue(prompt.contains("User: A\nAssistant: B\nUser: C"))
        assertEquals(404, request("POST", "/v1/chat/completions", chat("\"x\"").replace("auto", "missing")).status())
    }

    @Test
    fun streamsServerSentEvents() {
        val response = request("POST", "/v1/chat/completions", chat("\"hi\"", ",\"stream\":true"))
        val events = response.substringAfter("\r\n\r\n").trim().split("\n\n").map { it.removePrefix("data: ") }
        assertEquals("[DONE]", events.last())
        val choices = events.dropLast(1).map { JSONObject(it).getJSONArray("choices").getJSONObject(0) }
        assertEquals("Hallo Wörld", choices.joinToString("") { it.getJSONObject("delta").optString("content") })
        assertEquals("stop", choices.last().getString("finish_reason"))
    }

    @Test
    fun rejectsInvalidRequestsWithoutGenerating() {
        assertEquals(404, request("GET", "/").status())
        assertEquals(405, request("GET", "/v1/chat/completions").status())
        listOf("no json", "{}", """{"messages":[]}""", chat("\" \""), chat("\"x\"", ",\"tools\":[{}]"),
            chat("[{\"type\":\"image_url\"}]"), """{"messages":[{"role":"assistant","content":"x"}]}""").forEach {
            assertEquals(it, 400, request("POST", "/v1/chat/completions", it).status())
        }
        val auth = "Authorization: Bearer $TOKEN\r\n"
        assertEquals(413, raw("POST /v1/chat/completions HTTP/1.1\r\n${auth}Content-Length: 99999999\r\n\r\n").status())
        assertEquals(400, raw("POST /v1/chat/completions HTTP/1.1\r\n${auth}Transfer-Encoding: chunked\r\n\r\n").status())
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun generationFailureIsReportedWithoutInternals() {
        fail = true
        val response = request("POST", "/v1/chat/completions", chat("\"hi\""))
        assertEquals(500, response.status())
        assertFalse(response.contains("secret"))
        val stream = request("POST", "/v1/chat/completions", chat("\"hi\"", ",\"stream\":true"))
        assertTrue(stream.contains("GENERATION_FAILURE"))
        assertFalse(stream.contains("secret"))
    }

    @Test
    fun stoppingTheServerCancelsRunningGeneration() {
        hang = true
        connect().use { socket ->
            val body = chat("\"hi\"", ",\"stream\":true")
            socket.getOutputStream().write(("POST /v1/chat/completions HTTP/1.1\r\nAuthorization: Bearer $TOKEN\r\n" +
                "Content-Length: ${body.length}\r\n\r\n$body").toByteArray())
            val reader = socket.getInputStream().bufferedReader()
            while (!reader.readLine().contains("Hallo")) Unit
            server.close()
            assertTrue(cancelled.await(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun clientLeavingCancelsGenerationWithoutStreaming() {
        hang = true
        val body = chat("\"hi\"")
        connect().use { socket ->
            socket.getOutputStream().write(("POST /v1/chat/completions HTTP/1.1\r\nAuthorization: Bearer $TOKEN\r\n" +
                "Content-Length: ${body.length}\r\n\r\n$body").toByteArray())
            repeat(500) { if (streamed.isEmpty()) Thread.sleep(10) }
            assertFalse(cancelled.await(200, TimeUnit.MILLISECONDS))
        }
        assertTrue(cancelled.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun slowRequestsCannotOccupyTheServer() {
        val slow = List(16) { connect() }
        try {
            repeat(8) {
                slow.forEach { socket -> runCatching { socket.getOutputStream().write('A'.code) } }
                Thread.sleep(300)
            }
            assertEquals(200, request("GET", "/v1/models").status())
        } finally {
            slow.forEach { it.close() }
        }
    }

    @Test
    fun deeplyNestedJsonIsRefused() {
        assertEquals(400, request("POST", "/v1/chat/completions", "{\"messages\":" + "[".repeat(200_000)).status())
    }

    private companion object { const val TOKEN = "synthetic-test-token" }
}
