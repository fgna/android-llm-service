package de.fgna.androidllmservice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.fgna.androidllmservice.ui.LlmHairlineSurface
import de.fgna.androidllmservice.ui.LlmSectionLabel

@Composable
internal fun GuideScreen(tr: (String, String) -> String) {
    GuideSection(
        tr("Erste Schritte", "Getting started"),
        tr(
            "1. Lade eine kompatible .litertlm-Modelldatei auf dein Smartphone.\n2. Tippe auf Modell auswählen und wähle die Datei. Der Service kopiert das Modell in seinen privaten Speicher; dafür muss genug Platz frei sein. Danach kannst du die Originaldatei löschen.\n3. Prüfe bei Bedarf die Modelldatei.\n4. Gib im Prompt-Feld eine Frage ein und tippe auf Lokal ausführen.",
            "1. Put a compatible .litertlm model file on your phone.\n2. Tap Select model and choose the file. The service copies the model into its private storage, so enough free space is required. You can delete the original file afterwards.\n3. Optionally check the model file.\n4. Enter a question in the Prompt field and tap Run locally.",
        ),
    )
    GuideSection(
        tr("Andere Apps verbinden", "Connect other apps"),
        tr(
            "Kompatible Apps können dieselbe lokale Modell-Laufzeit verwenden. Installiere den Android LLM Service, wähle hier ein Modell und verwende die Integration der jeweiligen Client-App. Die Client-App muss die Berechtigung de.fgna.androidllmservice.permission.BIND_LLM_SERVICE deklarieren. Es ist keine Freigabe pro App nötig.",
            "Compatible apps can share this local model runtime. Install Android LLM Service, select a model here and use the integration in the client app. The client must declare the permission de.fgna.androidllmservice.permission.BIND_LLM_SERVICE. No per-app approval is required.",
        ),
    )
    GuideSection(
        tr("Bei Problemen", "Troubleshooting"),
        tr(
            "Kein Modell: Wähle zuerst eine .litertlm-Datei.\nDatei nicht lesbar: Tippe auf Modelldatei prüfen und importiere das Modell bei Bedarf erneut.\nGenerierung schlägt fehl: Prüfe, ob das Modell mit LiteRT-LM und deinem Gerät kompatibel ist und genügend Speicher verfügbar ist.\nClient findet den Service nicht: Prüfe Installation, Berechtigung und Modellstatus.",
            "No model: Select a .litertlm file first.\nFile unreadable: Tap Check model file and import the model again if needed.\nGeneration fails: Check LiteRT-LM and device compatibility and available memory.\nClient cannot find the service: Check installation, permission and model readiness.",
        ),
    )
    GuideSection(
        tr("Datenschutz", "Privacy"),
        tr(
            "Das Profil Auf Gerät verarbeitet Prompts nur lokal. Remote und Agents senden Prompts an die Server, die du selbst einträgst, und nur für LocalChat, wenn du es erlaubst. Es gibt keinen automatischen Wechsel zu einem Server, keine Telemetrie und keine Werbung.",
            "The On-device profile processes prompts locally only. Remote and Agents send prompts to the servers you configure yourself, and only for LocalChat once you allow it. There is no automatic fallback to a server, no telemetry and no advertising.",
        ),
    )
}

@Composable
private fun GuideSection(title: String, body: String) {
    LlmHairlineSurface(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LlmSectionLabel(title)
            Text(body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
