package de.fgna.androidllmservice

import java.io.ByteArrayOutputStream
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class LocalApiException(val status: Int, val code: String, message: String) : Exception(message)

internal data class LocalApiHttpRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val contentLength: Int,
)

internal data class LocalChatRequest(val model: String, val prompt: String, val stream: Boolean)

/** Deliberately small HTTP/1.1 and OpenAI chat subset: bounded, one request per connection. */
internal object LocalApiProtocol {
    const val MAX_BODY_BYTES = 256 * 1024
    private const val MAX_HEAD_BYTES = 16 * 1024
    private const val AUTO_MODEL = "auto"

    /** Fields that would change the answer if ignored; rejecting them beats a silently wrong result. */
    private val unsupportedFields = listOf("tools", "functions", "response_format", "audio", "logprobs")

    fun readHead(input: InputStream): LocalApiHttpRequest {
        val head = ByteArrayOutputStream()
        var matched = 0
        while (matched < 4) {
            val next = input.read()
            if (next < 0) throw bad("Incomplete request")
            head.write(next)
            if (head.size() > MAX_HEAD_BYTES) throw LocalApiException(431, "headers_too_large", "Request headers too large")
            matched = when {
                next == (if (matched % 2 == 0) 13 else 10) -> matched + 1
                next == 13 -> 1
                else -> 0
            }
        }
        val lines = head.toString("ISO-8859-1").trimEnd().split("\r\n")
        val start = lines.first().split(' ')
        if (start.size != 3 || !start[2].startsWith("HTTP/1.")) throw bad("Invalid request line")
        val headers = mutableMapOf<String, String>()
        lines.drop(1).forEach { line ->
            val separator = line.indexOf(':')
            if (separator <= 0) throw bad("Invalid header")
            val name = line.substring(0, separator).lowercase()
            if (headers.put(name, line.substring(separator + 1).trim()) != null &&
                name in setOf("content-length", "authorization", "host")) throw bad("Duplicate header")
        }
        if ("transfer-encoding" in headers) throw bad("Chunked requests are not supported")
        val length = headers["content-length"]?.let { it.toIntOrNull() ?: throw bad("Invalid Content-Length") } ?: 0
        if (length < 0) throw bad("Invalid Content-Length")
        if (length > MAX_BODY_BYTES) throw LocalApiException(413, "body_too_large", "Request body too large")
        return LocalApiHttpRequest(start[0], start[1].substringBefore('?'), headers, length)
    }

    fun readBody(input: InputStream, length: Int): String {
        val body = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val count = input.read(body, offset, length - offset)
            if (count < 0) throw bad("Incomplete request body")
            offset += count
        }
        return body.toString(Charsets.UTF_8)
    }

    fun parseChat(body: String): LocalChatRequest {
        try {
            val json = JSONObject(body)
            unsupportedFields.firstOrNull { json.has(it) && !json.isNull(it) && json.get(it) != false }
                ?.let { throw bad("Unsupported field: $it") }
            if (json.optInt("n", 1) != 1) throw bad("Only n=1 is supported")
            val messages = json.getJSONArray("messages")
            if (messages.length() == 0) throw bad("messages must not be empty")
            val turns = (0 until messages.length()).map { index ->
                val message = messages.getJSONObject(index)
                message.getString("role") to textContent(message.get("content"))
            }
            if (turns.last().first != "user") throw bad("The last message must have the role user")
            val prompt = buildPrompt(turns)
            if (prompt.isBlank()) throw bad("Prompt must not be blank")
            return LocalChatRequest(json.optString("model", AUTO_MODEL), prompt, json.optBoolean("stream", false))
        } catch (failure: JSONException) {
            throw bad("Invalid JSON request")
        } catch (_: StackOverflowError) {
            throw bad("JSON is nested too deeply")
        }
    }

    private fun textContent(content: Any): String = when (content) {
        is String -> content
        is JSONArray -> (0 until content.length()).joinToString("\n") { index ->
            val part = content.getJSONObject(index)
            if (part.optString("type") != "text") throw bad("Only text content is supported")
            part.getString("text")
        }
        else -> throw bad("Invalid message content")
    }

    private fun buildPrompt(turns: List<Pair<String, String>>): String {
        if (turns.size == 1) return turns.single().second
        val system = turns.filter { it.first == "system" || it.first == "developer" }.joinToString("\n") { it.second }
        val conversation = turns.mapNotNull { (role, text) ->
            when (role) {
                "system", "developer" -> null
                "user" -> "User: $text"
                "assistant" -> "Assistant: $text"
                else -> throw bad("Unsupported role: $role")
            }
        }.joinToString("\n")
        return listOf(system, "Conversation:\n$conversation", "Respond only with the assistant's next message.")
            .filter { it.isNotBlank() }.joinToString("\n\n")
    }

    /** Accepts "auto", an empty name, a model ID or an unambiguous display name. */
    fun resolveModel(requested: String, models: List<RegisteredModel>, active: RegisteredModel?): RegisteredModel {
        val match = if (requested.isBlank() || requested == AUTO_MODEL) active
            else models.firstOrNull { it.id == requested } ?: models.singleOrNull { it.displayName == requested }
        return match ?: throw LocalApiException(404, "model_not_found", "Model not found")
    }

    fun models(models: List<RegisteredModel>): String = JSONObject().put("object", "list").put(
        "data",
        JSONArray(models.map {
            JSONObject().put("id", it.id).put("object", "model").put("owned_by", "local").put("name", it.displayName)
        }),
    ).toString()

    fun completion(id: String, created: Long, model: String, text: String): String = JSONObject()
        .put("id", id).put("object", "chat.completion").put("created", created).put("model", model)
        .put("choices", JSONArray().put(JSONObject().put("index", 0).put("finish_reason", "stop")
            .put("message", JSONObject().put("role", "assistant").put("content", text))))
        .toString()

    fun chunk(id: String, created: Long, model: String, delta: String?): String = JSONObject()
        .put("id", id).put("object", "chat.completion.chunk").put("created", created).put("model", model)
        .put("choices", JSONArray().put(JSONObject().put("index", 0)
            .put("delta", if (delta == null) JSONObject() else JSONObject().put("content", delta))
            .put("finish_reason", if (delta == null) "stop" else JSONObject.NULL)))
        .toString()

    fun error(code: String, message: String): String =
        JSONObject().put("error", JSONObject().put("message", message).put("type", code).put("code", code)).toString()

    private fun bad(message: String) = LocalApiException(400, "invalid_request_error", message)
}
