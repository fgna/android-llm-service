package de.fgna.androidllmservice

import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

/** Collects an OpenAI-compatible event stream line by line. */
internal class ChatStream(private val onToken: (String) -> Unit) {
    private val received = StringBuilder()
    private var complete: String? = null
    private var finished = false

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
        choice.optJSONObject("delta")?.textOrNull("content")?.takeIf { it.isNotEmpty() }?.let {
            received.append(it)
            onToken(it)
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

    private fun JSONObject.textOrNull(key: String): String? = if (isNull(key)) null else optString(key)
}
