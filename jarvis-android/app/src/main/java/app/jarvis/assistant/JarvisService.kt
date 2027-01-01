package app.jarvis.assistant

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.IBinder
import android.os.PowerManager
import app.jarvis.JarvisApp
import app.jarvis.MainActivity
import app.jarvis.R
import app.jarvis.core.Channels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Service de premier plan (type microphone) : garde JARVIS à l'écoute pendant
 * qu'une autre application, un jeu par exemple, est à l'écran.
 */
class JarvisService : Service() {
    private val app get() = application as JarvisApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false
    private var screenOff = false
    private var lowBattery = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> screenOff = true
                Intent.ACTION_SCREEN_ON -> screenOff = false
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    lowBattery = level <= 15 && intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0
                }
            }
            updatePause()
        }
    }

    private var lastReason: String? = null
    private fun updatePause() {
        val s = app.settings.value
        val reason = when {
            lowBattery && s.pauseOnLowBattery -> "batterie faible"
            screenOff && !s.listenScreenOff -> "écran éteint"
            else -> null
        }
        if (reason != lastReason) { lastReason = reason; app.engine.setPauseReason(reason) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(NOTIFICATION, notification("Démarrage…", null, false), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            // Android refuse parfois l'accès au micro depuis l'arrière-plan : on invite à toucher.
            invite(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            running = true
            screenOff = !getSystemService(PowerManager::class.java).isInteractive
            registerReceiver(receiver, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_BATTERY_CHANGED)
            })
            getSystemService(NotificationManager::class.java).cancel(INVITE)
            app.engine.onServiceState(true)
            observe()
        }
        return START_STICKY
    }

    private fun observe() {
        scope.launch {
            combine(app.engine.state, app.settings.state) { state, settings ->
                Triple(
                    when (state.phase) {
                        Phase.LISTENING -> "Je vous écoute…"
                        Phase.THINKING -> state.activity ?: "Réflexion…"
                        Phase.SPEAKING -> "Réponse en cours"
                        Phase.CONFIRMING -> state.confirm ?: "Confirmation"
                        Phase.IDLE -> when {
                            !settings.wakeEnabled -> "Écoute désactivée"
                            state.wakePausedReason != null -> "Écoute en pause : ${state.wakePausedReason}"
                            else -> "À l'écoute de « ${settings.wakePhrase} »"
                        }
                    },
                    state.confirm, state.phase == Phase.IDLE && !settings.wakeEnabled,
                )
            }.distinctUntilChanged().collectLatest { (text, confirm, useless) ->
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(text, confirm, true))
                if (useless) { delay(2500); stopSelf() }
            }
        }
        scope.launch { app.settings.state.map { it.pauseOnLowBattery to it.listenScreenOff }.distinctUntilChanged().collect { updatePause() } }
    }

    private fun notification(text: String, confirm: String?, actions: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, Channels.SERVICE)
            .setSmallIcon(R.drawable.ic_stat_jarvis).setContentTitle("J.A.R.V.I.S").setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open)
            .setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true).setColor(0xFF22E3FF.toInt())
            .setForegroundServiceBehavior31()
            .apply {
                fun action(label: String, name: String) = addAction(Notification.Action.Builder(null, label, ActionReceiver.intent(this@JarvisService, name)).build())
                if (confirm != null) { action("Confirmer", ActionReceiver.YES); action("Annuler", ActionReceiver.NO) }
                else if (actions) { action("Parler", ActionReceiver.TALK); action("Couper l'écoute", ActionReceiver.DISABLE) }
            }
            .build()
    }

    private fun Notification.Builder.setForegroundServiceBehavior31() = apply {
        if (android.os.Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
    }

    override fun onDestroy() {
        scope.cancel()
        if (started) runCatching { unregisterReceiver(receiver) }
        running = false
        app.engine.setPauseReason(null)
        app.engine.onServiceState(false)
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION = 1
        private const val INVITE = 2
        @Volatile var running = false
            private set

        /** Renvoie faux si Android a refusé le démarrage. */
        fun start(context: Context): Boolean = runCatching { context.startForegroundService(Intent(context, JarvisService::class.java)) }.isSuccess

        fun startOrInvite(app: JarvisApp) {
            if (running || !app.microphone.hasPermission()) return
            // Hors écran, seul l'assistant par défaut a le droit d'ouvrir le micro.
            if (!(app.launcher.inForeground || app.launcher.isDefaultAssistant()) || !start(app)) invite(app)
        }

        private fun invite(context: Context) {
            val open = PendingIntent.getActivity(context, 3, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            context.getSystemService(NotificationManager::class.java).notify(INVITE,
                Notification.Builder(context, Channels.RESULTS).setSmallIcon(R.drawable.ic_stat_jarvis)
                    .setContentTitle("JARVIS n'écoute plus").setContentText("Touchez pour réactiver l'écoute en arrière-plan.")
                    .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build())
        }
    }
}

/** Boutons de la notification. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as JarvisApp
        when (intent.action) {
            TALK -> app.engine.toggleTalk()
            DISABLE -> app.settings.update { it.copy(wakeEnabled = false) }
            YES -> app.engine.answerConfirm(true)
            NO -> app.engine.answerConfirm(false)
        }
    }

    companion object {
        const val TALK = "app.jarvis.TALK"
        const val DISABLE = "app.jarvis.DISABLE"
        const val YES = "app.jarvis.YES"
        const val NO = "app.jarvis.NO"
        fun intent(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
            context, 0, Intent(context, ActionReceiver::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
    }
}
