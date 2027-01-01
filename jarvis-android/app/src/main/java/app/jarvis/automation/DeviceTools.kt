package app.jarvis.automation

import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.view.KeyEvent
import app.jarvis.core.bestMatch
import app.jarvis.core.similarity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Commandes du téléphone, toutes par des API Android publiques. */
class DeviceTools(private val context: Context, private val launcher: Launcher) {
    private val audio = context.getSystemService(AudioManager::class.java)

    data class App(val label: String, val packageName: String)

    @Volatile private var cache: Pair<Long, List<App>>? = null

    fun installedApps(fresh: Boolean = false): List<App> {
        cache?.takeIf { !fresh && System.currentTimeMillis() - it.first < 300_000 }?.let { return it.second }
        return queryApps().also { cache = System.currentTimeMillis() to it }
    }

    private fun queryApps(): List<App> {
        val pm = context.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { App(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.packageName }.filter { it.packageName != context.packageName }
    }

    fun findApp(name: String): App? = installedApps().bestMatch(name) { it.label }

    private fun openApp(name: String): String {
        var apps = installedApps()
        if (apps.bestMatch(name) { it.label } == null) apps = installedApps(fresh = true)
        val app = apps.bestMatch(name) { it.label } ?: run {
            val close = apps.sortedByDescending { similarity(name, it.label) }.take(4).joinToString { it.label }
            fail("Aucune application nommée « $name » n'est installée. Les plus proches : $close.")
        }
        val intent = context.packageManager.getLaunchIntentForPackage(app.packageName) ?: fail("${app.label} ne peut pas être ouverte.")
        launcher.start(intent, "Ouvrir ${app.label}")
        return "Ouverture de ${app.label} demandée à Android."
    }

    private val streams = mapOf(
        "media" to AudioManager.STREAM_MUSIC, "sonnerie" to AudioManager.STREAM_RING,
        "alarme" to AudioManager.STREAM_ALARM, "notifications" to AudioManager.STREAM_NOTIFICATION,
    )

    private fun setVolume(stream: String, percent: Int?, change: Int?): String {
        val id = streams[stream] ?: AudioManager.STREAM_MUSIC
        val max = audio.getStreamMaxVolume(id)
        val min = audio.getStreamMinVolume(id)
        val now = audio.getStreamVolume(id)
        val target = when {
            percent != null -> Math.round(percent.coerceIn(0, 100) / 100f * max)
            change != null -> (now + Math.round(change / 100f * max).let { if (it == 0) Integer.signum(change) else it })
            else -> fail("Précisez un niveau ou une variation.")
        }.coerceIn(min, max)
        audio.setStreamVolume(id, target, 0)
        val got = audio.getStreamVolume(id)
        if (got != target) fail("Android a laissé le volume à ${got * 100 / max} %.")
        return "Volume ($stream) réglé à ${got * 100 / max} %."
    }

    private fun torch(on: Boolean): String {
        val cm = context.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: fail("Ce téléphone n'a pas de lampe.")
        cm.setTorchMode(id, on)
        return if (on) "Lampe allumée." else "Lampe éteinte."
    }

    private fun status(): String {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.let { it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / it.getIntExtra(BatteryManager.EXTRA_SCALE, 100) }
        val charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val net = when {
            caps == null -> "aucune connexion"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "données mobiles"
            else -> "connecté"
        }
        val disk = StatFs(Environment.getDataDirectory().path)
        val vol = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val ringer = when (audio.ringerMode) { AudioManager.RINGER_MODE_SILENT -> "silencieux"; AudioManager.RINGER_MODE_VIBRATE -> "vibreur"; else -> "sonnerie active" }
        return "Batterie : ${level ?: "inconnue"} %${if (charging) " (en charge)" else ""}. Réseau : $net. Volume média : $vol %. Mode : $ringer. " +
            "Stockage libre : ${disk.availableBytes / 1_000_000_000} Go sur ${disk.totalBytes / 1_000_000_000} Go. ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}."
    }

    private val screens = mapOf(
        "general" to Settings.ACTION_SETTINGS, "wifi" to Settings.ACTION_WIFI_SETTINGS, "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
        "internet" to Settings.Panel.ACTION_INTERNET_CONNECTIVITY, "affichage" to Settings.ACTION_DISPLAY_SETTINGS, "son" to Settings.ACTION_SOUND_SETTINGS,
        "batterie" to Intent.ACTION_POWER_USAGE_SUMMARY, "localisation" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
        "mode_avion" to Settings.ACTION_AIRPLANE_MODE_SETTINGS, "nfc" to Settings.ACTION_NFC_SETTINGS, "stockage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
        "applications" to Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS, "date_heure" to Settings.ACTION_DATE_SETTINGS,
        "langue" to Settings.ACTION_LOCALE_SETTINGS, "securite" to Settings.ACTION_SECURITY_SETTINGS, "partage_connexion" to Settings.ACTION_WIRELESS_SETTINGS,
        "ne_pas_deranger" to "android.settings.ZEN_MODE_SETTINGS",
    )

    private fun web(url: String): Uri {
        val full = if (url.contains("://")) url else "https://$url"
        val uri = Uri.parse(full)
        if (uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank()) fail("Adresse web invalide.")
        return uri
    }

    val tools = listOf(
        tool("open_app", Group.DEVICE, "Ouvre une application installée sur le téléphone. Cela met l'application au premier plan.",
            { "Ouvrir ${it.str("name")}" }, params = { str("name", "Nom de l'application") }) { openApp(it.str("name")) },

        tool("open_website", Group.DEVICE, "Ouvre une page web dans le navigateur.", { "Ouvrir ${it.str("url")}" },
            params = { str("url", "Adresse complète en https") }) { a ->
            val uri = web(a.str("url"))
            if (!knowsUrl(uri.toString())) confirmIfTainted("Ouvrir le site $uri")
            launcher.start(Intent(Intent.ACTION_VIEW, uri), "Ouvrir ${uri.host}")
            "Page $uri ouverte dans le navigateur."
        },

        tool("open_browser_search", Group.DEVICE, "Affiche une recherche dans le navigateur. À utiliser seulement si l'utilisateur veut voir les résultats à l'écran.",
            { "Rechercher « ${it.str("query")} »" }, params = { str("query", "Texte à rechercher") }) { a ->
            confirmIfTainted("Rechercher « ${a.str("query")} » dans le navigateur")
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(a.str("query"))))
            launcher.start(intent, "Recherche web")
            "Recherche affichée dans le navigateur."
        },

