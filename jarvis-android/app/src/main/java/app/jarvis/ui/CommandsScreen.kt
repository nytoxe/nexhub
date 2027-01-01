package app.jarvis.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.jarvis.BuildConfig
import app.jarvis.R
import app.jarvis.automation.Scheduler
import app.jarvis.core.Secrets
import app.jarvis.core.formatDateTime
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private class Quick(@DrawableRes val icon: Int, val label: String, val tool: String, val args: JsonObject = JsonObject(emptyMap()))

private val quick = listOf(
    Quick(R.drawable.ic_timer, "Minuteur 5 min", "create_timer", buildJsonObject { put("seconds", 300) }),
    Quick(R.drawable.ic_timer, "Minuteur 10 min", "create_timer", buildJsonObject { put("seconds", 600) }),
    Quick(R.drawable.ic_flashlight_on, "Allumer la lampe", "set_flashlight", buildJsonObject { put("on", true) }),
    Quick(R.drawable.ic_flashlight_on, "Éteindre la lampe", "set_flashlight", buildJsonObject { put("on", false) }),
    Quick(R.drawable.ic_volume_up, "Volume plus fort", "set_volume", buildJsonObject { put("change", 15) }),
    Quick(R.drawable.ic_volume_up, "Volume moins fort", "set_volume", buildJsonObject { put("change", -15) }),
    Quick(R.drawable.ic_skip_next, "Piste suivante", "media_control", buildJsonObject { put("action", "suivant") }),
    Quick(R.drawable.ic_bolt, "État du téléphone", "get_device_status"),
)

@Composable
fun CommandsScreen(onAsk: () -> Unit, vm: CommandsViewModel = viewModel()) {
    val schedules by vm.schedules.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val outcome by vm.outcome.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val secrets by vm.secrets.collectAsStateWithLifecycle()
    var task by rememberSaveable { mutableStateOf("") }
    val tick by produceState(0L) { while (true) { value = System.currentTimeMillis(); delay(1000) } }

    val examples = remember(s, secrets) {
        buildList {
            add("Téléphone" to listOf("Ouvre YouTube", "Mets le volume à 40 pour cent", "Ouvre les réglages Bluetooth", "Mets le téléphone en vibreur"))
            add("Organisation" to listOf("Rappelle-moi demain à 18 heures de faire mes devoirs", "Organise mes tâches pour demain", "Qu'est-ce que j'ai prévu aujourd'hui ?"))
            add("Messages" to buildList { add("Prépare un SMS pour maman : j'arrive dans dix minutes"); if (BuildConfig.NOTIFICATION_ACCESS && s.notificationsEnabled) { add("Résume mes notifications importantes"); add("Prépare une réponse à Léo") } })
            if (s.webEnabled) add("Internet" to listOf("Quel temps fera-t-il demain à Paris ?", "Recherche comment publier un jeu Roblox et résume"))
            if (s.discordEnabled && Secrets.DISCORD in secrets) add("Discord" to listOf("Résume les derniers messages du salon général", "Qui est en vocal sur mon serveur ?", "Rejoins le vocal Général", "Ouvre Discord, regarde si j'ai reçu des messages et résume-les"))
            if (s.memoryEnabled) add("Mémoire" to listOf("Souviens-toi que je préfère les réponses courtes", "Que sais-tu de moi ?"))
        }
    }

    Screen("Commandes") {
        item { SectionTitle("Actions rapides") }
        items(quick.chunked(2)) { pair ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                pair.forEach { q -> Panel(Modifier.weight(1f), onClick = { vm.run(q.tool, q.args) }) { HudIcon(q.icon); Text(q.label, style = MaterialTheme.typography.bodyMedium) } }
            }
        }
        outcome?.let { o -> item { Panel(accent = if (o.ok) Hud.Line else Hud.Amber) { Text(o.text, style = MaterialTheme.typography.bodyMedium) } } }

        item { SectionTitle("Minuteurs et rappels") }
        if (schedules.isEmpty()) item { Note("Aucun en cours. Dites par exemple « mets un minuteur de 5 minutes ».") }
        items(schedules, key = { "s${it.id}" }) { x ->
            Panel {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    HudIcon(if (x.kind == Scheduler.TIMER) R.drawable.ic_timer else R.drawable.ic_alarm)
                    Text(tick.let { Scheduler.describe(x) }, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    IconAction(R.drawable.ic_close, "Annuler ${x.label}") { vm.cancel(x) }
                }
            }
        }

        item { SectionTitle("Tâches") }
        item {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Field(task, "Nouvelle tâche", Modifier.weight(1f)) { task = it }
                IconAction(R.drawable.ic_add, "Ajouter la tâche", Hud.Cyan, enabled = task.isNotBlank()) { vm.addTask(task); task = "" }
            }
        }
        items(tasks, key = { "t${it.id}" }) { t ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(t.done, { vm.toggle(t) })
                Column(Modifier.weight(1f)) {
                    Text(t.title, color = if (t.done) Hud.Muted else Hud.Ice, style = MaterialTheme.typography.bodyLarge, textDecoration = if (t.done) TextDecoration.LineThrough else null)
                    t.dueAt?.let { Note(it.formatDateTime()) }
                }
                IconAction(R.drawable.ic_delete, "Supprimer ${t.title}") { vm.delete(t) }
            }
        }

        item { SectionTitle("Ce que vous pouvez demander"); }
        item { Note("Touchez une phrase pour l'envoyer à JARVIS.") }
        items(examples, key = { it.first }) { (title, list) ->
            Panel { Text(title, color = Hud.Cyan, style = MaterialTheme.typography.titleSmall); list.forEach { e -> LinkRow(R.drawable.ic_play_arrow, e) { vm.ask(e); onAsk() } } }
        }
    }
}
