package com.redsnap.app.viewmodel

import android.graphics.Bitmap
import androidx.annotation.StringRes
import com.redsnap.app.R
import com.redsnap.app.data.Edit
import com.redsnap.app.data.HistoryItem
import com.redsnap.app.data.LoadedPhoto
import com.redsnap.app.data.ShareRoute
import java.io.File

enum class Screen { HOME, PREPARE, CROP, SHARE, HISTORY, SETTINGS }

/** Photo en cours de préparation. */
class Session(val file: File, val photo: LoadedPhoto)

/** Étapes réelles de la conversion : chacune correspond à un traitement effectif. */
enum class ShareStep(@param:StringRes val label: Int) {
    PREPARING(R.string.step_preparing),
    OPTIMIZING(R.string.step_optimizing),
    SHARING(R.string.step_sharing),
    OPENING(R.string.step_opening),
}

sealed interface ShareStatus {
    data class Running(val step: ShareStep) : ShareStatus

    /** L'autre application est bien passée au premier plan. */
    data object HandedOff : ShareStatus

    data class Failed(@param:StringRes val message: Int) : ShareStatus
}

data class ShareState(
    val route: ShareRoute,
    val status: ShareStatus,
    val image: Bitmap?,
    val item: HistoryItem? = null,
)

/** Demande d'ouverture adressée à l'activité, seule à pouvoir lancer une autre app. */
data class ShareRequest(val route: ShareRoute, val item: HistoryItem, val clientId: String)

data class UiState(
    val screen: Screen = Screen.HOME,
    val importing: Boolean = false,
    val session: Session? = null,
    val edit: Edit = Edit(),
    val preview: Bitmap? = null,
    val share: ShareState? = null,
    val history: List<HistoryItem> = emptyList(),
    val snapchatInstalled: Boolean = false,
    val clientId: String = "",
    val snapModeEnabled: Boolean = false,
    val showSnapGuide: Boolean = false,
    val showSnapchatMissing: Boolean = false,
    @param:StringRes val error: Int? = null,
)
