package com.redsnap.app.data

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File

/** Chemins de partage officiels, du plus proche d'un Snap natif au plus générique. */
enum class ShareRoute {
    /** Creative Kit Lite « Share to Preview » : la photo s'ouvre dans l'éditeur de Snaps. */
    SNAP_PREVIEW,

    /**
     * Sans Client ID : la photo est enregistrée dans la galerie puis Snapchat est ouvert.
     * L'utilisateur la choisit lui-même dans une Lens qui lit la galerie, et prend son Snap.
     */
    SNAP_CAMERA,

    /** Partage Android standard, adressé à Snapchat. Snapchat décide de la présentation. */
    SNAPCHAT_SHARE,

    /** Feuille de partage Android : l'utilisateur choisit l'application. */
    SHARE_SHEET,
}

/**
 * Construit les intents de partage. Uniquement des mécanismes publics : intents Android,
 * [FileProvider] et protocole Creative Kit Lite documenté par Snap
 * (https://github.com/Snapchat/creative-kit).
 */
class SnapchatSharer(private val context: Context) {

    fun isSnapchatInstalled(): Boolean = try {
        context.packageManager.getApplicationInfo(PACKAGE, 0).enabled
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** [clientId] n'est utilisé que par [ShareRoute.SNAP_PREVIEW]. */
    fun intent(route: ShareRoute, image: File, clientId: String): Intent {
        if (route == ShareRoute.SNAP_CAMERA) {
            return context.packageManager.getLaunchIntentForPackage(PACKAGE) ?: throw ActivityNotFoundException()
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", image)
        val send = Intent(Intent.ACTION_SEND)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Le ClipData est ce qui porte réellement l'autorisation de lecture du fichier.
        send.clipData = ClipData.newRawUri(null, uri)

        return when (route) {
            ShareRoute.SNAP_CAMERA -> error("Traité plus haut")

            ShareRoute.SNAP_PREVIEW -> {
                grantToSnapchat(uri)
                send.setPackage(PACKAGE)
                    .setDataAndType(PREVIEW_URI.toUri(), "image/*")
                    .putExtra("CLIENT_ID", clientId)
                    .putExtra("RESULT_INTENT", emptyResultIntent())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }

            ShareRoute.SNAPCHAT_SHARE -> {
                grantToSnapchat(uri)
                send.setPackage(PACKAGE).setType("image/jpeg").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            ShareRoute.SHARE_SHEET -> Intent.createChooser(send.setType("image/jpeg"), null)
        }
    }

    private fun grantToSnapchat(uri: Uri) =
        context.grantUriPermission(PACKAGE, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** Champ attendu par Creative Kit Lite pour identifier l'application émettrice. */
    private fun emptyResultIntent() = PendingIntent.getActivity(
        context,
        0,
        Intent(),
        PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val PACKAGE = "com.snapchat.android"
        const val PREVIEW_URI = "snapchat://creativekit/preview"
        const val STORE_URI = "market://details?id=$PACKAGE"
        const val STORE_WEB_URL = "https://play.google.com/store/apps/details?id=$PACKAGE"
        const val PORTAL_URL = "https://kit.snapchat.com/"
    }
}
