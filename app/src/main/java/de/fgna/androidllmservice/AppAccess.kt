package de.fgna.androidllmservice

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap

@Composable
internal fun NetworkAccessCard(grants: NetworkClientGrant, tr: Tr) = TabCard {
    var revision by remember { mutableIntStateOf(0) }
    var packageName by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    revision
    Hint(tr("Erlaube Apps den Zugriff auf alle von dir angebotenen Servermodelle und Agenten. Lokale Modelle funktionieren auch ohne diese Freigabe und ohne Netzwerk.",
        "Allow apps to use all server models and agents you offer. Local models work without this approval and without a network."))
    Hint(tr("Jede Freigabe gilt für die aktuelle App-Signatur. Ein Signaturwechsel braucht eine neue Freigabe.",
        "Each approval is bound to the current app signer. A changed signer requires a new approval."))
    val clients = grants.clients()
    if (clients.isEmpty()) Hint(tr("Keine kompatiblen Apps gefunden. Installiere zum Beispiel Personal Library oder gib den Paketnamen manuell ein.",
        "No compatible apps found. Install an app such as Personal Library or enter its package name manually."))
    clients.forEach { client ->
        key(client) {
            val identity = grants.identity(client)
            val allowed = grants.isGranted(client)
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ClientIcon(client, tr)
                    Column(Modifier.weight(1f)) {
                        SwitchRow(clientLabel(client), allowed,
                            if (identity == null) tr("Nicht installiert", "Not installed")
                            else if (allowed) tr("Erlaubt", "Allowed") else tr("Nicht freigegeben", "Not approved")) {
                            if (it) failed = !grants.grant(client) else { grants.revoke(client); failed = false }
                            revision++
                        }
                    }
                }
                ClientDetails(client, identity, tr) {
                    SecondaryButton(tr("Freigabe widerrufen", "Revoke approval"), Modifier.fillMaxWidth()) {
                        grants.revoke(client)
                        failed = false
                        revision++
                    }
                }
            }
        }
    }
    EntryHeader(manual, tr, onClick = { manual = !manual }) {
        Text(tr("Paketname manuell eingeben", "Enter package name manually"))
    }
    if (manual) {
        Hint(tr("Für kompatible installierte Apps, die nicht automatisch gefunden werden.",
            "For compatible installed apps that are not discovered automatically."))
        OutlinedTextField(packageName, { packageName = it; failed = false }, Modifier.fillMaxWidth(),
            label = { Text(tr("Client-Paketname", "Client package name")) }, singleLine = true)
        val client = packageName.trim()
        val identity = grants.identity(client)
        if (identity != null && client !in clients) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ClientIcon(client, tr)
                Text(clientLabel(client))
            }
            key(client) { ClientDetails(client, identity, tr) }
        }
        SecondaryButton(tr("Diese App freigeben", "Approve this app"), Modifier.fillMaxWidth()) {
            failed = !grants.grant(client)
            revision++
        }
    }
    if (failed) Hint(tr("App fehlt, ist nicht sichtbar oder fordert die Binder-Berechtigung nicht an.",
        "App is missing, not visible, or does not request the Binder permission."), error = true)
}

@Composable
private fun clientLabel(packageName: String): String {
    val pm = LocalContext.current.packageManager
    return runCatching { pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString() }.getOrDefault(packageName)
}

@Composable
private fun ClientIcon(packageName: String, tr: Tr) {
    val pm = LocalContext.current.packageManager
    val icon = remember(packageName) {
        runCatching { pm.getApplicationIcon(packageName) }.getOrElse { pm.defaultActivityIcon }.toBitmap(96, 96).asImageBitmap()
    }
    val label = clientLabel(packageName)
    Image(icon, tr("Symbol für $label", "Icon for $label"), Modifier.size(40.dp))
}

@Composable
private fun ClientDetails(packageName: String, identity: String?, tr: Tr, actions: @Composable () -> Unit = {}) {
    var expanded by remember { mutableStateOf(false) }
    val label = clientLabel(packageName)
    EntryHeader(expanded, tr, onClick = { expanded = !expanded }) {
        Text(tr("Details für $label", "Details for $label"))
    }
    if (expanded) {
        Text(packageName)
        Hint(tr("Signatur-Fingerabdruck (SHA-256)", "Signing fingerprint (SHA-256)"))
        Hint(identity ?: tr("Nicht installiert", "Not installed"))
        actions()
    }
}
