package app.jarvis.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.jarvis.R
import app.jarvis.core.formatDateTime

@Composable
fun HistoryScreen(onOpen: () -> Unit, vm: HistoryViewModel = viewModel()) {
    val conversations by vm.conversations.collectAsStateWithLifecycle()
    val actions by vm.actions.collectAsStateWithLifecycle()
    var showActions by rememberSaveable { mutableStateOf(false) }
    var clearing by rememberSaveable { mutableStateOf(false) }

    Screen("Historique") {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("Conversations", !showActions) { showActions = false }
                Choice("Actions réalisées", showActions) { showActions = true }
            }
        }
        if (!showActions) {
            if (conversations.isEmpty()) item { Note("Aucune conversation enregistrée.") }
            items(conversations, key = { "c${it.id}" }) { c ->
                Panel(onClick = { vm.open(c.id); onOpen() }) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(c.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2); Note(c.updatedAt.formatDateTime()) }
                        IconAction(R.drawable.ic_delete, "Supprimer cette conversation") { vm.delete(c.id) }
                    }
                }
            }
        } else {
            if (actions.isEmpty()) item { Note("Aucune action réalisée.") }
            items(actions, key = { "a${it.id}" }) { a ->
                Panel {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                        HudIcon(if (a.success) R.drawable.ic_check else R.drawable.ic_error, if (a.success) "Réussie" else "Échouée", if (a.success) Hud.Green else Hud.Red)
                        Column(Modifier.weight(1f)) { Text(a.label, style = MaterialTheme.typography.titleSmall); Text(a.result, color = Hud.Muted, maxLines = 4, style = MaterialTheme.typography.bodySmall); Note(a.createdAt.formatDateTime()) }
                    }
                }
            }
        }
        if (if (showActions) actions.isNotEmpty() else conversations.isNotEmpty()) item { Secondary("Tout effacer", color = Hud.Red) { clearing = true } }
    }
    if (clearing) Confirm(if (showActions) "Effacer l'historique des actions ?" else "Effacer toutes les conversations ?", "Cette suppression est définitive.", "Tout effacer", { clearing = false },
        if (showActions) vm::clearActions else vm::clearConversations)
}
