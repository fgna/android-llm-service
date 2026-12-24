package de.fgna.androidllmservice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import de.fgna.androidllmservice.ui.LlmHairlineSurface

/** [steps] are numbered; [notes] follow as separate paragraphs. */
internal class GuideTopic(val title: String, val steps: List<String> = emptyList(), val notes: List<String> = emptyList())

internal fun guideTopics(tr: Tr): List<GuideTopic> = listOf(
    GuideTopic(
        tr("Erste Schritte", "Getting started"),
        steps = listOf(
            tr("Öffne im Tab „Auf Gerät“ die empfohlenen Modelle und lade eines im Browser herunter. Jede andere .litertlm-Datei geht auch.",
                "On the On-device tab, open the recommended models and download one in the browser. Any other .litertlm file works, too."),
            tr("Tippe auf „Modell auswählen“ und wähle die Datei. Sie wird in den Service kopiert, daher muss genug Platz frei sein.",
                "Tap Select model and choose the file. It is copied into the service, so enough free space is required."),
            tr("Gib unter „Prompt“ eine Frage ein und tippe auf „Lokal ausführen“.",
                "Enter a question under Prompt and tap Run locally."),
        ),
        notes = listOf(tr("Nach dem Import kannst du die heruntergeladene Datei löschen.", "You can delete the downloaded file after the import.")),
    ),
    GuideTopic(
        tr("Mehrere Modelle", "Several models"),
        steps = listOf(
            tr("Tippe auf „Modell hinzufügen“ und wähle eine weitere Datei. Das neue Modell wird sofort aktiv.",
                "Tap Add model and choose another file. The new model becomes active right away."),
            tr("Zum Wechseln tippe unter „Weitere Modelle“ auf „Aktivieren“.",
                "To switch, tap Activate under Other models."),
            tr("Mit „Umbenennen“ und „Entfernen“ verwaltest du jedes Modell einzeln.",
                "Rename and Remove manage each model separately."),
        ),
        notes = listOf(
            tr("LocalChat verwendet immer das aktive Modell. Jedes Modell belegt seinen vollen Speicherplatz.",
                "LocalChat always uses the active model. Each model takes up its full size in storage."),
            tr("Unter dem Namen steht, ob das Modell geladen ist und ob es auf GPU oder CPU läuft. Ist der Arbeitsspeicher knapp, erscheint dort ein Hinweis.",
                "Below the name you see whether the model is loaded and whether it runs on GPU or CPU. A note appears there if memory is short."),
        ),
    ),
    GuideTopic(
        tr("Mit LocalChat chatten", "Chat with LocalChat"),
        steps = listOf(
            tr("Installiere LocalChat und importiere hier ein Modell.", "Install LocalChat and import a model here."),
            tr("Öffne LocalChat und schreibe los. Das Modell auf dem Gerät braucht keine Freigabe.",
                "Open LocalChat and start writing. The on-device model needs no approval."),
        ),
        notes = listOf(tr("Andere Apps können das Modell ebenfalls nutzen, wenn sie dafür gebaut sind.",
            "Other apps can use the model as well if they are built for it.")),
    ),
    GuideTopic(
        tr("Eigener Modellserver", "Your own model server"),
        steps = listOf(
            tr("Trage im Tab „Remote“ die HTTPS-URL und den Token deines OpenAI-kompatiblen Servers ein. Als Modell-ID geht auch „auto“.",
                "On the Remote tab, enter the HTTPS URL and token of your OpenAI-compatible server. The model ID can be \"auto\"."),
            tr("Bei einem privaten Zertifikat trage zusätzlich seinen SHA-256-Fingerabdruck ein.",
                "For a private certificate, also enter its SHA-256 fingerprint."),
            tr("Tippe auf „Speichern“, dann auf „Verbindung testen“.", "Tap Save, then Test connection."),
            tr("Mit „Server hinzufügen“ legst du weitere an. Jeder hat eigene Zugangsdaten und erscheint in Apps als eigenes Profil.",
                "Use Add server for more. Each has its own credentials and appears in apps as its own profile."),
            tr("Tippe unter „Netzwerkzugriff“ auf „LocalChat erlauben“.", "Under Network access, tap Allow LocalChat."),
            tr("Wähle das Profil in den Einstellungen von LocalChat.", "Select the profile in the settings of LocalChat."),
        ),
    ),
    GuideTopic(
        tr("Agent mit Web und GitHub", "Agent with web and GitHub"),
        steps = listOf(
            tr("Installiere den Agent-Dienst aus dem LocalChat-Projekt auf deinem Server.",
                "Install the agent service from the LocalChat project on your server."),
            tr("Lege ihn im Tab „Remote“ als Server an. Schalte dort „Apps als Modell anbieten“ aus, wenn du ihn nur für den Agenten brauchst.",
                "Add it as a server on the Remote tab. Turn off Offer to apps as a model there if only the agent needs it."),
            tr("Wähle den Server im Tab „Agents“ aus. Der Verbindungstest zeigt, was der Agent kann.",
                "Select the server on the Agents tab. The connection test shows what the agent can do."),
            tr("Mit „Agent hinzufügen“ legst du weitere an, auch auf demselben Server. Dort unterscheidet sie die Agent-ID.",
                "Use Add agent for more, also on the same server. The agent ID tells them apart there."),
            tr("Schalte die Fähigkeiten in LocalChat für jede Unterhaltung einzeln ein.",
                "Turn on the capabilities in LocalChat for each conversation."),
        ),
    ),
    GuideTopic(
        tr("Lokale HTTP-API", "Local HTTP API"),
        steps = listOf(
            tr("Schalte „API aktivieren“ unten im Tab „Auf Gerät“ ein.", "Turn on Enable API at the bottom of the On-device tab."),
            tr("Kopiere den Token und trage ihn mit der angezeigten Adresse in das andere Programm ein, z. B. in Termux.",
                "Copy the token and enter it with the shown address in the other program, for example in Termux."),
        ),
        notes = listOf(tr("Im lokalen Netzwerk ist die Verbindung unverschlüsselt. Nutze das nur in Netzen, denen du vertraust.",
            "The connection is unencrypted on the local network. Use that only on networks you trust.")),
    ),
    GuideTopic(
        tr("Bei Problemen", "Troubleshooting"),
        notes = listOf(
            tr("Import schlägt fehl: Prüfe den freien Speicherplatz und ob die Datei auf .litertlm endet.",
                "Import fails: Check the free storage and that the file name ends in .litertlm."),
            tr("Generierung schlägt fehl: Das Modell ist vielleicht zu groß für den Arbeitsspeicher. Versuche ein kleineres.",
                "Generation fails: The model may be too large for the memory. Try a smaller one."),
            tr("Erste Antwort dauert lange: Das Modell wird erst geladen, auch nach fünf Minuten Pause.",
                "First answer takes long: The model is loaded first, also after a five-minute break."),
            tr("Netzwerkprofil fehlt in LocalChat: Erlaube LocalChat unter „Netzwerkzugriff“, auch nach einer Neuinstallation aus anderer Quelle.",
                "Network profile missing in LocalChat: Allow LocalChat under Network access, also after reinstalling it from another source."),
            tr("Verbindungstest schlägt fehl: Prüfe URL, Token und Fingerabdruck und ob das Handy im richtigen Netz ist.",
                "Connection test fails: Check the URL, token and fingerprint, and that the phone is on the right network."),
        ),
    ),
    GuideTopic(
        tr("Datenschutz", "Privacy"),
        notes = listOf(
            tr("„Auf Gerät“ verarbeitet Prompts nur lokal.", "On-device processes prompts locally only."),
            tr("„Remote“ und „Agents“ senden Prompts an die Server, die du selbst einträgst, und nur für LocalChat, wenn du es erlaubst.",
                "Remote and Agents send prompts to the servers you configure yourself, and only for LocalChat once you allow it."),
            tr("Es gibt keinen automatischen Wechsel zu einem Server, keine Telemetrie und keine Werbung.",
                "There is no automatic fallback to a server, no telemetry and no advertising."),
        ),
    ),
)

@Composable
internal fun GuideScreen(tr: Tr) {
    var open by rememberSaveable { mutableStateOf(0) }
    guideTopics(tr).forEachIndexed { index, topic ->
        GuideCard(topic, expanded = open == index, tr) { open = if (open == index) -1 else index }
    }
}

@Composable
private fun GuideCard(topic: GuideTopic, expanded: Boolean, tr: Tr, onToggle: () -> Unit) {
    LlmHairlineSurface(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onToggle)
                    .semantics { stateDescription = if (expanded) tr("Geöffnet", "Expanded") else tr("Geschlossen", "Collapsed") }
                    .padding(horizontal = 12.dp, vertical = 14.dp),
            ) {
                Text(topic.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(if (expanded) "−" else "+", style = MaterialTheme.typography.titleMedium)
            }
            if (expanded) {
                Column(
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    topic.steps.forEachIndexed { index, step ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${index + 1}.", style = MaterialTheme.typography.bodyMedium)
                            Text(step, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    topic.notes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
    }
}
