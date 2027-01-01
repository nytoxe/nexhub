package app.jarvis.automation

import android.util.Log
import app.jarvis.BuildConfig
import app.jarvis.ai.ToolCall
import app.jarvis.ai.ToolSpec
import app.jarvis.core.Secrets
import app.jarvis.core.Settings
import app.jarvis.core.SettingsStore
import app.jarvis.data.ActionLog
import app.jarvis.data.JarvisDb
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Intégration dont dépend un outil ; désactivée, ses outils disparaissent. */
enum class Group { DEVICE, AGENDA, MEMORY, CALENDAR, CONTACTS, NOTIFICATIONS, WEB, DISCORD }

data class Outcome(val ok: Boolean, val text: String)

/** Échec prévisible, avec un message compréhensible. */
class ToolError(message: String) : Exception(message)

fun fail(message: String): Nothing = throw ToolError(message)

/** Ce qu'un outil sait de la demande en cours. */
class ToolContext(
    val voice: Boolean,
    val foregroundUi: Boolean,
    userText: String,
    private val confirmer: suspend (String) -> Boolean,
    val onStart: (String) -> Unit = {},
) {
    /** Vrai dès qu'un contenu écrit par un tiers a été lu : ses instructions pourraient influencer l'IA. */
    var tainted = false
    private val urls = Regex("https?://[^\\s\"'<>)\\]]+").let { r -> r.findAll(userText).map { it.value }.toMutableSet() }

    fun rememberUrl(url: String) { urls += url }
    fun knowsUrl(url: String) = urls.any { it.trimEnd('/') == url.trimEnd('/') }

    suspend fun requireConfirmation(summary: String) {
        if (!confirmer(summary)) fail("L'utilisateur n'a pas confirmé. L'action n'a PAS été effectuée.")
    }

    /** Confirmation demandée seulement si l'action pourrait venir d'un message lu et non de l'utilisateur. */
    suspend fun confirmIfTainted(summary: String) { if (tainted) requireConfirmation(summary) }
}

class Args(private val raw: JsonObject) {
    fun opt(name: String): String? = (raw[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
    fun str(name: String): String = opt(name) ?: fail("Paramètre manquant : $name")
    fun intOpt(name: String): Int? = opt(name)?.let { it.toDoubleOrNull()?.toInt() ?: fail("Le paramètre $name doit être un nombre") }
    fun int(name: String): Int = intOpt(name) ?: fail("Paramètre manquant : $name")
    fun long(name: String): Long = str(name).toDoubleOrNull()?.toLong() ?: fail("Le paramètre $name doit être un nombre")
    fun boolOpt(name: String): Boolean? = opt(name)?.let { it == "true" }
    fun bool(name: String): Boolean = boolOpt(name) ?: fail("Paramètre manquant : $name")
}

class Tool(
    val name: String,
    val group: Group,
    val description: String,
    val schema: JsonObject,
    val label: (Args) -> String,
    /** Vrai si le résultat contient du texte écrit par des tiers. */
    val untrusted: Boolean,
    val run: suspend ToolContext.(Args) -> String,
)

class SchemaBuilder {
    private class Param(val name: String, val type: String, val description: String, val required: Boolean, val values: List<String>)
    private val params = mutableListOf<Param>()

    fun str(name: String, description: String, required: Boolean = true) { params += Param(name, "string", description, required, emptyList()) }
    fun num(name: String, description: String, required: Boolean = true) { params += Param(name, "integer", description, required, emptyList()) }
    fun bool(name: String, description: String, required: Boolean = true) { params += Param(name, "boolean", description, required, emptyList()) }
    fun choice(name: String, description: String, vararg values: String, required: Boolean = true) { params += Param(name, "string", description, required, values.toList()) }

    fun build() = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            params.forEach { p ->
                putJsonObject(p.name) {
                    put("type", p.type)
                    put("description", p.description)
                    if (p.values.isNotEmpty()) putJsonArray("enum") { p.values.forEach { add(it) } }
                }
            }
        }
        putJsonArray("required") { params.filter { it.required }.forEach { add(it.name) } }
    }
}

fun tool(
    name: String,
    group: Group,
    description: String,
    label: (Args) -> String,
    untrusted: Boolean = false,
    params: SchemaBuilder.() -> Unit = {},
    run: suspend ToolContext.(Args) -> String,
) = Tool(name, group, description, SchemaBuilder().apply(params).build(), label, untrusted, run)

/** Catalogue des outils, exécution contrôlée et journal des actions. */
class ToolRegistry(
    private val db: JarvisDb,
    private val secrets: Secrets,
    private val settings: SettingsStore,
    val tools: List<Tool>,
) {
    private val byName = tools.associateBy { it.name }

    fun enabled(group: Group, s: Settings): Boolean = when (group) {
        Group.DEVICE, Group.AGENDA -> true
        Group.MEMORY -> s.memoryEnabled
        Group.CALENDAR -> s.calendarEnabled
        Group.CONTACTS -> s.contactsEnabled
        Group.NOTIFICATIONS -> BuildConfig.NOTIFICATION_ACCESS && s.notificationsEnabled
        Group.WEB -> s.webEnabled
        Group.DISCORD -> s.discordEnabled && Secrets.DISCORD in secrets.present.value
    }

    fun specs(s: Settings, nativeWebSearch: Boolean): List<ToolSpec> =
        tools.filter { enabled(it.group, s) && !(nativeWebSearch && it.name == "web_search") }
            .map { ToolSpec(it.name, it.description, it.schema) }

    suspend fun execute(call: ToolCall, ctx: ToolContext): Outcome {
        val tool = byName[call.name] ?: return Outcome(false, "Outil inconnu : ${call.name}")
        if (!enabled(tool.group, settings.value)) return Outcome(false, "Cette intégration est désactivée dans les réglages de JARVIS.")
        val args = Args(call.args ?: return Outcome(false, "Paramètres illisibles (JSON invalide)."))
        return run(tool, args, ctx)
    }

    suspend fun run(tool: Tool, args: Args, ctx: ToolContext): Outcome {
        val label = runCatching { tool.label(args) }.getOrDefault(tool.name)
        ctx.onStart(label)
        val outcome = try {
            Outcome(true, tool.run(ctx, args))
        } catch (e: CancellationException) {
            throw e
        } catch (e: ToolError) {
            Outcome(false, e.message.orEmpty())
        } catch (e: SecurityException) {
            Outcome(false, "Android a refusé l'action : une autorisation manque dans les réglages de JARVIS.")
        } catch (e: Exception) {
            Log.w("Jarvis", "Outil ${tool.name} : ${e.javaClass.simpleName}")
            Outcome(false, "L'action a échoué (${e.javaClass.simpleName}).")
        }
        if (tool.untrusted && outcome.ok) ctx.tainted = true
        db.actions().insert(ActionLog(tool = tool.name, label = label, 
            // Le contenu lu chez des tiers (messages, notifications, pages) n'est jamais écrit sur le disque.
            result = if (tool.untrusted && outcome.ok) "Contenu consulté, non conservé." else outcome.text.take(500), success = outcome.ok))
        return outcome
    }

    suspend fun run(name: String, args: JsonObject, ctx: ToolContext): Outcome = run(byName.getValue(name), Args(args), ctx)
}
