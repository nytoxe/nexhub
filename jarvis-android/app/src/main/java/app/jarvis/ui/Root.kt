package app.jarvis.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.jarvis.JarvisApp
import app.jarvis.R
import app.jarvis.assistant.Phase

private class Tab(val route: String, val label: String, @DrawableRes val icon: Int)

private val tabs = listOf(
    Tab("home", "Accueil", R.drawable.ic_home), Tab("chat", "Dialogue", R.drawable.ic_forum), Tab("commands", "Commandes", R.drawable.ic_terminal),
    Tab("memory", "Mémoire", R.drawable.ic_psychology), Tab("history", "Historique", R.drawable.ic_history),
    Tab("integrations", "Services", R.drawable.ic_hub), Tab("settings", "Paramètres", R.drawable.ic_settings),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JarvisRoot() {
    val nav = rememberNavController()
    val permissions = rememberPermissions()
    val assistant: AssistantViewModel = viewModel()
    val app = LocalContext.current.applicationContext as JarvisApp
    val state by assistant.state.collectAsStateWithLifecycle()
    val route = nav.currentBackStackEntryAsState().value?.destination?.route

    fun go(to: String) = nav.navigate(to) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    LaunchedEffect(Unit) {
        if (!assistant.settings.value.wakeIntroduced) permissions.introduce {
            assistant.set { it.copy(wakeIntroduced = true) }
            assistant.setWake(true)
        }
    }

    Scaffold(containerColor = Hud.Black, contentColor = Hud.Ice, bottomBar = {
        if (!WindowInsets.isImeVisible && route != "setup") Column(Modifier.navigationBarsPadding()) {
            HorizontalDivider(color = Hud.Line)
            Row(Modifier.fillMaxWidth().height(62.dp)) {
                tabs.forEach { t ->
                    val on = route == t.route
                    Column(Modifier.weight(1f).height(62.dp).selectable(on, role = Role.Tab) { go(t.route) }, Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                        HudIcon(t.icon, tint = if (on) Hud.Cyan else Hud.Muted)
                        Text(t.label, color = if (on) Hud.Cyan else Hud.Muted, maxLines = 1, overflow = TextOverflow.Clip, softWrap = false, style = TextStyle(fontFamily = Hud.Body, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
                    }
                }
            }
        }
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            NavHost(nav, "home", enterTransition = { fadeIn(tween(180)) }, exitTransition = { fadeOut(tween(120)) }) {
                composable("home") { HomeScreen(assistant, permissions, { nav.navigate("setup") }, { go("settings") }, { go("chat") }) }
                composable("chat") { ChatScreen(assistant, permissions) }
                composable("commands") { CommandsScreen({ go("chat") }) }
                composable("memory") { MemoryScreen() }
                composable("history") { HistoryScreen({ go("chat") }) }
                composable("integrations") { IntegrationsScreen(permissions) }
                composable("settings") { SettingsScreen(permissions, { nav.navigate("setup") }) }
                composable("setup") { SetupScreen(permissions) { nav.popBackStack() } }
            }
            if (route != null && route !in listOf("home", "chat") && state.phase != Phase.IDLE) Box(Modifier.align(Alignment.BottomCenter)) {
                ListeningPanel(app, visible = true, onClose = app.engine::stop)
            }
        }
    }
}
