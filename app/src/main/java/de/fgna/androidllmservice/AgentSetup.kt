package de.fgna.androidllmservice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** No profile is created until review. Checkpoints contain choices only, never credentials or results. */
internal class AgentSetup(checkpoint: String? = null) {
    private val saved = runCatching { JSONObject(checkpoint.orEmpty()) }.getOrNull()?.takeIf { it.optInt("version") == 1 }
    var engine by mutableStateOf(AgentEngine.fromId(saved?.optString("engine").orEmpty()) ?: AgentEngine.CODEX)
    var serverId by mutableStateOf(saved?.optString("server").orEmpty())
    var model by mutableStateOf(saved?.optString("model").orEmpty())
    var name by mutableStateOf(saved?.optString("name").orEmpty())
    var step by mutableStateOf(if (saved == null) 0 else 1)
    var status by mutableStateOf("")
    var busy by mutableStateOf(false)
    var inspected by mutableStateOf<JSONObject?>(null)
    var result by mutableStateOf<GenerationResult?>(null)
    var selectedClients by mutableStateOf<Map<String, String>>(emptyMap())
    private var validatedKey: List<String>? = null

    fun key(provider: LanEndpointProvider) = listOf(engine.id, serverId, model.trim(), provider.savedBaseUrl(), provider.savedFingerprint())
    fun validated(provider: LanEndpointProvider) = result != null && validatedKey == key(provider)
    fun invalidate() { inspected = null; result = null; validatedKey = null; status = "" }
    fun back() { if (step > 0) step--; invalidate() }
    fun checkpoint(): String = JSONObject().put("version", 1).put("engine", engine.id).put("server", serverId)
        .put("model", model.take(200)).put("name", name.take(40)).toString()
    val setupCommand get() = "python3 tools/agent_bridge/setup.py --adapter-version 1 --engine ${engine.id} --output /tmp/llm-agent-setup-${engine.id}"

    suspend fun inspect(provider: LanEndpointProvider) = run {
        invalidate()
        val startedKey = key(provider)
        val metadata = provider.inspectAgent()
        if (startedKey != key(provider)) throw ProviderException("ENGINE_MISMATCH", "Configuration changed")
        inspected = metadata
        status = "HTTPS reachable · ${engine.title} ${inspected!!.optString("cli_version")} · authentication: ${inspected!!.optString("authentication")} · entitlement/quota: not checked"
    }

    suspend fun synthetic(provider: LanEndpointProvider) = run {
        invalidate()
        val startedKey = key(provider)
        val metadata = provider.inspectAgent()
        val answer = provider.generate("Reply with OK.")
        if (startedKey != key(provider) || answer.modelName != metadata.getString("model"))
            throw ProviderException("ENGINE_MISMATCH", "Configuration changed")
        inspected = metadata
        result = answer
        validatedKey = startedKey
        status = "${engine.title} · ${answer.modelName}\n${answer.text.take(4096)}"
    }

    private suspend fun run(action: suspend () -> Unit) {
        busy = true
        try { action() }
        catch (failure: CancellationException) { throw failure }
        catch (failure: Exception) { status = agentDiagnostic(failure) }
        finally { busy = false }
    }
}
