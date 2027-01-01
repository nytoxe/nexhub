package app.jarvis.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.jarvis.R
import app.jarvis.assistant.Phase

@Composable
fun ChatScreen(vm: AssistantViewModel, permissions: Permissions) {
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    var draft by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val streaming = state.reply.takeIf { it.isNotBlank() && state.phase == Phase.THINKING || state.phase == Phase.SPEAKING && messages.lastOrNull()?.role == "user" }
    val extra = (if (streaming != null) 1 else 0) + (if (state.phase == Phase.LISTENING && state.heard.isNotBlank()) 1 else 0)
    LaunchedEffect(messages.size, state.reply.length / 40, extra) { if (messages.size + extra > 0) list.scrollToItem(messages.size + extra - 1, Int.MAX_VALUE / 2) }

    fun send() { if (draft.isNotBlank()) { vm.engine.sendText(draft.trim()); draft = "" } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Conversation", color = Hud.Ice, style = MaterialTheme.typography.headlineMedium)
                Note(statusText(state, settings), if (state.phase == Phase.IDLE) Hud.Muted else Hud.Cyan)
            }
            IconAction(R.drawable.ic_add, "Nouvelle conversation", Hud.Cyan) { vm.engine.stop(); vm.engine.newConversation() }
        }
        if (messages.isEmpty() && extra == 0) Column(Modifier.weight(1f).fillMaxWidth().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("Que puis-je faire pour vous ?", style = MaterialTheme.typography.titleLarge)
            Note("Écrivez ci-dessous ou touchez le micro.")
        } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, PaddingValues(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(messages, key = { it.id }) { Bubble(it.text, it.role) }
            if (state.phase == Phase.LISTENING && state.heard.isNotBlank()) item { Bubble(state.heard, "user") }
            streaming?.let { item { Bubble(it, "assistant") } }
        }
        Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            state.error?.let { Alert(it, vm.engine::clearError) }
            state.confirm?.let { ConfirmPanel(it, vm.engine::answerConfirm) }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Box(Modifier.size(48.dp), Alignment.Center) {
                if (state.phase == Phase.IDLE) IconAction(R.drawable.ic_mic, "Parler", Hud.Cyan) { permissions.withMic(vm.engine::toggleTalk) }
                else IconAction(R.drawable.ic_stop, "Arrêter", Hud.Amber, onClick = vm.engine::stop)
            }
            OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("Votre demande") }, maxLines = 5, shape = ButtonShape, textStyle = MaterialTheme.typography.bodyLarge,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }))
            IconAction(R.drawable.ic_send, "Envoyer", Hud.Cyan, enabled = draft.isNotBlank(), onClick = ::send)
        }
    }
}

@Composable
private fun Bubble(text: String, role: String) {
    val mine = role == "user"
    Box(Modifier.fillMaxWidth(), if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(Modifier.widthIn(max = 330.dp), if (mine) CutCornerShape(bottomEnd = 12.dp) else CutCornerShape(topStart = 12.dp), if (mine) Hud.PanelHigh else Hud.Panel,
            border = BorderStroke(1.dp, when (role) { "user" -> Hud.PanelHigh; "error" -> Hud.Amber; else -> Hud.Line })) {
            SelectionContainer { Text(text, Modifier.padding(14.dp, 10.dp), style = MaterialTheme.typography.bodyLarge) }
        }
    }
}
