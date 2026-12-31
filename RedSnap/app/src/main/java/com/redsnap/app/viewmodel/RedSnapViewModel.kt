package com.redsnap.app.viewmodel

import android.graphics.Bitmap
import android.net.Uri
import android.system.ErrnoException
import android.system.OsConstants
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redsnap.app.R
import com.redsnap.app.RedSnapApplication
import com.redsnap.app.data.Edit
import com.redsnap.app.data.GallerySaver
import com.redsnap.app.data.HandoffTarget
import com.redsnap.app.data.HistoryItem
import com.redsnap.app.data.HistoryStore
import com.redsnap.app.data.ImageProcessor
import com.redsnap.app.data.NormRect
import com.redsnap.app.data.PhotoImporter
import com.redsnap.app.data.ShareRoute
import com.redsnap.app.data.SnapFormat
import com.redsnap.app.data.SnapSettings
import com.redsnap.app.data.SnapchatSharer
import com.redsnap.app.utils.SnapGeometry
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RedSnapViewModel(
    private val saved: SavedStateHandle,
    private val processor: ImageProcessor,
    private val importer: PhotoImporter,
    private val historyStore: HistoryStore,
    private val settings: SnapSettings,
    private val sharer: SnapchatSharer,
    private val gallery: GallerySaver,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()

    private val requests = Channel<ShareRequest>(Channel.BUFFERED)
    val shareRequests = requests.receiveAsFlow()

    private var importJob: Job? = null
    private var shareJob: Job? = null

    /** Partage en attente d'un choix de l'utilisateur, repris par [chooseRoute]. */
    private var pendingShare: (ShareRoute) -> Unit = {}

    /** Suivi de l'ouverture de l'autre app : voir [onAppPaused], [onAppStopped], [onAppResumed]. */
    private var launchTimeout: Job? = null
    private var awaitingLaunch = false
    private var pausedByLaunch = false

    init {
        refreshSettings()
        refreshSnapchat()
        restoreSession()
        viewModelScope.launch { refreshHistory() }
        // L'aperçu suit la photo et les réglages ; un nouveau réglage annule le rendu précédent.
        viewModelScope.launch {
            _state.map { it.session to it.edit }.distinctUntilChanged().collectLatest { (session, edit) ->
                if (session == null) return@collectLatest
                val preview = attempt { processor.renderPreview(session.photo, edit) } ?: return@collectLatest
                _state.update { if (it.session === session) it.copy(preview = preview) else it }
            }
        }
    }

    // --- Navigation -------------------------------------------------------------------------

    fun open(screen: Screen) = _state.update { it.copy(screen = screen) }

    fun back() {
        when (_state.value.screen) {
            Screen.HOME -> Unit
            Screen.CROP -> open(Screen.PREPARE)
            Screen.SHARE -> closeShare()
            Screen.PREPARE -> closeSession()
            Screen.HISTORY, Screen.SETTINGS ->
                open(if (_state.value.session != null) Screen.PREPARE else Screen.HOME)
        }
    }

    fun showError(@StringRes message: Int) = _state.update { it.copy(error = message) }

    fun dismissError() = _state.update { it.copy(error = null) }

    // --- Photo ------------------------------------------------------------------------------

    fun importPhoto(uri: Uri) = openPhoto(Edit()) { importer.import(uri) }

    /** Reprend une photo de l'historique avec ses réglages. */
    fun editAgain(item: HistoryItem) = openPhoto(item.edit) { importer.import(item.source) }

    private fun openPhoto(edit: Edit, copy: () -> File) {
        importJob?.cancel()
        importJob = viewModelScope.launch {
            _state.update { it.copy(importing = true, error = null) }
            var failure = R.string.error_read
            val session = attempt(onError = { failure = it }) {
                val file = copy()
                try {
                    Session(file, processor.load(file))
                } catch (e: IOException) {
                    file.delete()
                    throw UnsupportedImageException(e)
                } catch (e: OutOfMemoryError) {
                    file.delete()
                    throw e
                }
            }
            if (session == null) {
                _state.update { it.copy(importing = false, error = failure) }
            } else {
                startSession(session, edit)
            }
        }
    }

    private suspend fun startSession(session: Session, edit: Edit) {
        saved[KEY_SOURCE] = session.file.name
        saveEdit(edit)
        _state.update {
            it.copy(screen = Screen.PREPARE, importing = false, session = session, edit = edit, preview = null, share = null)
        }
        withContext(io) { importer.clean(keep = session.file) }
    }

    private fun closeSession() {
        saved.remove<String>(KEY_SOURCE)
        _state.update { it.copy(screen = Screen.HOME, session = null, preview = null, share = null) }
        viewModelScope.launch(io) { importer.clean(keep = _state.value.session?.file) }
    }

    /** HyperOS ferme facilement les apps en arrière-plan : la photo en cours est alors rouverte. */
    private fun restoreSession() {
        val name = saved.get<String>(KEY_SOURCE)
        viewModelScope.launch {
            val session = name?.let(importer::find)?.let { file -> attempt { Session(file, processor.load(file)) } }
            if (session != null && _state.value.session == null && !_state.value.importing) {
                startSession(session, savedEdit())
            } else if (_state.value.session == null && !_state.value.importing) {
                withContext(io) { importer.clean(keep = null) }
            }
        }
    }

    fun setFormat(format: SnapFormat) = setEdit(_state.value.edit.copy(format = format))

    fun applyCrop(crop: NormRect, quarterTurns: Int) {
        val session = _state.value.session ?: return
        val photo = SnapGeometry.rotatedSize(session.photo.size, quarterTurns)
        val ratio = crop.width * photo.width / (crop.height * photo.height)
        val current = _state.value.edit.format
        // Un cadrage libre serait recoupé par le plein écran : on garde alors tout ce qui a été choisi.
        val format = if (current == SnapFormat.FILL && crop != NormRect.FULL && abs(ratio - SnapGeometry.SNAP_RATIO) > 0.01f) {
            SnapFormat.BLUR
        } else {
            current
        }
        setEdit(Edit(crop, quarterTurns, format))
        open(Screen.PREPARE)
    }

    private fun setEdit(edit: Edit) {
        saveEdit(edit)
        _state.update { it.copy(edit = edit) }
    }

    private fun saveEdit(edit: Edit) {
        saved[KEY_CROP] = edit.crop.run { floatArrayOf(left, top, right, bottom) }
        saved[KEY_TURNS] = edit.quarterTurns
        saved[KEY_FORMAT] = edit.format.name
    }

    private fun savedEdit(): Edit {
        val crop = saved.get<FloatArray>(KEY_CROP) ?: return Edit()
        return Edit(
            NormRect(crop[0], crop[1], crop[2], crop[3]),
            saved[KEY_TURNS] ?: 0,
            saved.get<String>(KEY_FORMAT)?.let(SnapFormat::valueOf) ?: SnapFormat.FILL,
        )
    }

    // --- Conversion et partage --------------------------------------------------------------

    /** Prépare la photo puis ouvre Snapchat (ou la feuille de partage si [route] le demande). */
    fun convert(route: ShareRoute? = null) {
        val session = _state.value.session ?: return
        if (shareJob?.isActive == true) return
        val chosen = route ?: snapchatRoute(::convert) ?: return
        val edit = _state.value.edit
        shareJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    screen = Screen.SHARE,
                    showSnapchatMissing = false,
                    share = ShareState(chosen, ShareStatus.Running(ShareStep.PREPARING), it.preview),
                )
            }
            val file = step(ShareStep.PREPARING) {
                session.file.takeIf(File::isFile) ?: throw IOException("Photo introuvable")
            } ?: return@launch
            val snap: Bitmap = step(ShareStep.OPTIMIZING) {
                processor.renderFinal(file, session.photo.size, edit)
            } ?: return@launch
            val item = step(ShareStep.SHARING) { historyStore.add(snap, file, edit) } ?: return@launch
            refreshHistory()
            requestLaunch(chosen, item)
        }
    }

    /** Partage à nouveau une image déjà préparée. */
    fun shareAgain(item: HistoryItem, route: ShareRoute? = null) {
        if (shareJob?.isActive == true) return
        val chosen = route ?: snapchatRoute { shareAgain(item, it) } ?: return
        shareJob = viewModelScope.launch {
            val image = attempt { processor.load(item.snap).working }
            if (image == null) {
                showError(R.string.error_read)
                return@launch
            }
            _state.update {
                it.copy(screen = Screen.SHARE, share = ShareState(chosen, ShareStatus.Running(ShareStep.OPENING), image))
            }
            requestLaunch(chosen, item)
        }
    }

    /** Après un échec ou un retour : relance sans tout recalculer si l'image est déjà prête. */
    fun retryShare(route: ShareRoute? = null) {
        val share = _state.value.share ?: return
        val chosen = route ?: share.route.takeIf { it != ShareRoute.SNAP_PREVIEW }
        if (share.item != null) shareAgain(share.item, chosen) else convert(chosen)
    }

    fun closeShare() {
        shareJob?.cancel()
        stopWatchingLaunch()
        _state.update {
            it.copy(screen = if (it.session != null) Screen.PREPARE else Screen.HISTORY, share = null)
        }
    }

    fun finishAndRestart() {
        closeShare()
        closeSession()
    }

    fun dismissSnapchatMissing() = _state.update { it.copy(showSnapchatMissing = false) }

    fun dismissSnapGuide() = _state.update { it.copy(showSnapGuide = false) }

    fun chooseRoute(route: ShareRoute) {
        dismissSnapchatMissing()
        dismissSnapGuide()
        pendingShare(route)
    }

    /** Renvoie null si l'utilisateur doit d'abord choisir ; [resume] reprend alors le partage. */
    private fun snapchatRoute(resume: (ShareRoute) -> Unit): ShareRoute? {
        refreshSnapchat()
        val current = _state.value
        pendingShare = resume
        return when {
            !current.snapchatInstalled -> {
                _state.update { it.copy(showSnapchatMissing = true) }
                null
            }
            current.snapModeEnabled -> ShareRoute.SNAP_PREVIEW
            else -> {
                _state.update { it.copy(showSnapGuide = true) }
                null
            }
        }
    }

    /** Exécute une étape. Elle reste affichée un court instant, pour être lisible. */
    private suspend fun <T> step(step: ShareStep, work: () -> T): T? {
        updateShare { it.copy(status = ShareStatus.Running(step)) }
        var failure = R.string.error_prepare
        val result = coroutineScope {
            val task = async { attempt(onError = { failure = it }, block = work) }
            delay(MIN_STEP_MS)
            task.await()
        }
        if (result == null) fail(failure)
        return result
    }

    private suspend fun requestLaunch(route: ShareRoute, item: HistoryItem) {
        updateShare { it.copy(item = item) }
        if (route == ShareRoute.SNAP_CAMERA) {
            step(ShareStep.SHARING) { gallery.save(item.snap, item.id) } ?: return
        }
        updateShare { it.copy(status = ShareStatus.Running(ShareStep.OPENING)) }
        delay(MIN_STEP_MS)
        awaitingLaunch = true
        pausedByLaunch = false
        requests.send(ShareRequest(route, item, _state.value.clientId))
        launchTimeout = viewModelScope.launch {
            delay(LAUNCH_TIMEOUT_MS)
            if (awaitingLaunch && !pausedByLaunch) launchFailed()
        }
    }

    /** Android a refusé l'ouverture (app désinstallée, version incompatible…). */
    fun onLaunchRejected() {
        if (awaitingLaunch) launchFailed()
    }

    fun onAppPaused() {
        if (awaitingLaunch) pausedByLaunch = true
    }

    /** RedSnap n'est plus visible : l'autre application s'est réellement ouverte. */
    fun onAppStopped() {
        if (!awaitingLaunch) return
        stopWatchingLaunch()
        val share = _state.value.share ?: return
        updateShare { it.copy(status = ShareStatus.HandedOff) }
        val item = share.item ?: return
        val target = when (share.route) {
            ShareRoute.SHARE_SHEET -> HandoffTarget.OTHER
            ShareRoute.SNAP_CAMERA -> HandoffTarget.GALLERY
            else -> HandoffTarget.SNAPCHAT
        }
        viewModelScope.launch {
            attempt { historyStore.markHandedOff(item.id, target) }
            refreshHistory()
        }
    }

    /** Retour sans avoir quitté l'écran : fenêtre d'autorisation HyperOS ou menu refermé. */
    fun onAppResumed() {
        refreshSnapchat()
        if (awaitingLaunch && pausedByLaunch) launchFailed()
    }

    private fun launchFailed() {
        stopWatchingLaunch()
        val sheet = _state.value.share?.route == ShareRoute.SHARE_SHEET
        fail(if (sheet) R.string.error_sheet_closed else R.string.error_open_snapchat)
    }

    private fun stopWatchingLaunch() {
        awaitingLaunch = false
        launchTimeout?.cancel()
    }

    private fun fail(@StringRes message: Int) = updateShare { it.copy(status = ShareStatus.Failed(message)) }

    private fun updateShare(change: (ShareState) -> ShareState) =
        _state.update { it.copy(share = it.share?.let(change)) }

    // --- Historique et réglages -------------------------------------------------------------

    fun deleteFromHistory(item: HistoryItem) = editHistory { historyStore.delete(item.id) }

    fun clearHistory() = editHistory(historyStore::clear)

    private fun editHistory(change: () -> Unit) {
        viewModelScope.launch {
            attempt(onError = ::showError, block = change)
            refreshHistory()
        }
    }

    private suspend fun refreshHistory() {
        val items = withContext(io) { historyStore.load() }
        _state.update { it.copy(history = items) }
    }

    /** Une valeur vide désactive le mode Snap direct. */
    fun saveClientId(value: String) {
        settings.clientId = value.trim()
        refreshSettings()
    }

    private fun refreshSettings() {
        val id = settings.clientId
        _state.update { it.copy(clientId = id, snapModeEnabled = SnapSettings.isValid(id)) }
    }

    private fun refreshSnapchat() = _state.update { it.copy(snapchatInstalled = sharer.isSnapchatInstalled()) }

    // --- Erreurs ----------------------------------------------------------------------------

    private class UnsupportedImageException(cause: Throwable) : IOException(cause)

    /** Exécute [block] hors du fil principal ; une erreur attendue devient un message compréhensible. */
    private suspend fun <T> attempt(onError: (Int) -> Unit = {}, block: () -> T): T? = withContext(io) {
        try {
            block()
        } catch (e: UnsupportedImageException) {
            onError(R.string.error_format)
            null
        } catch (e: IOException) {
            val full = generateSequence<Throwable>(e) { it.cause }
                .any { it is ErrnoException && it.errno == OsConstants.ENOSPC }
            onError(if (full) R.string.error_storage else R.string.error_read)
            null
        } catch (_: OutOfMemoryError) {
            onError(R.string.error_memory)
            null
        }
    }

    companion object {
        private const val KEY_SOURCE = "source"
        private const val KEY_CROP = "crop"
        private const val KEY_TURNS = "turns"
        private const val KEY_FORMAT = "format"
        private const val MIN_STEP_MS = 450L
        private const val LAUNCH_TIMEOUT_MS = 5_000L

        val Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as RedSnapApplication
                RedSnapViewModel(
                    createSavedStateHandle(), app.processor, app.importer, app.history, app.settings, app.sharer, app.gallery,
                )
            }
        }
    }
}
