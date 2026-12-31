package com.redsnap.app.ui.screens

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.redsnap.app.R
import com.redsnap.app.data.ShareRoute
import com.redsnap.app.ui.components.IconAction
import com.redsnap.app.ui.components.PrimaryButton
import com.redsnap.app.ui.components.QuietButton
import com.redsnap.app.ui.components.viewfinder
import com.redsnap.app.ui.theme.RedSnapColors
import com.redsnap.app.viewmodel.ShareState
import com.redsnap.app.viewmodel.ShareStatus
import com.redsnap.app.viewmodel.ShareStep

/**
 * Conversion puis résultat. Les coins du viseur se rejoignent autour de la photo au rythme des
 * étapes réelles ; le cadre ne se ferme que si l'autre application s'est effectivement ouverte.
 */
@Composable
fun ShareScreen(
    share: ShareState,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onShareOtherwise: () -> Unit,
    onNewPhoto: () -> Unit,
    onSettings: () -> Unit,
) {
    val target = when (val status = share.status) {
        is ShareStatus.Running -> (status.step.ordinal + 1f) / (ShareStep.entries.size + 1f)
        ShareStatus.HandedOff -> 1f
        is ShareStatus.Failed -> 0f
    }
    val progress by animateFloatAsState(target, tween(600, easing = FastOutSlowInEasing), label = "progression")

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().padding(start = 8.dp, top = 6.dp)) {
            IconAction(R.drawable.ic_close, stringResource(R.string.close), onClose)
        }
        Box(Modifier.weight(1f).padding(horizontal = 40.dp, vertical = 20.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.viewfinder(RedSnapColors.Red, radius = 24.dp, stroke = 5.dp, outset = 10.dp) { progress }) {
                SnapPreview(share.image)
            }
        }
        AnimatedContent(
            share.status,
            Modifier.fillMaxWidth().heightIn(min = 340.dp),
            transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) },
            contentKey = { it::class },
            label = "état",
        ) { status ->
            Column(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (status) {
                    is ShareStatus.Running -> Steps(status.step, share.route)
                    ShareStatus.HandedOff -> HandedOff(share.route, onRetry, onNewPhoto, onSettings)
                    is ShareStatus.Failed -> {
                        Result(R.drawable.ic_alert, R.string.failed_title, status.message)
                        PrimaryButton(stringResource(R.string.retry), onRetry)
                        QuietButton(stringResource(R.string.share_otherwise), onShareOtherwise)
                    }
                }
            }
        }
    }
}

@Composable
private fun HandedOff(route: ShareRoute, onAgain: () -> Unit, onNewPhoto: () -> Unit, onSettings: () -> Unit) {
    if (route == ShareRoute.SHARE_SHEET) {
        Result(R.drawable.ic_circle_check, R.string.handed_sheet_title, R.string.handed_sheet_body)
        PrimaryButton(stringResource(R.string.handed_sheet_again), onAgain)
    } else if (route == ShareRoute.SNAP_CAMERA) {
        Result(R.drawable.ic_circle_check, R.string.handed_camera_title, R.string.handed_camera_body)
        PrimaryButton(stringResource(R.string.handed_again), onAgain)
    } else {
        Result(R.drawable.ic_circle_check, R.string.handed_title, R.string.handed_body)
        PrimaryButton(stringResource(R.string.handed_again), onAgain)
    }
    QuietButton(stringResource(R.string.handed_new), onNewPhoto)
    if (route == ShareRoute.SNAP_PREVIEW) {
        QuietButton(stringResource(R.string.handed_problem), onSettings, color = RedSnapColors.Muted)
    }
}

@Composable
private fun Result(icon: Int, @StringRes title: Int, @StringRes body: Int) {
    Icon(painterResource(icon), null, Modifier.size(30.dp), tint = RedSnapColors.Red)
    Text(
        stringResource(title),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.headlineSmall,
        textAlign = TextAlign.Center,
    )
    Text(
        stringResource(body),
        Modifier.padding(bottom = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = RedSnapColors.Muted,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Steps(current: ShareStep, route: ShareRoute) {
    // Un nouveau partage ne refait pas la conversion, mais les étapes restent toutes acquises.
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ShareStep.entries.forEach { step ->
            val done = step < current
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    when {
                        done -> Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = RedSnapColors.Red)
                        step == current -> CircularProgressIndicator(
                            Modifier.size(18.dp), color = RedSnapColors.White, strokeWidth = 2.5.dp,
                        )
                    }
                }
                Text(
                    stringResource(
                        if (step == ShareStep.OPENING && route == ShareRoute.SHARE_SHEET) R.string.step_opening_sheet else step.label,
                    ),
                    if (step == current) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (done || step == current) RedSnapColors.White else RedSnapColors.Muted.copy(alpha = 0.6f),
                )
            }
        }
    }
}
