package com.redsnap.app.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.GetContent
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.redsnap.app.R
import com.redsnap.app.data.ShareRoute
import com.redsnap.app.ui.components.MessageDialog
import com.redsnap.app.ui.screens.CropScreen
import com.redsnap.app.ui.screens.HistoryScreen
import com.redsnap.app.ui.screens.HomeScreen
import com.redsnap.app.ui.screens.PrepareScreen
import com.redsnap.app.ui.screens.SettingsScreen
import com.redsnap.app.ui.screens.ShareScreen
import com.redsnap.app.ui.theme.RedSnapColors
import com.redsnap.app.viewmodel.RedSnapViewModel
import com.redsnap.app.viewmodel.Screen
import com.redsnap.app.viewmodel.UiState

/** Racine de l'interface : relie les écrans au [RedSnapViewModel]. */
@Composable
fun RedSnapApp(viewModel: RedSnapViewModel, onInstallSnapchat: () -> Unit, onOpenPortal: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // Sélecteur de photos Android : aucune permission, seule la photo choisie est accessible.
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { it?.let(viewModel::importPhoto) }
    // Autre voie, qui permet de passer par la Galerie Xiaomi ou un gestionnaire de fichiers.
    val gallery = rememberLauncherForActivityResult(GetContent()) { it?.let(viewModel::importPhoto) }

    fun openGallery() = try {
        gallery.launch("image/*")
    } catch (_: ActivityNotFoundException) {
        viewModel.showError(R.string.error_gallery)
    }

    fun pickPhoto() = try {
        picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
    } catch (_: ActivityNotFoundException) {
        openGallery()
    }

    BackHandler(enabled = state.screen != Screen.HOME, onBack = viewModel::back)

    CompositionLocalProvider(LocalContentColor provides RedSnapColors.White) {
        Box(Modifier.fillMaxSize().background(RedSnapColors.Black).safeDrawingPadding()) {
            AnimatedContent(
                state.screen,
                transitionSpec = {
                    (fadeIn(tween(260)) + scaleIn(tween(260), initialScale = 0.97f)) togetherWith fadeOut(tween(140))
                },
                label = "écran",
            ) { screen ->
                ScreenContent(screen, state, viewModel, ::pickPhoto, ::openGallery, onOpenPortal)
            }
        }
        Dialogs(state, viewModel, onInstallSnapchat)
    }
}

@Composable
private fun ScreenContent(
    screen: Screen,
    state: UiState,
    viewModel: RedSnapViewModel,
    onPick: () -> Unit,
    onOtherGallery: () -> Unit,
    onOpenPortal: () -> Unit,
) {
    when (screen) {
        Screen.HOME -> HomeScreen(
            state,
            onImport = onPick,
            onOtherGallery = onOtherGallery,
            onHistory = { viewModel.open(Screen.HISTORY) },
            onSettings = { viewModel.open(Screen.SETTINGS) },
            onRecent = viewModel::editAgain,
        )

        Screen.PREPARE -> PrepareScreen(
            state,
            onBack = viewModel::back,
            onChange = onPick,
            onCrop = { viewModel.open(Screen.CROP) },
            onFormat = viewModel::setFormat,
            onConvert = { viewModel.convert() },
            onSettings = { viewModel.open(Screen.SETTINGS) },
        )

        Screen.CROP -> {
            // Conservés pendant l'animation de sortie, même si l'état a déjà changé.
            val session = remember { state.session }
            val edit = remember { state.edit }
            if (session != null) CropScreen(session, edit, viewModel::back, viewModel::applyCrop)
        }

        Screen.SHARE -> {
            val last = remember { arrayOf(state.share) }
            state.share?.let { last[0] = it }
            last[0]?.let { share ->
                ShareScreen(
                    share,
                    onClose = viewModel::closeShare,
                    onRetry = { viewModel.retryShare() },
                    onShareOtherwise = { viewModel.retryShare(ShareRoute.SHARE_SHEET) },
                    onNewPhoto = viewModel::finishAndRestart,
                    onSettings = { viewModel.closeShare(); viewModel.open(Screen.SETTINGS) },
                )
            }
        }

        Screen.HISTORY -> HistoryScreen(
            state.history,
            onBack = viewModel::back,
            onShare = { viewModel.shareAgain(it) },
            onEdit = viewModel::editAgain,
            onDelete = viewModel::deleteFromHistory,
            onClear = viewModel::clearHistory,
        )

        Screen.SETTINGS -> SettingsScreen(
            state.clientId, state.snapModeEnabled, viewModel::back, viewModel::saveClientId, onOpenPortal,
        )
    }
}

@Composable
private fun Dialogs(state: UiState, viewModel: RedSnapViewModel, onInstallSnapchat: () -> Unit) {
    if (state.showSnapchatMissing) {
        MessageDialog(
            title = stringResource(R.string.missing_title),
            body = stringResource(R.string.missing_body),
            confirm = stringResource(R.string.missing_install),
            onConfirm = { viewModel.dismissSnapchatMissing(); onInstallSnapchat() },
            onDismiss = viewModel::dismissSnapchatMissing,
            dismiss = stringResource(R.string.share_otherwise),
            onDismissButton = { viewModel.chooseRoute(ShareRoute.SHARE_SHEET) },
        )
    }
    if (state.showSnapGuide) {
        MessageDialog(
            title = stringResource(R.string.guide_title),
            body = stringResource(R.string.guide_body),
            confirm = stringResource(R.string.guide_confirm),
            onConfirm = { viewModel.chooseRoute(ShareRoute.SNAP_CAMERA) },
            onDismiss = viewModel::dismissSnapGuide,
            dismiss = stringResource(R.string.guide_chat),
            onDismissButton = { viewModel.chooseRoute(ShareRoute.SNAPCHAT_SHARE) },
        )
    }
    state.error?.let { message ->
        MessageDialog(
            title = stringResource(R.string.error_title),
            body = stringResource(message),
            confirm = stringResource(R.string.ok),
            onConfirm = viewModel::dismissError,
            onDismiss = viewModel::dismissError,
        )
    }
}
