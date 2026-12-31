package app.jarvis.integrations

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.jarvis.automation.Args
import app.jarvis.automation.Group
import app.jarvis.automation.Launcher
import app.jarvis.automation.fail
import app.jarvis.automation.tool
import app.jarvis.core.SettingsStore
import app.jarvis.core.bestMatch
import app.jarvis.core.formatDateTime
import app.jarvis.core.normalized
import app.jarvis.core.parseLocalDateTime
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

class DiscordTools(
    private val context: Context,
    private val api: DiscordApi,
    private val gateway: DiscordGateway,
    private val settings: SettingsStore,
    private val launcher: Launcher,
) {
    private suspend fun guild(name: String?): DiscordApi.Guild {
        val all = api.guilds()
        if (all.isEmpty()) fail("Le bot n'est membre d'aucun serveur. Invitez-le d'abord (écran Services).")
        val wanted = name ?: settings.value.discordDefaultGuild.takeIf { it.isNotBlank() }
        if (wanted == null) return all.singleOrNull() ?: fail("Précisez le serveur : ${all.joinToString { it.name }}.")
        return all.bestMatch(wanted, 0.6) { it.name } ?: fail("Serveur « $wanted » introuvable. Serveurs du bot : ${all.joinToString { it.name }}.")
    }

    private suspend fun channel(a: Args, voice: Boolean): Pair<DiscordApi.Guild, DiscordApi.Channel> {
        val g = guild(a.opt("server"))
        val name = a.str("channel").removePrefix("#")
        val candidates = api.channels(g.id).filter { if (voice) it.isVoice else it.isText }
        val exact = candidates.filter { it.name.normalized() == name.normalized() }
        // Un salon vocal contient aussi du texte : à nom égal, le salon textuel l'emporte.
        val c = exact.firstOrNull { it.isVoice == voice } ?: exact.firstOrNull()
            ?: candidates.bestMatch(name) { it.name }
            ?: fail("Salon « $name » introuvable sur ${g.name}. Salons : ${candidates.take(40).joinToString { it.name }}.")
        return g to c
    }

    private fun openInApp(guild: String, channel: String, what: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://discord.com/channels/$guild/$channel"))
        if (context.packageManager.getLaunchIntentForPackage("com.discord") != null) intent.setPackage("com.discord")
        launcher.start(intent, what)
    }

    private val serverParam = "Nom du serveur ; inutile si un serveur par défaut est réglé ou si le bot n'en a qu'un"

    val tools = listOf(
        tool("discord_list_servers", Group.DISCORD, "Liste les serveurs Discord où le bot est présent.", { "Discord : serveurs" }, untrusted = true) {
            api.guilds().joinToString("\n") { it.name }.ifEmpty { "Le bot n'est sur aucun serveur." }
        },
        tool("discord_server_info", Group.DISCORD, "Informations sur un serveur : membres, description.", { "Discord : informations du serveur" }, untrusted = true,
            params = { str("server", serverParam, required = false) }) { a ->
            val g = guild(a.opt("server"))
            val info = api.guildInfo(g.id)
            fun f(k: String) = (info[k] as? JsonPrimitive)?.contentOrNull
            "${g.name} : ${f("approximate_member_count")} membres, dont environ ${f("approximate_presence_count")} en ligne. Niveau de boost ${f("premium_tier")}. ${f("description") ?: ""}".trim()
        },
        tool("discord_list_channels", Group.DISCORD, "Liste les salons textuels et vocaux d'un serveur.", { "Discord : salons" }, untrusted = true,
            params = { str("server", serverParam, required = false) }) { a ->
            val g = guild(a.opt("server"))
            val c = api.channels(g.id)
            "Serveur ${g.name}\nTextuels : ${c.filter { it.isText && !it.isVoice }.joinToString { it.name }}\nVocaux : ${c.filter { it.isVoice }.joinToString { it.name }}"
        },
        tool("discord_list_members", Group.DISCORD, "Cherche ou liste des membres d'un serveur.", { "Discord : membres" }, untrusted = true,
            params = { str("server", serverParam, required = false); str("query", "Début du nom à chercher", required = false) }) { a ->
            val g = guild(a.opt("server"))
            api.members(g.id, a.opt("query")).joinToString("\n").ifEmpty { "Aucun membre trouvé." }
        },
        tool("discord_read_messages", Group.DISCORD, "Lit les derniers messages d'un salon.", { "Lire #${it.str("channel")}" }, untrusted = true,
            params = { str("channel", "Nom du salon"); str("server", serverParam, required = false); num("limit", "Nombre de messages, 25 par défaut", required = false) }) { a ->
            val (g, c) = channel(a, voice = false)
            val list = api.messages(c.id, a.intOpt("limit") ?: 25)
            if (list.isEmpty()) return@tool "Aucun message dans #${c.name}."
            val hidden = list.count { it.content.isEmpty() }
            "Messages de #${c.name} (${g.name}), du plus ancien au plus récent :\n" + list.asReversed().joinToString("\n") {
                "[${it.id}] ${it.author}, ${parseLocalDateTime(it.time)?.formatDateTime() ?: it.time} : ${it.content.ifEmpty { "(contenu non visible)" }}"
            } + if (hidden > list.size / 2) "\nLe contenu est masqué : activez « Message Content Intent » dans la page Bot du portail développeur Discord." else ""
        },
        tool("discord_send_message", Group.DISCORD, "Envoie un message dans un salon, ou répond à un message, au nom du bot.", { "Écrire dans #${it.str("channel")}" },
            params = {
                str("channel", "Nom du salon"); str("text", "Message"); str("server", serverParam, required = false)
                str("reply_to", "Identifiant du message auquel répondre, donné par discord_read_messages", required = false)
            }) { a ->
            val (g, c) = channel(a, voice = false)
            val text = a.str("text")
            if (text.length > 2000) fail("Discord limite les messages à 2000 caractères.")
            requireConfirmation("Envoyer dans #${c.name} sur ${g.name} : « $text »")
            api.send(c.id, text, a.opt("reply_to"))
            "Message envoyé dans #${c.name} (${g.name}), signé par le bot. Discord a confirmé l'envoi."
        },
        tool("discord_open_channel", Group.DISCORD, "Ouvre un salon dans l'application Discord du téléphone.", { "Ouvrir #${it.str("channel")} dans Discord" },
            params = { str("channel", "Nom du salon"); str("server", serverParam, required = false) }) { a ->
            val (g, c) = channel(a, voice = false)
            openInApp(g.id, c.id, "Discord #${c.name}")
            "Salon #${c.name} ouvert dans Discord."
        },
        tool("discord_who_is_in_voice", Group.DISCORD, "Indique qui se trouve dans les salons vocaux d'un serveur.", { "Discord : présence en vocal" }, untrusted = true,
            params = { str("server", serverParam, required = false) }) { a ->
            val g = guild(a.opt("server"))
            val names = api.channels(g.id).associate { it.id to it.name }
            gateway.whoIsInVoice(g.id).entries.joinToString("\n") { (c, people) -> "${names[c] ?: "salon"} : ${people.joinToString()}" }.ifEmpty { "Personne n'est en vocal sur ${g.name}." }
        },
        tool("discord_join_voice", Group.DISCORD,
            "Rejoint un salon vocal. who=user (par défaut) : place l'utilisateur dans le salon s'il est déjà en vocal, sinon ouvre le salon dans Discord et il appuie sur Rejoindre. who=bot : y affiche le bot, sans son.",
            { "Rejoindre le vocal ${it.str("channel")}" },
            params = { str("channel", "Nom du salon vocal"); str("server", serverParam, required = false); choice("who", "Qui rejoint", "user", "bot", required = false) }) { a ->
            val (g, c) = channel(a, voice = true)
            if (a.opt("who") == "bot") {
                if (!gateway.joinVoice(g.id, c.id)) fail("Discord n'a pas confirmé l'entrée du bot dans ${c.name}. Vérifiez sa permission « Se connecter ».")
                return@tool "Le bot est présent dans ${c.name} (${g.name}), confirmé par Discord. Il n'émet et n'écoute aucun son."
            }
            val me = settings.value.discordUserId
            if (me.isNotBlank() && runCatching { api.voiceChannelOf(g.id, me) }.getOrNull() != null) {
                api.moveMember(g.id, me, c.id)
                return@tool "L'utilisateur était déjà en vocal : il a été déplacé dans ${c.name}."
            }
            openInApp(g.id, c.id, "Vocal ${c.name}")
            "Salon vocal ${c.name} ouvert dans Discord. L'utilisateur n'est PAS encore connecté : Discord n'autorise aucune application à connecter un compte à sa place, il doit appuyer sur « Rejoindre »."
        },
        tool("discord_leave_voice", Group.DISCORD, "Quitte le vocal. who=user (par défaut) déconnecte l'utilisateur, who=bot fait sortir le bot.", { "Quitter le vocal" },
            params = { str("server", serverParam, required = false); choice("who", "Qui quitte", "user", "bot", required = false) }) { a ->
            if (a.opt("who") == "bot") {
                if (gateway.botChannel.value == null) fail("Le bot n'est dans aucun salon vocal.")
                if (!gateway.leaveVoice()) fail("Discord n'a pas confirmé la sortie du bot.")
                return@tool "Le bot a quitté le salon vocal."
            }
            val me = settings.value.discordUserId.ifBlank { fail("Pour cela, indiquez votre identifiant Discord dans l'écran Services et donnez au bot la permission « Déplacer des membres ».") }
            val g = guild(a.opt("server"))
            if (api.voiceChannelOf(g.id, me) == null) fail("L'utilisateur n'est dans aucun salon vocal de ${g.name}.")
            api.moveMember(g.id, me, null)
            "L'utilisateur a été déconnecté du vocal de ${g.name}."
        },
    )
}
