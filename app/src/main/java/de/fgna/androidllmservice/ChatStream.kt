package de.fgna.androidllmservice

import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

/** Collects an OpenAI-compatible event stream line by line. */
internal class ChatStream(private val onToken: (String) -> Unit) {
    private val received = StringBuilder()
    private val answerGuard = RepetitionGuard(received)
    private val reasoningGuard = RepetitionGuard(maxChars = RepetitionGuard.MAX_REASONING_CHARS)
    private var complete: String? = null
    var finished = false; private set

    fun line(line: String) {
        if (!line.startsWith("data:")) return // Keep-alive comments, event names and separators.
        val data = line.removePrefix("data:").trim()
        if (data == "[DONE]") {
            finished = true
            return
        }
        val chunk = try {
            JSONObject(data)
        } catch (_: JSONException) {
            throw ProviderException(ProviderErrorCodes.GENERATION_FAILURE, "LAN provider sent an unreadable stream.")
        }
        if (chunk.has("error") && !chunk.isNull("error")) {
            throw ProviderException(classifyLanHttpFailure(data), "LAN provider reported an error while answering.")
        }
        val choice = chunk.optJSONArray("choices")?.optJSONObject(0) ?: return
        val delta = choice.optJSONObject("delta")
        (delta?.textOrNull("reasoning_content") ?: delta?.textOrNull("reasoning"))?.let {
            if (reasoningGuard.add(it) != null) {
                throw ProviderException(ProviderErrorCodes.GENERATION_FAILURE, "The model kept thinking without an answer.")
            }
        }
        delta?.textOrNull("content")?.takeIf { it.isNotEmpty() }?.let {
            val end = answerGuard.add(it)
            onToken(it)
            if (end != null) {
                complete = received.substring(0, end).trimEnd() + CUT_OFF
                finished = true
                return
            }
        }
        // Agent answers can differ from the streamed text, so the agent service sends the complete one at the end.
        choice.optJSONObject("message")?.textOrNull("content")?.let { complete = it }
        if (choice.textOrNull("finish_reason") != null) finished = true
    }

    /** The complete answer; a connection that ended early must not pass as one. */
    fun result(): String {
        if (!finished) throw IOException("The answer ended early.")
        return complete ?: received.toString()
    }

    companion object {
        /** Marks an answer that was stopped because the model did not. */
        const val CUT_OFF = " […]"
    }

    private fun JSONObject.textOrNull(key: String): String? = if (isNull(key)) null else optString(key)
}