        tool("open_settings", Group.DEVICE, "Ouvre un écran des paramètres Android. Wi-Fi, Bluetooth, mode avion et localisation ne peuvent être changés que par l'utilisateur dans ces écrans.",
            { "Paramètres : ${it.str("screen")}" }, params = { choice("screen", "Écran voulu", *screens.keys.toTypedArray()) }) { a ->
            launcher.start(Intent(screens[a.str("screen")] ?: Settings.ACTION_SETTINGS), "Paramètres ${a.str("screen")}")
            "Écran « ${a.str("screen")} » ouvert. L'utilisateur doit y faire lui-même le réglage."
        },

        tool("set_volume", Group.DEVICE, "Règle le volume. Donner soit level (absolu), soit change (relatif).", { "Volume ${it.opt("level")?.plus(" %") ?: it.opt("change")?.let { c -> if (c.startsWith("-")) "moins fort" else "plus fort" } ?: ""}" },
            params = {
                choice("stream", "Type de son", "media", "sonnerie", "alarme", "notifications", required = false)
                num("level", "Niveau de 0 à 100", required = false); num("change", "Variation en points, ex. 15 ou -15", required = false)
            }) { a -> setVolume(a.opt("stream") ?: "media", a.intOpt("level"), a.intOpt("change")) },

        tool("media_control", Group.DEVICE, "Commande la lecture en cours (musique, vidéo).", { "Lecture : ${it.str("action")}" },
            params = { choice("action", "Commande", "lecture", "pause", "suivant", "precedent", "arret") }) { a ->
            val code = when (a.str("action")) {
                "lecture" -> KeyEvent.KEYCODE_MEDIA_PLAY; "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE; "suivant" -> KeyEvent.KEYCODE_MEDIA_NEXT
                "precedent" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; "arret" -> KeyEvent.KEYCODE_MEDIA_STOP; else -> fail("Commande inconnue")
            }
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            "Commande « ${a.str("action")} » envoyée au lecteur actif. Android n'indique pas si un lecteur l'a prise en compte."
        },

        tool("set_flashlight", Group.DEVICE, "Allume ou éteint la lampe torche.", { if (it.bool("on")) "Allumer la lampe" else "Éteindre la lampe" },
            params = { bool("on", "true pour allumer") }) { torch(it.bool("on")) },

