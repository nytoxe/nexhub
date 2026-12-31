package app.jarvis.automation

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.jarvis.core.bestMatch
import app.jarvis.core.formatDateTime
import app.jarvis.core.similarity
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Notifications reçues, gardées uniquement en mémoire vive (jamais écrites sur
 * le disque) et seulement si l'utilisateur a accordé l'accès.
 */
object NotificationStore {
    class Item(
        val key: String, val app: String, val packageName: String, val title: String, val text: String,
        val time: Long, val reply: Notification.Action?, @Volatile var active: Boolean = true,
    )

    private val items = LinkedHashMap<String, Item>()
    val connected = MutableStateFlow(false)

    @Synchronized fun put(item: Item) {
        items.remove(item.key)
        items[item.key] = item
        while (items.size > 80) items.remove(items.keys.first())
    }
    @Synchronized fun removed(key: String) { items[key]?.active = false }
    @Synchronized fun all(): List<Item> = items.values.sortedByDescending { it.time }
    @Synchronized fun get(key: String): Item? = items[key]
    @Synchronized fun clear() = items.clear()
}

class JarvisNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        NotificationStore.connected.value = true
        runCatching { activeNotifications?.sortedBy { it.postTime }?.forEach(::record) }
    }

    override fun onListenerDisconnected() { NotificationStore.connected.value = false }
    override fun onNotificationPosted(sbn: StatusBarNotification) = record(sbn)
    override fun onNotificationRemoved(sbn: StatusBarNotification) = NotificationStore.removed(sbn.key)

    private fun record(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (sbn.packageName == packageName || sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras
        val messages = Notification.MessagingStyle.Message.getMessagesFromBundleArray(extras.getParcelableArray(Notification.EXTRA_MESSAGES))
        val text = if (messages.isNotEmpty()) {
            messages.takeLast(8).joinToString("\n") { m -> (m.senderPerson?.name ?: "Vous").toString() + " : " + (m.text ?: "") }
        } else {
            (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        }
        val title = (extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: extras.getCharSequence(Notification.EXTRA_TITLE))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
        val reply = n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
        NotificationStore.put(NotificationStore.Item(sbn.key, label, sbn.packageName, title, text.take(1500), sbn.postTime, reply))
    }

    companion object {
        fun isGranted(context: Context): Boolean =
            context.getSystemService(NotificationManager::class.java)
                .isNotificationListenerAccessGranted(ComponentName(context, JarvisNotificationListener::class.java))
    }
}

class NotificationTools(private val context: Context) {
    private fun check() {
        if (!JarvisNotificationListener.isGranted(context)) fail("L'accès aux notifications n'est pas accordé à JARVIS (écran Services).")
        if (!NotificationStore.connected.value) fail("Android n'a pas encore relié JARVIS aux notifications. Réessayez dans un instant.")
    }

    val tools = listOf(
        tool("read_notifications", Group.NOTIFICATIONS,
            "Lit les notifications récentes du téléphone, y compris les messages reçus (WhatsApp, SMS, Discord...). C'est le seul moyen de voir les messages privés.",
            { it.opt("app")?.let { a -> "Lire les notifications $a" } ?: "Lire les notifications" }, untrusted = true,
            params = { str("app", "Limiter à une application, ex. Discord", required = false); num("limit", "Nombre maximum, 15 par défaut", required = false) }) { a ->
            check()
            var list = NotificationStore.all()
            a.opt("app")?.let { app -> list = list.filter { similarity(app, it.app) >= 0.68 } }
            list = list.take((a.intOpt("limit") ?: 15).coerceIn(1, 40))
            list.joinToString("\n\n") {
                "[${it.key}] ${it.app}, ${it.time.formatDateTime()}${if (it.active) "" else ", déjà effacée"}${if (it.reply != null && it.active) ", réponse possible" else ""}\n${it.title}\n${it.text}"
            }.ifEmpty { "Aucune notification" + (a.opt("app")?.let { " de $it" } ?: "") + " depuis que JARVIS y a accès." }
        },

        tool("reply_to_notification", Group.NOTIFICATIONS,
            "Répond à un message par le bouton « Répondre » de sa notification. Fonctionne seulement si la notification est encore présente et accepte une réponse.",
            { "Répondre à ${it.str("recipient")}" },
            params = { str("key", "Identifiant entre crochets donné par read_notifications"); str("recipient", "Nom de la personne ou de la conversation"); str("text", "Réponse à envoyer") }) { a ->
            check()
            val item = NotificationStore.get(a.str("key")) ?: NotificationStore.all().filter { it.active && it.reply != null }.bestMatch(a.str("recipient")) { it.title }
                ?: fail("Cette notification n'existe plus.")
            val action = item.reply?.takeIf { item.active } ?: fail("Cette notification a disparu ou n'accepte pas de réponse directe.")
            requireConfirmation("Envoyer à ${item.title} sur ${item.app} : « ${a.str("text")} »")
            val inputs = action.remoteInputs
            val fill = Intent()
            RemoteInput.addResultsToIntent(inputs, fill, Bundle().apply { inputs.filter { it.allowFreeFormInput }.forEach { putCharSequence(it.resultKey, a.str("text")) } })
            RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
            try {
                action.actionIntent.send(context, 0, fill)
            } catch (e: PendingIntent.CanceledException) {
                fail("${item.app} n'accepte plus de réponse à cette notification. Rien n'a été envoyé.")
            }
            "Réponse transmise à ${item.app} pour ${item.title}. C'est ${item.app} qui se charge de l'envoi."
        },
    )
}
