package de.fgna.androidllmservice

import android.content.SharedPreferences
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun classifyLanHttpFailure(responseBody: String): String {
    val message = responseBody.lowercase()
    val modelOrCapabilityMismatch = listOf(
        "model not found",
        "unknown model",
        "unsupported model",
        "does not support",
        "unsupported capability",
        "capability mismatch",
        "image input is not supported",
        "not a multimodal model",
    ).any(message::contains)
    return if (modelOrCapabilityMismatch) {
        ProviderErrorCodes.MODEL_CAPABILITY_MISMATCH
    } else {
        ProviderErrorCodes.GENERATION_FAILURE
    }
}

internal const val TOKEN_REQUIRED_FOR_ENDPOINT = "Re-enter token when changing the endpoint."
internal const val CERTIFICATE_CONFIRMATION_REQUIRED = "Confirm the new certificate fingerprint to keep the saved token."

internal data class LanHttpResponse(val status: Int, val body: String)

internal suspend fun readLanResponse(
    connection: HttpURLConnection,
    requestBody: String? = null,
    stream: ChatStream? = null,
): LanHttpResponse = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { connection.disconnect() }
    val started = System.nanoTime()
    var phase = "connect/TLS"
    var httpStatus: Int? = null
    try {
        connection.connect()
        if (requestBody != null) {
            phase = "request upload"
            connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(requestBody) }
        }
        phase = "response headers"
        val status = connection.responseCode
        httpStatus = status
        phase = "response body"
        val events = stream?.takeIf {
            status in 200..299 && connection.contentType.orEmpty().startsWith("text/event-stream", ignoreCase = true)
        }
        val body = (if (status in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader(Charsets.UTF_8)
            ?.use { reader ->
                if (events == null) return@use readBoundedLanText(reader)
                var remaining = MAX_LAN_RESPONSE_CHARS
                while (continuation.isActive && !events.finished) {
                    val line = readBoundedLanLine(reader, remaining) ?: break
                    remaining -= line.length + 1
                    events.line(line)
                }
                if (continuation.isActive) chatResponse(events.result()) else ""
            }
            .orEmpty()
        if (continuation.isActive) continuation.resume(LanHttpResponse(status, body))
    } catch (failure: Throwable) {
        if (continuation.isActive) {
            val reported = if (failure is IOException) IOException(
                "Phase: $phase; HTTP: ${httpStatus ?: "none"}; " +
                    "Error: ${failure.javaClass.simpleName}; " +
                    "Elapsed: ${(System.nanoTime() - started) / 1_000_000} ms", failure
            ) else failure
            continuation.resumeWithException(reported)
        }
    } finally {
        connection.disconnect()
    }
}

/** A streamed answer in the shape of a normal one, so both take the same path afterwards. */
private fun chatResponse(text: String): String = JSONObject().put(
    "choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", text))),
).toString()

/** Servers without streaming refuse the request before they start working on it. */
private val STREAMING_REFUSED = setOf(400, 422)

internal suspend fun postWithStreamingFallback(stream: ChatStream?, post: suspend (ChatStream?) -> LanHttpResponse): LanHttpResponse {
    val response = post(stream)
    return if (stream != null && response.status in STREAMING_REFUSED) post(null) else response
}

/**
 * The body of a chat request. Without a [temperature] the server uses its own. [thinking] uses the field that
 * llama.cpp, vLLM and SGLang pass on to the model. Some servers refuse it, so it is only sent to turn thinking off,
 * or on if the owner turned it off ([thinkingByDefault]). [image] is a data URL.
 */
internal fun chatRequest(model: String, prompt: String, temperature: Double?, thinking: Boolean = true,
    thinkingByDefault: Boolean = true, image: String? = null): JSONObject = JSONObject()
    .put("model", model)
    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", if (image == null) prompt else JSONArray()
        .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", image)))
        .put(JSONObject().put("type", "text").put("text", prompt)))))
    .apply { if (temperature != null) put("temperature", temperature) }
    .apply { if (!thinking || !thinkingByDefault) put("chat_template_kwargs", JSONObject().put("enable_thinking", thinking)) }

/** The picture as servers with an OpenAI-compatible API expect it. The type comes from the content, not from the client. */
internal fun imageDataUrl(bytes: ByteArray): String {
    fun text(from: Int, to: Int) = if (bytes.size < to) "" else String(bytes, from, to - from, Charsets.ISO_8859_1)
    val type = when {
        text(0, 3) == "\u00FF\u00D8\u00FF" -> "jpeg"
        text(1, 4) == "PNG" -> "png"
        text(0, 4) == "RIFF" && text(8, 12) == "WEBP" -> "webp"
        else -> throw ProviderException("INVALID_REQUEST", "Only JPEG, PNG and WebP pictures are supported.")
    }
    return "data:image/$type;base64," + java.util.Base64.getEncoder().encodeToString(bytes)
}

