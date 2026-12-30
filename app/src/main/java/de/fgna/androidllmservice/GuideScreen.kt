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
            tr("Lade im Tab „Lokale Modelle“ unter „Empfohlene Modelle“ eines herunter. Andere .litertlm-Dateien gehen auch.",
                "On Local models, download one under Recommended models. Other .litertlm files work, too."),
            tr("Tippe auf „Modell hinzufügen“ und wähle die Datei. Danach kannst du den Download löschen.",
                "Tap Add model and choose the file. You can delete the download afterwards."),
            tr("Teste das Modell direkt hier unter „Ausprobieren“ mit „Frage stellen“.",
                "Test the model here under Try it using Ask."),
        ),
        notes = listOf(
            tr("Android LLM Service stellt kompatiblen Apps gemeinsam ein Sprachmodell zur Verfügung. LocalChat ist optional; auch TaskOS, Personal Library und andere kompatible Apps können den Dienst direkt nutzen.",
                "Android LLM Service shares a language model with compatible apps. LocalChat is optional; TaskOS, Personal Library and other compatible apps can use the service directly."),
            tr("Hast du mehrere Modelle, tippe das gewünschte an. Apps können das aktive Modell nutzen oder ein anderes anfragen.",
                "With several models, tap the one you want. Apps can use the active model or request another one."),
        ),
    ),
    GuideTopic(
        tr("Eigener Server", "Your own server"),
        steps = listOf(
            tr("Trage im Tab „Server & Agenten“ Adresse und Token ein. Der Server muss HTTPS und die OpenAI-Schnittstelle bieten.",
                "On Servers & agents, enter address and token. The server must offer HTTPS and the OpenAI interface."),
            tr("Hat er ein privates Zertifikat, trage unter „Erweitert“ dessen Fingerabdruck ein.",
                "If it has a private certificate, enter its fingerprint under Advanced."),
            tr("Schalte „Bilder“ nur ein, wenn das Modell Bilder versteht. Der Test prüft es.",
                "Turn on Pictures only if the model understands them. The test checks it."),
            tr("Tippe auf „Speichern und testen“.", "Tap Save and test."),
            tr("Öffne den Tab „App-Zugriff“. Suche deine installierte App, zum Beispiel Personal Library oder LocalChat, anhand von Name und Symbol und schalte ihren Zugriff ein.",
                "Open App access. Find your installed app, such as Personal Library or LocalChat, by name and icon and turn on its access."),
            tr("Ist sie nicht aufgeführt, öffne „Paketname manuell eingeben“, trage bei „Client-Paketname“ ihren Paketnamen ein und tippe auf „Diese App freigeben“. Paketname und Signatur stehen in den aufklappbaren App-Details.",
                "If it is not listed, open Enter package name manually, enter its package name in Client package name and tap Approve this app. Package names and signing fingerprints are in expandable app details."),
            tr("Wähle den Server in deiner Client-App. In LocalChat tippst du dafür oben auf den Titel.",
                "Choose the server in your client app. In LocalChat, tap the title to do this."),
        ),
        notes = listOf(
            tr("Netzwerkzugriff braucht eine ausdrückliche Freigabe für jede installierte Client-App und ihre aktuelle Signatur. Andere kompatible Apps können lokale Modelle unabhängig davon nutzen.",
                "Network access requires explicit approval for each installed client app and its current signing identity. Other compatible apps can use local models independently."),
            tr("Eine Verbindung speichert Adresse und Zugangsdaten. Das Modell und die darunter gezeigten Agenten sind getrennte Angebote für Apps; beide lassen sich einzeln ein- und ausschalten.",
                "A connection stores the address and credentials. Its model and the agents shown below it are separate offerings for apps; each can be turned on or off independently."),
            tr("Unter App-Zugriff zeigt „Erlaubt“ eine gültige Freigabe. Ausschalten widerruft sie sofort. Für eine geänderte App-Signatur musst du den Zugriff erneut erlauben.",
                "Under App access, Allowed means approval is valid. Turning it off revokes access immediately. A changed app signer needs a new approval."),
            tr("Bei „Modell“ nimmt „auto“ das erste Modell des Servers.", "For Model, “auto” takes the first model of the server."),
            tr("„Nachdenken“ und Temperatur gelten nicht für Agenten.", "Thinking and temperature do not apply to agents."),
        ),
    ),
    GuideTopic(
        tr("Agent mit Web und GitHub", "Agent with web and GitHub"),
        steps = listOf(
            tr("Richte einen kompatiblen Agent-Dienst auf deinem Server ein, zum Beispiel den Agent-Dienst aus dem LocalChat-Projekt.",
                "Set up a compatible agent service on your server, for example the agent service from the LocalChat project."),
            tr("Lege die Verbindung im Tab „Server & Agenten“ an. Schalte „Modell in Apps anbieten“ aus, wenn die Verbindung nur Agenten bereitstellt.",
                "Add the connection on Servers & agents. Turn off Offer model to apps if the connection only hosts agents."),
            tr("Mit „Agent einrichten“ oder „Agent hinzufügen“ legst du ein Profil an. Wähle seinen Server und teste die Verbindung. Das Profil erscheint direkt unter seinem Server.", "Use Set up agent or Add agent to create a profile. Choose its server and test the connection. The profile appears directly under its server."),
            tr("Aktiviere die Fähigkeiten pro Unterhaltung in der Client-App. Für den Netzwerkzugriff braucht die App eine Freigabe unter „App-Zugriff“.",
                "Enable capabilities per conversation in the client app. For network access, the app needs approval under App access."),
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
            tr("Eine Client-App findet kein lokales Modell: Prüfe, ob hier ein Modell ausgewählt ist und die App Android LLM Service unterstützt.",
                "A client app cannot find a local model: check that a model is selected here and the app supports Android LLM Service."),
            tr("Optionaler Server fehlt in einer Client-App: Prüfe die Netzwerkfreigabe, auch nach einem Wechsel des Signaturschlüssels.",
                "Optional server missing in a client app: check network authorization, also after a signing-key change."),
        ),
    ),
    GuideTopic(
        tr("Datenschutz", "Privacy"),
        notes = listOf(
            tr("Das Modell auf dem Handy arbeitet nur lokal.", "The model on the phone works locally only."),
            tr("Server und Agenten erhalten Nachrichten nur bei einer ausdrücklich ausgewählten Netzwerk-Anfrage mit Freigabe.",
                "Servers and agents receive messages only for explicitly selected, authorized network requests."),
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
