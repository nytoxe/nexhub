package app.jarvis.ui

import android.Manifest
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.jarvis.R

@Composable
fun SetupScreen(p: Permissions, onBack: () -> Unit) {
    Screen("Mise en route", { IconAction(R.drawable.ic_close, "Fermer", onClick = onBack) }) {
        item { Note("Pour vous répondre pendant un jeu ou une autre application, JARVIS a besoin de ces autorisations. Chacune reste modifiable dans les réglages Android.") }
        item { Step("Micro", "Pour vous entendre. Android affiche un point vert quand le micro est utilisé.", p.mic) { p.ask(Manifest.permission.RECORD_AUDIO) } }
        item { Step("Notifications", "Pour les minuteurs, les rappels et le bouton qui coupe l'écoute.", p.notifications, action = p::openNotifications) }
        item { Step("Assistant par défaut", "Choisissez JARVIS à la place de Google ou Gemini. Android le garde alors actif et le relance après un redémarrage. Ce choix est réversible.", p.assistant, action = p::openAssistant) }
        item { Step("Affichage par-dessus les applications", "Pour montrer le bandeau JARVIS sans quitter votre jeu.", p.overlay, action = p::openOverlay) }
        item { Step("Batterie sans restriction", "Sinon Android peut arrêter l'écoute au bout de quelques minutes.", p.battery, action = p::openBattery) }
        if (p.xiaomi) item {
            Panel(accent = Hud.Amber) {
                Text("Réglages propres à Xiaomi et Redmi", style = MaterialTheme.typography.titleMedium)
                Note("JARVIS ne peut pas vérifier ces deux réglages. Sans eux, HyperOS risque de fermer l'écoute.")
                LinkRow(R.drawable.ic_bolt, "Démarrage automatique", "Activez JARVIS dans la liste", onClick = p::openAutostart)
                LinkRow(R.drawable.ic_settings, "Autres autorisations", "Autorisez « Ouvrir de nouvelles fenêtres en arrière-plan » et « Afficher sur l'écran de verrouillage »", onClick = p::openMiuiPermissions)
                Note("Dans les applications récentes, un appui long sur JARVIS puis le cadenas évite aussi sa fermeture.")
            }
        }
        item {
            Panel {
                Text("Une option est grisée ?", style = MaterialTheme.typography.titleMedium)
                Note("Android bloque certains réglages pour les applications installées par fichier APK. Ouvrez la fiche de JARVIS, touchez les trois points en haut à droite, puis « Autoriser les paramètres restreints ».")
                Secondary("Ouvrir la fiche de JARVIS") { p.open(p.appDetails) }
            }
        }
        item { Primary("Terminé", Modifier.fillMaxWidth(), onClick = onBack) }
    }
}

@Composable
fun Step(title: String, detail: String, done: Boolean, action: () -> Unit) = Panel(accent = if (done) Hud.Line else Hud.Cyan.copy(alpha = 0.6f)) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); Note(detail) }
        if (done) HudIcon(R.drawable.ic_check, "Accordé", Hud.Green) else Secondary("Régler", onClick = action)
    }
}
