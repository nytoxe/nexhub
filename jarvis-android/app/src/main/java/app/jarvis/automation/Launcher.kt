package app.jarvis.automation

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.jarvis.R
import app.jarvis.assistant.JarvisInteractionService
import app.jarvis.core.Channels

/** Ouverture d'écrans, avec le respect des règles d'Android sur les lancements en arrière-plan. */
class Launcher(private val context: Context) {
    val inForeground get() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    fun isDefaultAssistant(): Boolean =
        context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT) ||
            VoiceInteractionService.isActiveService(context, ComponentName(context, JarvisInteractionService::class.java))

    fun canLaunch() = inForeground || Settings.canDrawOverlays(context) || isDefaultAssistant()

    /** Lance l'écran demandé, ou explique honnêtement pourquoi c'est impossible. */
    fun start(intent: Intent, what: String) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (canLaunch()) {
            try {
                context.startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                fail("Aucune application installée ne peut faire ceci : $what.")
            }
            return
        }
        val pending = PendingIntent.getActivity(context, what.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        context.getSystemService(NotificationManager::class.java).notify(
            what.hashCode(),
            Notification.Builder(context, Channels.RESULTS).setSmallIcon(R.drawable.ic_stat_jarvis)
                .setContentTitle(what).setContentText("Touchez pour ouvrir").setContentIntent(pending).setAutoCancel(true).build()
        )
        fail("Android interdit d'ouvrir un écran depuis l'arrière-plan sans l'autorisation « Superposition » ou le rôle d'assistant par défaut. Une notification à toucher a été affichée à la place.")
    }
}