/** Reads what the owner typed, with a comma or a point; null if it is not a temperature. */
internal fun parseTemperature(text: String): Double? =
    text.trim().replace(',', '.').takeIf { Regex("\\d(\\.\\d{1,2})?").matches(it) }?.toDouble()?.takeIf { it <= 2.0 }

internal interface LanEndpointProvider {
    val id: String

    /** How freely a model on this server writes, from 0 to 2; null leaves it to the server. */
    var temperature: Double?

    /** Whether a model on this server may reason before it answers. */
    var thinking: Boolean

    /** Whether the owner says that the model on this server understands pictures. */
    var images: Boolean

    fun savedBaseUrl(): String

    fun savedFingerprint(): String

    fun hasSavedToken(): Boolean

    fun profile(): ProviderProfile

    /**
     * An empty [token] keeps the saved one for an unchanged endpoint. If the certificate changed,
     * that also needs [confirmCertificateChange]; a different endpoint always needs a new token.
     */
    fun configure(baseUrl: String, model: String, token: String = "", fingerprint: String = "", confirmCertificateChange: Boolean = false)

    suspend fun generate(prompt: String): GenerationResult

    /** Throws if the server cannot take a picture although [images] says so. */
    suspend fun checkImages() = Unit

    /** What the server can do beyond answering text. */
    suspend fun extraCapabilities(): List<String> = emptyList()

    suspend fun inspectAgent(): JSONObject = error("Agent adapter inspection unavailable")
}

