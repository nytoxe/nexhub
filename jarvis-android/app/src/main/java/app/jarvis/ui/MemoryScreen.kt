package app.jarvis.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.jarvis.R
import app.jarvis.core.formatDateTime
import app.jarvis.data.Memory

private val categories = listOf("PREFERENCE" to "Préférences", "INFO" to "Informations", "PROJET" to "Projets", "CONTACT" to "Contacts", "PERSO" to "Personnel")

@Composable
fun MemoryScreen(vm: MemoryViewModel = viewModel()) {
    val memories by vm.memories.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val category by vm.category.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Memory?>(null) }
    var creating by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }

    Screen("Mémoire", { IconAction(R.drawable.ic_add, "Ajouter un souvenir", Hud.Cyan) { creating = true } }) {
        item {
            Panel {
                Toggle("Utiliser la mémoire", "JARVIS tient compte de ces informations dans ses réponses.", s.memoryEnabled) { v -> vm.set { it.copy(memoryEnabled = v) } }
                Toggle("Mémoriser de lui-même", "Il retient les préférences et projets que vous évoquez. Sinon, seulement sur demande.", s.autoMemory, s.memoryEnabled) { v -> vm.set { it.copy(autoMemory = v) } }
                Note("Tout est enregistré sur ce téléphone. Quand la mémoire est active, son contenu est transmis à l'IA que vous avez choisie pour qu'elle puisse vous répondre.")
            }
        }
        item { Field(query, "Chercher un souvenir") { vm.query.value = it } }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Choice("Tout", category == null) { vm.category.value = null }
                categories.forEach { (id, name) -> Choice(name, category == id) { vm.category.value = id } }
            }
        }
        if (memories.isEmpty()) item { Note(if (query.isBlank() && category == null) "Aucun souvenir. Dites « souviens-toi que… » ou touchez +." else "Aucun souvenir ne correspond.") }
        items(memories, key = { it.id }) { m ->
            Panel(onClick = { editing = m }) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.content, style = MaterialTheme.typography.bodyLarge)
                        Note("${categories.firstOrNull { it.first == m.category }?.second ?: m.category}, ${m.updatedAt.formatDateTime()}")
                    }
                    IconAction(R.drawable.ic_delete, "Supprimer ce souvenir") { vm.delete(m) }
                }
            }
        }
        if (memories.isNotEmpty()) item { Secondary("Tout effacer", color = Hud.Red) { clearing = true } }
    }
    if (creating || editing != null) Editor(editing, { creating = false; editing = null }) { c, t -> vm.save(editing, c, t); creating = false; editing = null }
    if (clearing) Confirm("Effacer toute la mémoire ?", "Tous les souvenirs seront supprimés définitivement.", "Tout effacer", { clearing = false }, vm::clear)
}

@Composable
private fun Editor(memory: Memory?, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var text by remember { mutableStateOf(memory?.content.orEmpty()) }
    var category by remember { mutableStateOf(memory?.category ?: "INFO") }
    AlertDialog(onDismiss, { TextButton({ onSave(category, text) }, enabled = text.isNotBlank()) { Text("Enregistrer") } }, dismissButton = { TextButton(onDismiss) { Text("Annuler") } },
        title = { Text(if (memory == null) "Nouveau souvenir" else "Modifier le souvenir") }, containerColor = Hud.PanelHigh, shape = ButtonShape,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(text, "À retenir", single = false) { text = it }
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { categories.forEach { (id, name) -> Choice(name, category == id) { category = id } } }
            }
        })
}
