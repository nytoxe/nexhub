package app.jarvis.ui

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.jarvis.JarvisApp
import app.jarvis.assistant.JarvisService
import app.jarvis.automation.JarvisNotificationListener

/** État réel des autorisations, relu à chaque retour dans l'application. */
class Permissions(private val context: Context) {
    private val app = context.applicationContext as JarvisApp
    internal var tick by mutableIntStateOf(0)
    internal var request: (Array<String>) -> Unit = {}
    internal var quiet = false
    internal var afterMic by mutableStateOf<(() -> Unit)?>(null)

    fun refresh() { tick++ }
    private fun <T> live(read: () -> T): T { tick; return read() }

    fun has(name: String) = live { context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED }
    val mic get() = has(Manifest.permission.RECORD_AUDIO)
    val notifications get() = live { context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() }
    val overlay get() = live { Settings.canDrawOverlays(context) }
    val assistant get() = live { app.launcher.isDefaultAssistant() }
    val battery get() = live { context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName) }
    val listener get() = live { JarvisNotificationListener.isGranted(context) }
    val writeSettings get() = live { Settings.System.canWrite(context) }
    val doNotDisturb get() = live { context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted }
    val calendar get() = has(Manifest.permission.READ_CALENDAR) && has(Manifest.permission.WRITE_CALENDAR)
    val contacts get() = has(Manifest.permission.READ_CONTACTS)
    val xiaomi = Build.MANUFACTURER.lowercase() in listOf("xiaomi", "redmi", "poco")

    fun ready(s: app.jarvis.core.Settings) = mic && notifications && (!s.overlay || overlay) && assistant && battery

    fun withMic(action: () -> Unit) {
        if (mic) action() else { afterMic = action; ask(Manifest.permission.RECORD_AUDIO) }
    }

    /** Premier lancement : demande le micro, puis met JARVIS en écoute permanente. */
    fun introduce(action: () -> Unit) {
        quiet = true
        afterMic = action
        if (Build.VERSION.SDK_INT >= 33) ask(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS) else ask(Manifest.permission.RECORD_AUDIO)
    }

    fun ask(vararg names: String) = request(arrayOf(*names))

    /** Ouvre le premier écran disponible parmi ceux proposés. */
    fun open(vararg intents: Intent) {
        for (i in intents) if (runCatching { context.startActivity(i) }.isSuccess) return
        Toast.makeText(context, "Cet écran n'existe pas sur ce téléphone.", Toast.LENGTH_LONG).show()
    }

    private val pkg: Uri = Uri.parse("package:${context.packageName}")
    val appDetails get() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)

    fun openNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) ask(Manifest.permission.POST_NOTIFICATIONS)
        else open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName), appDetails)
    }
    fun openOverlay() = open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg), appDetails)
    fun openAssistant() = open(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS), Intent("android.settings.MANAGE_DEFAULT_APPS_SETTINGS"), Intent(Settings.ACTION_SETTINGS))
    @android.annotation.SuppressLint("BatteryLife")
    fun openBattery() = open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg), Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    fun openListener() = open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    fun openWriteSettings() = open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkg))
    fun openDoNotDisturb() = open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
    fun openAutostart() = open(Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")), appDetails)
    fun openMiuiPermissions() = open(
        Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity").putExtra("extra_pkgname", context.packageName), appDetails)
}

@Composable
fun rememberPermissions(): Permissions {
    val context = LocalContext.current
    val p = remember { Permissions(context) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        p.refresh()
        val action = p.afterMic
        p.afterMic = null
        if (result[Manifest.permission.RECORD_AUDIO] == true) action?.invoke()
        // Refus définitif : Android n'affiche plus la demande, seul l'écran de réglages reste possible.
        val blocked = result.filterValues { !it }.keys.any { (context as? Activity)?.shouldShowRequestPermissionRationale(it) == false }
        val quiet = p.quiet
        p.quiet = false
        if (blocked && !quiet) { Toast.makeText(context, "Autorisation refusée. Vous pouvez l'accorder dans les réglages de l'application.", Toast.LENGTH_LONG).show(); p.open(p.appDetails) }
    }
    p.request = { launcher.launch(it) }
    LifecycleResumeEffect(Unit) {
        p.refresh()
        val app = context.applicationContext as JarvisApp
        if (app.settings.value.wakeEnabled && !JarvisService.running && app.microphone.hasPermission()) JarvisService.start(app)
        app.engine.refreshWake()
        onPauseOrDispose { }
    }
    return p
}