/** One server with its own [preferences]. With [agentModel] it speaks to the agent service instead of a plain model. */
internal class LanInferenceProvider(
    private val preferences: SharedPreferences,
    override val id: String,
    private val label: String,
    private val agentModel: String? = null,
    private val server: String = label,
    private val encrypt: (String) -> String = LanTokenCipher::encrypt,
    private val engine: AgentEngine? = null,
    private val enabled: Boolean = true,
) : InferenceProvider, LanEndpointProvider {
    private val agent = agentModel != null

    override fun profile(): ProviderProfile {
        val config = currentConfig()
        return ProviderProfile(
            id = id,
            label = label,
            modelName = config.normalizedModel,
            ready = enabled && config.isValid && isSecureLanUrl(config.normalizedBaseUrl) && preferences.contains(KEY_TOKEN),
            supportsImage = !agent && images,
            server = server,
            agent = agent,
            engine = engine?.id,
            thinking = if (agent) null else thinking,
        )
    }

    override var temperature: Double?
        get() = (preferences.all[KEY_TEMPERATURE] as? String)?.let(::parseTemperature)
        set(value) {
            check(preferences.edit().putString(KEY_TEMPERATURE, value?.toString()).commit()) { "Configuration could not be saved." }
        }

    override var thinking: Boolean
        get() = preferences.getBoolean(KEY_THINKING, true)
        set(value) {
            check(preferences.edit().putBoolean(KEY_THINKING, value).commit()) { "Configuration could not be saved." }
        }

    override var images: Boolean
        get() = preferences.getBoolean(KEY_IMAGES, false)
        set(value) {
            check(preferences.edit().putBoolean(KEY_IMAGES, value).commit()) { "Configuration could not be saved." }
        }

    override fun savedBaseUrl(): String = currentConfig().normalizedBaseUrl
    override fun savedFingerprint(): String = preferences.getString(KEY_PIN, "").orEmpty()
    override fun hasSavedToken(): Boolean = preferences.contains(KEY_TOKEN)

    @Synchronized
    override fun configure(baseUrl: String, model: String, token: String, fingerprint: String, confirmCertificateChange: Boolean) {
        val config = LanProviderConfig(baseUrl, model.ifBlank { AUTO_MODEL })
        require(isSecureLanUrl(config.normalizedBaseUrl) && config.isValid) { "HTTPS endpoint and model required." }
        val pin = if (fingerprint.isBlank()) "" else normalizeCertificateFingerprint(fingerprint)
        val snapshot = preferences.all
        val encrypted = if (token.isEmpty()) {
            require(config.normalizedBaseUrl == currentConfig(snapshot).normalizedBaseUrl) { TOKEN_REQUIRED_FOR_ENDPOINT }
            require(confirmCertificateChange || pin == (snapshot[KEY_PIN] as? String ?: "")) { CERTIFICATE_CONFIRMATION_REQUIRED }
            snapshot[KEY_TOKEN] as? String ?: throw IllegalArgumentException("Token required.")
        } else {
            require(token.length >= 32 && token.all { it.code in 33..126 } && token.any { it != '*' }) { "Valid bearer token required." }
            encrypt(token)
        }
        preferences.edit()
            .putString(KEY_BASE_URL, config.normalizedBaseUrl)
            .putString(KEY_MODEL, config.normalizedModel)
            .putString(KEY_TOKEN, encrypted)
            .putString(KEY_PIN, pin)
            .commit().also { check(it) { "Configuration could not be saved." } }
    }

    override suspend fun generate(prompt: String): GenerationResult = generateWithCapabilities(prompt, JSONArray())

    override suspend fun generateStreaming(prompt: String, onToken: (String) -> Unit): GenerationResult =
        generateStreaming(prompt, null, onToken)

    /** [thinking] overrides the owner's setting for this request. */
    suspend fun generateStreaming(prompt: String, thinking: Boolean?, onToken: (String) -> Unit): GenerationResult =
        generateWithCapabilities(prompt, JSONArray(), onToken = onToken, thinking = thinking)

    suspend fun generateStreamingWithImage(prompt: String, imagePath: String, thinking: Boolean?, onToken: (String) -> Unit): GenerationResult {
        if (!profile().supportsImage) throw noImages()
        val file = java.io.File(imagePath)
        if (file.length() > MAX_IMAGE_BYTES) throw ProviderException("INVALID_REQUEST", "Image exceeds the size limit.")
        val image = withContext(Dispatchers.IO) { imageDataUrl(file.readBytes()) }
        return generateWithCapabilities(prompt, JSONArray(), onToken = onToken, thinking = thinking, image = image)
    }

    override suspend fun checkImages() {
        val sample = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888).run {
            eraseColor(android.graphics.Color.RED)
            java.io.ByteArrayOutputStream().also { compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
        generateWithCapabilities("Reply with OK.", JSONArray(), image = imageDataUrl(sample))
    }

    suspend fun generateWithCapabilities(
        prompt: String,
        capabilities: JSONArray,
        publicQuery: String? = null,
        onToken: ((String) -> Unit)? = null,
        thinking: Boolean? = null,
        image: String? = null,
    ): GenerationResult = withContext(Dispatchers.IO) {
        try {
            val snapshot = preferences.all
        val config = currentConfig(snapshot)
        val encrypted = snapshot[KEY_TOKEN] as? String
        if (!enabled || !config.isValid || !isSecureLanUrl(config.normalizedBaseUrl) || encrypted == null) {
            throw ProviderException(
                ProviderErrorCodes.PROVIDER_NOT_READY,
                "LAN provider requires HTTPS and owner-configured credentials.",
            )
        }
        val token = LanTokenCipher.decrypt(encrypted)
        val pin = snapshot[KEY_PIN] as? String ?: ""
        val resolvedModel = resolveModel(config, token, pin)

        // The agent service chooses the settings of its model itself.
        val thinkingByDefault = snapshot[KEY_THINKING] != false
        val request = chatRequest(resolvedModel, prompt, if (agent) null else (snapshot[KEY_TEMPERATURE] as? String)?.let(::parseTemperature),
            thinking = agent || thinking ?: thinkingByDefault, thinkingByDefault = agent || thinkingByDefault, image = image)

        if (agent) {
            if (engine != null) request.put("engine", engine.id)
            request.put("capabilities", capabilities)
            if (publicQuery != null) request.put("public_query", publicQuery)
        }

        val started = System.nanoTime()
        suspend fun post(stream: ChatStream?): LanHttpResponse {
            val body = request.put("stream", stream != null).toString()
            val connection = (URL(chatCompletionsUrl(config.normalizedBaseUrl)).openConnection() as javax.net.ssl.HttpsURLConnection).apply {
                if (pin.isNotBlank()) sslSocketFactory = pinnedLanSocketFactory(pin)
                instanceFollowRedirects = false
                setRequestProperty("Authorization", "Bearer $token")
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = if (agent) 350_000 else 120_000
                doOutput = true
                setFixedLengthStreamingMode(body.toByteArray(Charsets.UTF_8).size)
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", if (stream == null) "application/json" else "text/event-stream, application/json")
                // Compression would hold tokens back.
                if (stream != null) setRequestProperty("Accept-Encoding", "identity")
            }
            return readLanResponse(connection, body, stream)
        }

        var streamed = false
        val (status, responseBody) = postWithStreamingFallback(onToken?.let { emit -> ChatStream { streamed = true; emit(it) } }, ::post)
        if (status !in 200..299) {
                throw ProviderException(
                    agentFailureCode(status, responseBody) ?: classifyLanHttpFailure(responseBody),
                    "LAN provider returned HTTP $status after ${elapsedMillis(started)} ms",
                )
            }

            val response = JSONObject(responseBody)
            if (engine != null && (response.optString("engine") != engine.id || response.optString("model") != resolvedModel))
                throw ProviderException("ENGINE_MISMATCH", "Unexpected agent engine or model")
            val text = response
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
        if (!streamed) onToken?.invoke(text)

        GenerationResult(
            text = text,
            initializationMillis = 0L,
            generationMillis = elapsedMillis(started),
            coldStart = false,
            providerId = id,
            modelName = if (engine == null) resolvedModel else response.getString("model"),
        )
        } catch (failure: IOException) {
            throw ProviderException(
                ProviderErrorCodes.NETWORK_FAILURE,
                failure.message ?: "LAN provider network request failed.",
                failure,
            )
        }
    }

    override suspend fun inspectAgent(): JSONObject {
        val adapter = JSONObject(discoverCapabilities()).optJSONObject("adapter")
            ?: throw ProviderException("ENGINE_UNAVAILABLE", "Adapter unavailable")
        if (adapter.optInt("adapter_version") != 1) throw ProviderException("VERSION_UNSUPPORTED", "Adapter version unsupported")
        val status = adapter.optString("status")
        if (status != "ready") throw ProviderException(status.takeIf { it in setOf("ENGINE_UNAVAILABLE", "VERSION_UNSUPPORTED", "AUTH_REQUIRED", "ISOLATION_REQUIRED") } ?: "RUNTIME_FAILURE", "Agent prerequisite incomplete")
        return adapter
    }

    override suspend fun extraCapabilities(): List<String> {
        if (!agent) return emptyList()
        val ids = JSONObject(discoverCapabilities()).getJSONArray("capabilities")
        return (0 until ids.length()).map(ids::getString)
    }

    suspend fun discoverCapabilities(): String = withContext(Dispatchers.IO) {
        check(agent)
        if (!enabled) throw ProviderException(ProviderErrorCodes.PROVIDER_NOT_READY, "Agent is disabled.")
        val snapshot = preferences.all
        val config = currentConfig(snapshot)
        require(config.isValid && isSecureLanUrl(config.normalizedBaseUrl))
        val token = LanTokenCipher.decrypt(snapshot[KEY_TOKEN] as? String ?: error("Token required"))
        val pin = snapshot[KEY_PIN] as? String ?: ""
        val connection = (URL(modelsUrl(config.normalizedBaseUrl)).openConnection() as javax.net.ssl.HttpsURLConnection).apply {
            if (pin.isNotBlank()) sslSocketFactory = pinnedLanSocketFactory(pin)
            instanceFollowRedirects = false
            setRequestProperty("Authorization", "Bearer $token")
            connectTimeout = 5000
            readTimeout = 5000
        }
        val response = readLanResponse(connection)
        if (response.status !in 200..299) throw ProviderException(agentFailureCode(response.status, response.body) ?: "TRANSPORT_FAILURE", "HTTP ${response.status}")
        val models = JSONObject(response.body).getJSONArray("data")
        for (i in 0 until models.length()) {
            val model = models.getJSONObject(i)
            if (model.optString("id") == agentModel && (engine == null || model.optString("engine") == engine.id)) return@withContext JSONObject()
                // An agent without this list simply answers text.
                .put("capabilities", model.optJSONArray("capabilities") ?: JSONArray())
                .put("max_enabled_capabilities", model.optInt("max_enabled_capabilities"))
                .apply { if (engine != null) put("adapter", model) }.toString()
        }
        throw ProviderException("ENGINE_UNAVAILABLE", "The server offers no matching engine and agent ID")
    }

    private suspend fun resolveModel(config: LanProviderConfig, token: String, pin: String): String {
        if (!config.normalizedModel.equals(AUTO_MODEL, ignoreCase = true)) return config.normalizedModel
        if (engine != null) throw ProviderException(ProviderErrorCodes.MODEL_CAPABILITY_MISMATCH, "Explicit model ID required.")

        val connection = (URL(modelsUrl(config.normalizedBaseUrl)).openConnection() as javax.net.ssl.HttpsURLConnection).apply {
            if (pin.isNotBlank()) sslSocketFactory = pinnedLanSocketFactory(pin)
            instanceFollowRedirects = false
            setRequestProperty("Authorization", "Bearer $token")
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 5_000
            setRequestProperty("Accept", "application/json")
        }
        val (status, responseBody) = readLanResponse(connection)
        if (status !in 200..299) {
                throw ProviderException(
                    ProviderErrorCodes.GENERATION_FAILURE,
                    "LAN model discovery returned HTTP $status",
                )
            }
            val models = JSONObject(responseBody).optJSONArray("data")
            val model = models?.optJSONObject(0)?.optString("id").orEmpty().trim()
            if (model.isBlank()) {
                throw ProviderException(
                    ProviderErrorCodes.MODEL_CAPABILITY_MISMATCH,
                    "LAN model discovery returned no models.",
                )
            }
        return model
    }

    private fun currentConfig(snapshot: Map<String, *> = preferences.all): LanProviderConfig {
        // Editor.apply() publishes a complete in-memory update. Reading getAll() once
        // gives generation and profile calls one matching endpoint/model snapshot.
        return LanProviderConfig(
            baseUrl = snapshot[KEY_BASE_URL] as? String ?: "",
            model = agentModel ?: snapshot[KEY_MODEL] as? String ?: "",
        )
    }

    private fun chatCompletionsUrl(baseUrl: String): String = when {
        baseUrl.endsWith("/v1/chat/completions") -> baseUrl
        baseUrl.endsWith("/v1") -> "$baseUrl/chat/completions"
        else -> "$baseUrl/v1/chat/completions"
    }

    private fun modelsUrl(baseUrl: String): String = when {
        baseUrl.endsWith("/v1/chat/completions") -> baseUrl.removeSuffix("/chat/completions") + "/models"
        baseUrl.endsWith("/v1") -> "$baseUrl/models"
        else -> "$baseUrl/v1/models"
    }

    private fun elapsedMillis(startedAtNanos: Long): Long =
        (System.nanoTime() - startedAtNanos) / 1_000_000

    private companion object {
        const val KEY_BASE_URL = "base-url"
        const val KEY_MODEL = "model"
        const val KEY_TOKEN = "encrypted-token"
        const val KEY_PIN = "certificate-sha256"
        const val KEY_TEMPERATURE = "temperature"
        const val KEY_THINKING = "thinking"
        const val KEY_IMAGES = "images"
        /** The request holds the picture as text in memory. */
        const val MAX_IMAGE_BYTES = 8L * 1024 * 1024
        const val AUTO_MODEL = "auto"
    }
}

internal fun isSecureLanUrl(value: String): Boolean = runCatching {
    val uri = java.net.URI(value)
    uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null &&
        uri.query == null && uri.fragment == null && (uri.port == -1 || uri.port in 1..65535)
}.getOrDefault(false)

/** Only bounded protocol codes cross the diagnostic boundary; never surface CLI stderr or provider bodies. */
internal fun agentFailureCode(status: Int, body: String): String? {
    val code = runCatching { JSONObject(body).optJSONObject("error")?.optString("code") }.getOrNull()
    return code?.takeIf { it in setOf("ENGINE_UNAVAILABLE", "VERSION_UNSUPPORTED", "AUTH_REQUIRED", "ENTITLEMENT_REQUIRED", "QUOTA_EXCEEDED", "RUNTIME_FAILURE", "ISOLATION_REQUIRED", "OUTPUT_LIMIT", "TIMEOUT", "BUSY", "SYNTHETIC_ONLY") }
        ?: when (status) { 401, 403 -> "TRANSPORT_AUTH_REQUIRED"; 429 -> "QUOTA_EXCEEDED"; 504 -> "TIMEOUT"; else -> null }
}

internal const val MAX_LAN_RESPONSE_CHARS = 2 * 1024 * 1024

internal fun readBoundedLanText(reader: java.io.Reader, limit: Int = MAX_LAN_RESPONSE_CHARS): String {
    val result = StringBuilder()
    val buffer = CharArray(4096)
    while (true) {
        val count = reader.read(buffer, 0, minOf(buffer.size, limit - result.length + 1))
        if (count < 0) return result.toString()
        if (result.length + count > limit) throw ProviderException("OUTPUT_LIMIT", "Server response exceeds the limit.")
        result.append(buffer, 0, count)
    }
}

internal fun readBoundedLanLine(reader: java.io.Reader, limit: Int): String? {
    val result = StringBuilder()
    while (true) {
        val next = reader.read()
        if (next < 0) return result.toString().removeSuffix("\r").takeIf { result.isNotEmpty() }
        if (result.length >= limit) throw ProviderException("OUTPUT_LIMIT", "Server response exceeds the limit.")
        if (next == '\n'.code) return result.toString().removeSuffix("\r")
        result.append(next.toChar())
    }
}
