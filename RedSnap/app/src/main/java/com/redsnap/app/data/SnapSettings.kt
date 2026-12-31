package com.redsnap.app.data

import android.content.Context
import androidx.core.content.edit
import com.redsnap.app.BuildConfig

/** Client ID Snap Kit, saisi dans l'app ou défini à la compilation. Ce n'est pas un secret. */
class SnapSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var clientId: String
        get() = prefs.getString(KEY, null) ?: BuildConfig.SNAP_CLIENT_ID
        set(value) = prefs.edit { putString(KEY, value) }

    companion object {
        private const val KEY = "snap_client_id"
        private val FORMAT = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")

        fun isValid(clientId: String) = FORMAT.matches(clientId)
    }
}
