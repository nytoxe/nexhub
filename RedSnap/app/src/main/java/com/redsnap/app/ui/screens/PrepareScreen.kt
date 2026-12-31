package com.redsnap.app.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.redsnap.app.R
import com.redsnap.app.data.SnapFormat
import com.redsnap.app.ui.components.IconAction
import com.redsnap.app.ui.components.PrimaryButton
import com.redsnap.app.ui.components.QuietButton
import com.redsnap.app.ui.components.ScreenHeader
import com.redsnap.app.ui.components.Segments
import com.redsnap.app.ui.components.ToolButton
import com.redsnap.app.ui.theme.RedSnapColors
import com.redsnap.app.utils.SnapGeometry
import com.redsnap.app.viewmodel.UiState

@Composable
fun PrepareScreen(
    state: UiState,
    onBack: () -> Unit,
    onChange: () -> Unit,
    onCrop: () -> Unit,
    onFormat: (SnapFormat) -> Unit,
    onConvert: () -> Unit,
    onSettings: () -> Unit,
) {
    var fullscreen by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(stringResource(R.string.prepare_title), onBack)
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
            SnapPreview(
                state.preview,
                Modifier.clickable(
                    enabled = state.preview != null,
                    onClickLabel = stringResource(R.string.prepare_preview),
                    role = Role.Button,
                ) { fullscreen = true },
            )
        }
        Column(
            Modifier.padding(horizontal = 20.dp).padding(top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Segments(
                listOf(
                    SnapFormat.FILL to stringResource(R.string.format_fill),
                    SnapFormat.BLUR to stringResource(R.string.format_blur),
                    SnapFormat.BLACK to stringResource(R.string.format_black),
                ),
                state.edit.format,
                onFormat,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToolButton(R.drawable.ic_images, stringResource(R.string.prepare_change), onChange, Modifier.weight(1f))
                ToolButton(R.drawable.ic_crop, stringResource(R.string.prepare_crop), onCrop, Modifier.weight(1f))
                ToolButton(R.drawable.ic_eye, stringResource(R.string.prepare_preview), { fullscreen = true }, Modifier.weight(1f))
            }
            PrimaryButton(
                stringResource(R.string.prepare_convert),
                onConvert,
                enabled = state.preview != null && !state.importing,
            )
        }
        QuietButton(
            stringResource(if (state.snapModeEnabled) R.string.mode_direct else R.string.mode_standard),
            onSettings,
            Modifier.align(Alignment.CenterHorizontally),
            color = RedSnapColors.Muted,
        )
    }

    if (fullscreen) state.preview?.let { FullscreenPreview(it) { fullscreen = false } }
}

/** La photo dans son cadre 9:16, exactement comme elle sera partagée. */
@Composable
fun SnapPreview(bitmap: Bitmap?, modifier: Modifier = Modifier) {
    Box(
        Modifier
            .aspectRatio(SnapGeometry.SNAP_RATIO)
            .clip(RoundedCornerShape(24.dp))
            .background(RedSnapColors.Surface)
            .then(modifier),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(bitmap, label = "aperçu") { current ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (current == null) {
                    CircularProgressIndicator(color = RedSnapColors.Red)
                } else {
                    Image(
                        remember(current) { current.asImageBitmap() },
                        stringResource(R.string.prepare_photo),
                        Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
        }
    }
}

@Composable
private fun FullscreenPreview(bitmap: Bitmap, onClose: () -> Unit) {
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(RedSnapColors.Black), contentAlignment = Alignment.Center) {
            Image(
                remember(bitmap) { bitmap.asImageBitmap() },
                stringResource(R.string.prepare_photo),
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
            IconAction(
                R.drawable.ic_close,
                stringResource(R.string.close),
                onClose,
                Modifier
                    .align(Alignment.TopStart)
                    .safeDrawingPadding()
                    .padding(12.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(RedSnapColors.Black.copy(alpha = 0.6f)),
            )
        }
    }
}
