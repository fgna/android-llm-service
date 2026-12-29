package de.fgna.androidllmservice

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun AgentSetupWizard(state: NetworkSettingsState, grants: NetworkClientGrant, tr: Tr, close: () -> Unit) {
    val context = LocalContext.current
    val checkpoints = remember { context.getSharedPreferences("agent-setup-checkpoint", Context.MODE_PRIVATE) }
    val draft = remember { AgentSetup(checkpoints.getString("draft", null)) }
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var serverName by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val server = state.servers.firstOrNull { it.id == draft.serverId }
    val preview = server?.let { state.previewAgent(it, draft.model.trim(), draft.engine) }
    fun cancel() { job?.cancel(); checkpoints.edit().clear().commit(); close() }
    fun back() { job?.cancel(); if (draft.step == 0) cancel() else draft.back() }
    BackHandler { back() }
    TabCard(tr("Agent einrichten", "Set up agent")) {
        Hint(tr("Schritt", "Step") + " ${draft.step + 1}/4")
        when (draft.step) {
            0 -> {
                AgentEngine.entries.forEach { engine ->
                    SwitchRow(engine.title, draft.engine == engine) { draft.engine = engine; draft.invalidate() }
                }
                Text(tr("Server wählen", "Choose server"))
                state.servers.forEach { entry ->
                    SwitchRow(entry.name, draft.serverId == entry.id) { draft.serverId = entry.id; draft.invalidate() }
                }
                OutlinedTextField(serverName, { serverName = it }, Modifier.fillMaxWidth(), label = { Text(tr("Neuer Servername", "New server name")) })
                SecondaryButton(tr("Server anlegen", "Add new server"), Modifier.fillMaxWidth()) {
                    runCatching { state.setupServer(serverName) }.onSuccess { draft.serverId = it.id; draft.invalidate() }
                        .onFailure { draft.status = "Choose a unique server name (1–40 characters)." }
                }
                Hint(tr("Neue Setup-Server sind für Clients ausgeblendet. Vorhandene Server behalten ihre Einstellungen.",
                    "New setup servers are hidden from clients. Existing servers keep their configuration."))
                Button({ draft.step = 1 }, enabled = server != null, modifier = Modifier.fillMaxWidth()) { Text(tr("Weiter", "Next")) }
            }
            1 -> {
                Hint("Linux · adapter v1 · ${draft.engine.title}. Install the pinned CLI in /opt/agent-cli using its official installer. The command below generates a private configuration and an isolated systemd unit for review; it installs nothing and starts no listener.")
                Text(draft.setupCommand)
                SecondaryButton(tr("Setup-Befehl kopieren", "Copy setup command"), Modifier.fillMaxWidth()) { clipboard.setText(AnnotatedString(draft.setupCommand)) }
                Hint("On a fresh Linux host, obtain a reviewed checkout of Android LLM Service and run the command from its root. The generated README gives each prerequisite, dedicated account, exact CLI version, provider login, TLS, isolation and explicit private-network connection steps. Never use developer credentials. Provider login may require an interactive host terminal; subscription/API access is not assumed. No SSH or deployment runs from this app.")
                if (server != null) {
                    Text(server.name)
                    LanSettings(state.endpoint(server), state.draft(server), tr, onSaved = { state.saved(); draft.invalidate() }, allowPromptTest = false)
                }
                OutlinedTextField(draft.model, { draft.model = it; draft.invalidate() }, Modifier.fillMaxWidth(),
                    label = { Text(tr("Exakte Modell-/Agent-ID auf dem Host", "Exact model/agent ID on host")) }, singleLine = true)
                Hint("Use an existing working host or configure it manually above. Compare a private certificate fingerprint over a trusted channel. Saving the connection sends no prompt.")
                Button({ if (preview != null) job = scope.launch { draft.inspect(preview) } },
                    enabled = preview?.profile()?.ready == true && !draft.busy && draft.model.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Host prüfen / erneut versuchen", "Check host / retry"))
                }
                Button({ draft.step = 2 }, enabled = draft.inspected != null && !draft.busy, modifier = Modifier.fillMaxWidth()) { Text(tr("Weiter", "Next")) }
                SecondaryButton(tr("Checkpoint speichern und später fortsetzen", "Save checkpoint and resume later"), Modifier.fillMaxWidth()) {
                    job?.cancel()
                    checkpoints.edit().putString("draft", draft.checkpoint()).commit()
                    close()
                }
            }
            2 -> {
                Hint("Authorize one synthetic prompt: “Reply with OK.” It will run ${draft.engine.title} with ${draft.model} on ${server?.name.orEmpty()}. Provider usage may incur charges. No private prompt is sent.")
                Button({ if (preview != null) job = scope.launch { draft.synthetic(preview) } }, enabled = preview != null && !draft.busy,
                    modifier = Modifier.fillMaxWidth()) { Text(tr("Synthetischen Prompt erlauben und ausführen", "Authorize and run synthetic prompt")) }
                Button({ draft.step = 3 }, enabled = preview != null && draft.validated(preview) && !draft.busy,
                    modifier = Modifier.fillMaxWidth()) { Text(tr("Weiter", "Next")) }
            }
            3 -> {
                OutlinedTextField(draft.name, { draft.name = it }, Modifier.fillMaxWidth(), label = { Text(tr("Profilname", "Profile name")) })
                Hint("${draft.engine.title} · ${draft.model} · ${server?.name.orEmpty()}")
                Hint("Selected apps receive access to all owner-configured network profiles. Each signing identity is checked again when saving. Existing grants are retained. Local inference needs no network grant.")
                grants.clients().forEach { client ->
                    val signer = grants.identity(client)
                    Row {
                        Checkbox(draft.selectedClients.containsKey(client), modifier = Modifier.semantics { contentDescription = "Approve $client" }, enabled = signer != null, onCheckedChange = {
                            draft.selectedClients = if (it && signer != null) draft.selectedClients + (client to signer) else draft.selectedClients - client
                        })
                        Column { Text(client); Hint(signer ?: "Not installed") }
                    }
                }
                Hint("If a compatible app is missing, install it with the Binder permission and the optional CLIENT discovery activity. Manual package approval is also available on the Agents screen.")
                Button({
                    if (server != null && preview != null && draft.validated(preview)) {
                        var pending: NetworkAgent? = null
                        runCatching {
                            check(draft.selectedClients.isNotEmpty())
                            check(grants.identitiesMatch(draft.selectedClients))
                            val agent = state.setupAgent(draft.name, server, draft.model, draft.engine).also { pending = it }
                            check(grants.grantAll(draft.selectedClients))
                            state.updateAgent(agent.copy(enabled = true))
                        }.onSuccess { checkpoints.edit().clear().commit(); close() }
                            .onFailure { pending?.let { state.removeAgent(it) }; draft.status = "Could not save. Check the unique profile name and current client signers, then retry." }
                    }
                }, enabled = server != null && preview != null && draft.validated(preview) && draft.name.isNotBlank() && draft.selectedClients.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()) { Text(tr("Prüfen und Profil speichern", "Review and save profile")) }
            }
        }
        if (draft.status.isNotEmpty()) Hint(draft.status)
        if (draft.busy) Hint(tr("Wird geprüft …", "Checking …"))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton({ back() }) { Text(tr("Zurück", "Back")) }
            TextButton({ cancel() }) { Text(tr("Abbrechen", "Cancel")) }
        }
    }
}
