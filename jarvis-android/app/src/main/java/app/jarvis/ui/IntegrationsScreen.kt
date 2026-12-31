package app.jarvis.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.jarvis.BuildConfig
import app.jarvis.R
import app.jarvis.core.Secrets

@Composable
fun IntegrationsScreen(p: Permissions, vm: IntegrationsViewModel = viewModel()) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val secrets by vm.secrets.collectAsStateWithLifecycle()
    val check by vm.discord.collectAsStateWithLifecycle()
    val guilds by vm.guilds.collectAsStateWithLifecycle()
    val botId by vm.botId.collectAsStateWithLifecycle()
    fun web(url: String) = p.open(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    val hasBot = Secrets.DISCORD in secrets

    Screen("Services connectés") {
        item {
            Panel(accent = if (s.discordEnabled && hasBot) Hud.Cyan.copy(alpha = 0.6f) else Hud.Line) {
                Toggle("Discord", if (hasBot) "Lit et écrit dans vos serveurs avec votre bot." else "Demande un bot gratuit, à créer une seule fois.", s.discordEnabled && hasBot, hasBot, vm::setDiscord)
                if (!hasBot) {
                    Note("1. Créez une application sur le portail Discord, puis ouvrez l'onglet Bot.\n2. Activez « Message Content Intent » et « Server Members Intent ».\n3. Touchez « Reset Token », copiez le jeton et collez-le ici.")
                    Secondary("Ouvrir le portail Discord") { web("https://discord.com/developers/applications") }
                }
                SecretField("Jeton du bot", hasBot) { vm.saveSecret(Secrets.DISCORD, it) }
                if (hasBot) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Secondary("Vérifier", enabled = !check.running, onClick = vm::testDiscord)
                        // Permissions : voir, écrire, lire l'historique, se connecter, déplacer des membres.
                        botId?.let { id -> Secondary("Inviter le bot") { web("https://discord.com/oauth2/authorize?client_id=$id&scope=bot&permissions=17894400") } }
                    }
                    CheckText(check)
                    if (guilds.size > 1) {
                        Text("Serveur par défaut", style = MaterialTheme.typography.titleSmall)
                        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                            guilds.forEach { g -> Choice(g, s.discordDefaultGuild == g) { vm.set { it.copy(discordDefaultGuild = if (it.discordDefaultGuild == g) "" else g) } } }
                        }
                    }
                    Field(s.discordUserId, "Votre identifiant Discord (facultatif)", number = true, help = "Pour vous déplacer d'un vocal à l'autre. Mode développeur, puis appui long sur votre profil : Copier l'identifiant.") { v ->
                        vm.set { it.copy(discordUserId = v.filter(Char::isDigit)) }
                    }
                }
                Note("Ce que Discord interdit : connecter votre compte à un vocal à votre place, ou lire vos messages privés par son API. JARVIS ouvre donc le salon et vous touchez « Rejoindre ». Vos messages privés passent par les notifications du téléphone. Le bot peut entrer en vocal, mais sans parler ni écouter.")
            }
        }
        item {
            if (!BuildConfig.NOTIFICATION_ACCESS) Panel {
                Text("Notifications", style = MaterialTheme.typography.titleMedium)
                Note("Cette version ne lit pas les messages reçus : Android peut refuser d'installer une application qui le demande. La version complète le permet.")
            } else Panel {
                Toggle("Notifications", "Lit les messages reçus (WhatsApp, SMS, Discord…) et y répond après votre accord.", s.notificationsEnabled) { v -> vm.set { it.copy(notificationsEnabled = v) } }
                if (s.notificationsEnabled) Grant("Accès aux notifications", p.listener, p::openListener)
                Note("Elles restent en mémoire vive. Leur texte n'est envoyé à l'IA que lorsque vous demandez de les lire.")
            }
        }
        item {
            Panel {
                Toggle("Agenda", "Consulte et ajoute des évènements dans l'agenda du téléphone.", s.calendarEnabled) { v -> vm.set { it.copy(calendarEnabled = v) } }
                if (s.calendarEnabled) Grant("Accès à l'agenda", p.calendar) { p.ask(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR) }
            }
        }
        item {
            Panel {
                Toggle("Contacts", "Retrouve un numéro pour préparer un SMS ou un appel.", s.contactsEnabled) { v -> vm.set { it.copy(contactsEnabled = v) } }
                if (s.contactsEnabled) Grant("Accès aux contacts", p.contacts) { p.ask(Manifest.permission.READ_CONTACTS) }
            }
        }
        item {
            Panel {
                Toggle("Internet", "Recherche, lecture de pages et météo.", s.webEnabled) { v -> vm.set { it.copy(webEnabled = v) } }
                if (s.webEnabled) {
                    Note("Sans clé, la recherche se limite à Wikipédia et DuckDuckGo. Une clé Tavily donne accès à tout le web. Avec Claude, la recherche web est intégrée.")
                    SecretField("Clé Tavily (facultative)", Secrets.TAVILY in secrets) { vm.saveSecret(Secrets.TAVILY, it) }
                    LinkRow(R.drawable.ic_key, "Obtenir une clé Tavily") { web("https://app.tavily.com") }
                }
            }
        }
        item {
            Panel {
                Text("Réglages du téléphone", style = MaterialTheme.typography.titleMedium)
                Grant("Régler la luminosité", p.writeSettings, p::openWriteSettings)
                Grant("Mode silencieux et Ne pas déranger", p.doNotDisturb, p::openDoNotDisturb)
                Note("Volume, lampe, minuteurs, lecture multimédia et ouverture d'applications ne demandent rien de plus.")
            }
        }
    }
}

@Composable
private fun Grant(title: String, granted: Boolean, action: () -> Unit) = LinkRow(
    if (granted) R.drawable.ic_check else R.drawable.ic_warning, title, if (granted) "Autorisé" else "À autoriser", if (granted) Hud.Green else Hud.Amber, action)

/** Saisie d'une clé : jamais réaffichée une fois enregistrée. */
@Composable
fun SecretField(label: String, saved: Boolean, onSave: (String) -> Unit) {
    var value by remember(label) { mutableStateOf("") }
    Field(value, label, secret = true, help = if (saved) "Enregistrée et chiffrée sur ce téléphone." else null) { value = it }
    if (value.isNotBlank() || saved) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (value.isNotBlank()) Primary("Enregistrer") { onSave(value.trim()); value = "" }
        if (saved) Secondary("Supprimer", color = Hud.Red) { onSave(""); value = "" }
    }
}

@Composable
fun CheckText(c: Check) { if (c.running) Note("Vérification en cours…") else if (c.text.isNotBlank()) Note(c.text, if (c.ok) Hud.Green else Hud.Amber) }