        tool("set_brightness", Group.DEVICE, "Règle la luminosité de l'écran.", { "Luminosité ${it.int("level")} %" },
            params = { num("level", "Niveau de 1 à 100") }) { a ->
            if (!Settings.System.canWrite(context)) fail("L'autorisation « Modifier les paramètres système » n'est pas accordée à JARVIS (Paramètres > Autorisations dans l'application).")
            val level = a.int("level").coerceIn(1, 100)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, level * 255 / 100)
            "Luminosité réglée à environ $level %."
        },

        tool("set_sound_mode", Group.DEVICE, "Change le mode sonore du téléphone.", { "Mode ${it.str("mode")}" },
            params = { choice("mode", "Mode voulu", "sonnerie", "vibreur", "silencieux", "ne_pas_deranger", "ne_pas_deranger_off") }) { a ->
            val nm = context.getSystemService(NotificationManager::class.java)
            val mode = a.str("mode")
            if (mode != "vibreur" && !nm.isNotificationPolicyAccessGranted) fail("L'accès « Ne pas déranger » n'est pas accordé à JARVIS (Paramètres > Autorisations dans l'application).")
            when (mode) {
                "sonnerie" -> audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
                "vibreur" -> audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                "silencieux" -> audio.ringerMode = AudioManager.RINGER_MODE_SILENT
                "ne_pas_deranger" -> nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                "ne_pas_deranger_off" -> nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            }
            "Mode « ${mode.replace('_', ' ')} » appliqué."
        },

        tool("get_device_status", Group.DEVICE, "Donne la batterie, le réseau, le volume et le stockage du téléphone.", { "État du téléphone" }) { status() },

        tool("copy_to_clipboard", Group.DEVICE, "Copie un texte dans le presse-papiers.", { "Copier un texte" }, params = { str("text", "Texte à copier") }) { a ->
            confirmIfTainted("Copier ce texte : « ${a.str("text").take(120)} »")
            withContext(Dispatchers.Main) { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("JARVIS", a.str("text"))) }
            "Texte copié."
        },

        tool("read_clipboard", Group.DEVICE, "Lit le presse-papiers. Android ne l'autorise que si l'application JARVIS est ouverte à l'écran.", { "Lire le presse-papiers" }, untrusted = true) {
            if (!launcher.inForeground) fail("Android interdit de lire le presse-papiers quand JARVIS n'est pas ouvert à l'écran.")
            val text = withContext(Dispatchers.Main) { context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }
            if (text.isNullOrBlank()) "Le presse-papiers est vide." else "Contenu du presse-papiers :\n${text.take(6000)}"
        },

        tool("share_text", Group.DEVICE, "Ouvre le menu de partage Android avec un texte ; l'utilisateur choisit l'application et valide.", { "Partager un texte" },
            params = { str("text", "Texte à partager") }) { a ->
            confirmIfTainted("Partager ce texte : « ${a.str("text").take(120)} »")
            launcher.start(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.str("text")), "Partager"), "Partager")
            "Menu de partage affiché ; l'utilisateur doit choisir l'application et envoyer."
        },

        tool("compose_sms", Group.DEVICE, "Prépare un SMS dans l'application Messages. L'utilisateur appuie lui-même sur envoyer.", { "Préparer un SMS" },
            params = { str("phone", "Numéro de téléphone (find_contact pour le trouver), vide si inconnu", required = false); str("text", "Texte du message") }) { a ->
            launcher.start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(a.opt("phone").orEmpty()))).putExtra("sms_body", a.str("text")), "SMS préparé")
            "SMS prêt dans l'application Messages, NON envoyé : l'utilisateur doit appuyer sur envoyer."
        },

        tool("dial_number", Group.DEVICE, "Affiche un numéro dans l'application Téléphone. L'utilisateur lance lui-même l'appel.", { "Composer ${it.str("phone")}" },
            params = { str("phone", "Numéro de téléphone") }) { a ->
            launcher.start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(a.str("phone")))), "Appeler ${a.str("phone")}")
            "Numéro affiché ; l'utilisateur doit appuyer sur appeler."
        },

        tool("navigate_to", Group.DEVICE, "Affiche un lieu ou un itinéraire dans l'application de cartes.", { "Aller à ${it.str("place")}" },
            params = { str("place", "Adresse ou nom du lieu") }) { a ->
            launcher.start(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a.str("place")))), "Carte : ${a.str("place")}")
            "Carte ouverte sur ${a.str("place")}."
        },

        tool("set_alarm_clock", Group.DEVICE, "Crée un réveil dans l'application Horloge du téléphone. Pour un minuteur, utiliser create_timer ; pour un rappel, create_reminder.",
            { "Réveil à ${it.int("hour")} h ${"%02d".format(it.int("minute"))}" },
            params = { num("hour", "Heure de 0 à 23"); num("minute", "Minutes de 0 à 59"); str("label", "Nom du réveil", required = false) }) { a ->
            launcher.start(
                Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, a.int("hour").coerceIn(0, 23)).putExtra(AlarmClock.EXTRA_MINUTES, a.int("minute").coerceIn(0, 59))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, a.opt("label") ?: "JARVIS").putExtra(AlarmClock.EXTRA_SKIP_UI, true), "Créer un réveil")
            "Demande de réveil transmise à l'application Horloge pour ${a.int("hour")} h ${"%02d".format(a.int("minute"))}."
        },

        tool("find_contact", Group.CONTACTS, "Cherche un contact du téléphone par son nom et donne ses numéros.", { "Chercher le contact ${it.str("name")}" },
            params = { str("name", "Nom à chercher") }) { a -> contacts(a.str("name")) },
    )

    private suspend fun contacts(name: String): String = withContext(Dispatchers.IO) {
        if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            fail("L'accès aux contacts n'est pas autorisé (écran Services de JARVIS).")
        val found = mutableListOf<Pair<String, String>>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null
        )?.use { c -> while (c.moveToNext()) found += (c.getString(0) ?: continue) to (c.getString(1) ?: continue) }
        val matches = found.map { it to similarity(name, it.first) }.filter { it.second >= 0.68 }.sortedByDescending { it.second }
            .map { it.first }.distinctBy { it.first + it.second.filter(Char::isDigit) }.take(6)
        if (matches.isEmpty()) fail("Aucun contact ne correspond à « $name ».")
        matches.joinToString("\n") { "${it.first} : ${it.second}" }
    }
}
