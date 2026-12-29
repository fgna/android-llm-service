package de.fgna.androidllmservice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.unit.dp
import de.fgna.androidllmservice.ui.LlmHairlineSurface

/** [steps] are numbered; [notes] follow as separate paragraphs. */
internal class GuideTopic(val title: String, val steps: List<String> = emptyList(), val notes: List<String> = emptyList())

internal fun guideTopics(tr: Tr): List<GuideTopic> = listOf(
    GuideTopic(
        tr("Modell auf dem Handy", "Model on the phone"),
        steps = listOf(
            tr("Lade unter „Empfohlene Modelle“ eines herunter. Andere .litertlm-Dateien gehen auch.",
                "Download one under Recommended models. Other .litertlm files work, too."),
            tr("Tippe auf „Modell hinzufügen“ und wähle die Datei. Danach kannst du den Download löschen.",
                "Tap Add model and choose the file. You can delete the download afterwards."),
            tr("Öffne LocalChat und schreibe los.", "Open LocalChat and start writing."),
        ),
        notes = listOf(tr("Hast du mehrere Modelle, tippe das gewünschte an. LocalChat nutzt das ausgewählte.",
            "With several models, tap the one you want. LocalChat uses the selected one.")),
    ),
    GuideTopic(
        tr("Eigener Server", "Your own server"),
        steps = listOf(
            tr("Trage im Tab „Server“ Adresse und Token ein. Der Server muss HTTPS und die OpenAI-Schnittstelle bieten.",
                "On the Servers tab, enter address and token. The server must offer HTTPS and the OpenAI interface."),
            tr("Hat er ein privates Zertifikat, trage unter „Erweitert“ dessen Fingerabdruck ein.",
                "If it has a private certificate, enter its fingerprint under Advanced."),
            tr("Schalte „Bilder“ nur ein, wenn das Modell Bilder versteht. Der Test prüft es.",
                "Turn on Pictures only if the model understands them. The test checks it."),
            tr("Tippe auf „Speichern und testen“.", "Tap Save and test."),
            tr("Installiere eine kompatible Client-App, zum Beispiel LocalChat. Prüfe unter „App-Zugriff“ ihre Signatur und schalte ihren Zugriff ein.",
                "Install a compatible client app, such as LocalChat. Check its signing identity under App access and turn on its access."),
            tr("Ist sie nicht aufgeführt, trage bei „Client-Paketname“ ihren Paketnamen ein, prüfe die angezeigte Signatur und tippe auf „Diese App freigeben“.",
                "If it is not listed, enter its package name in Client package name, check the displayed signing identity and tap Approve this app."),
            tr("Wähle den Server in deiner Client-App. In LocalChat tippst du dafür oben auf den Titel.",
                "Choose the server in your client app. In LocalChat, tap the title to do this."),
        ),
        notes = listOf(
            tr("Bei „Modell“ nimmt „auto“ das erste Modell des Servers.", "For Model, “auto” takes the first model of the server."),
            tr("„Nachdenken“ und Temperatur gelten nicht für Agenten.", "Thinking and temperature do not apply to agents."),
        ),
    ),
    GuideTopic(
        tr("Agent mit Web und GitHub", "Agent with web and GitHub"),
        steps = listOf(
            tr("Installiere den Agent-Dienst aus dem LocalChat-Projekt auf deinem Server.",
                "Install the agent service from the LocalChat project on your server."),
            tr("Lege ihn im Tab „Server“ an. Schalte unter „Erweitert“ „In Apps anzeigen“ aus, wenn nur der Agent ihn nutzt.",
                "Add it on the Servers tab. Turn off Show in apps under Advanced if only the agent uses it."),
            tr("Wähle ihn im Tab „Agenten“ aus und teste die Verbindung.", "Select it on the Agents tab and test the connection."),
            tr("Schalte die Fähigkeiten in LocalChat pro Chat ein.", "Turn on the capabilities in LocalChat for each chat."),
        ),
    ),
    GuideTopic(
        tr("Lokale HTTP-API", "Local HTTP API"),
        notes = listOf(tr("Damit nutzen Programme wie Termux das Modell auf dem Handy. Schalte „Für andere Programme öffnen“ ein und gib dem Programm Adresse und Token.",
            "Lets programs such as Termux use the model on the phone. Turn on Open to other programs and give the program address and token.")),
    ),
    GuideTopic(
        tr("Bei Problemen", "Troubleshooting"),
        notes = listOf(
            tr("Modell lässt sich nicht hinzufügen: Prüfe den freien Speicherplatz.", "Model cannot be added: check the free storage."),
            tr("Keine Antwort: Nimm ein kleineres Modell.", "No answer: use a smaller model."),
            tr("Erste Antwort dauert lange: Das Modell wird geladen, auch nach fünf Minuten Pause.",
                "First answer takes long: the model is being loaded, also after a five-minute break."),
            tr("Server fehlt in LocalChat: Schalte den Netzwerkzugriff ein, auch nach einer Neuinstallation von LocalChat.",
                "Server missing in LocalChat: turn on network access, also after reinstalling LocalChat."),
        ),
    ),
    GuideTopic(
        tr("Datenschutz", "Privacy"),
        notes = listOf(
            tr("Das Modell auf dem Handy arbeitet nur lokal.", "The model on the phone works locally only."),
            tr("Server und Agenten bekommen deine Nachrichten nur, wenn du sie in LocalChat auswählst und den Zugriff erlaubst.",
                "Servers and agents get your messages only if you choose them in LocalChat and allow access."),
            tr("Kein automatischer Wechsel zu einem Server, keine Telemetrie, keine Werbung.", "No automatic switch to a server, no telemetry, no advertising."),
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
            Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                EntryHeader(expanded, tr, onToggle) { Text(topic.title, style = MaterialTheme.typography.titleMedium) }
            }
            if (expanded) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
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
