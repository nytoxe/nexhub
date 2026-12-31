package com.redsnap.app.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.redsnap.app.R
import com.redsnap.app.data.HistoryItem
import com.redsnap.app.ui.components.IconAction
import com.redsnap.app.ui.components.PrimaryButton
import com.redsnap.app.ui.components.QuietButton
import com.redsnap.app.ui.components.SnapThumbnail
import com.redsnap.app.ui.components.viewfinder
import com.redsnap.app.ui.theme.RedSnapColors
import com.redsnap.app.ui.theme.WordmarkFont
import com.redsnap.app.viewmodel.UiState

@Composable
fun HomeScreen(
    state: UiState,
    onImport: () -> Unit,
    onOtherGallery: () -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
    onRecent: (HistoryItem) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Header(onHistory, onSettings)
        ImportZone(state.importing, onImport, Modifier.weight(1f).padding(vertical = 20.dp))
        if (state.history.isNotEmpty()) {
            RecentPhotos(state.history, onHistory, onRecent)
            Spacer(Modifier.height(16.dp))
        }
        PrimaryButton(
            stringResource(if (state.importing) R.string.home_importing else R.string.home_import),
            onImport,
            busy = state.importing,
        )
        QuietButton(
            stringResource(R.string.home_other_gallery),
            onOtherGallery,
            Modifier.align(Alignment.CenterHorizontally),
        )
        SnapchatStatus(state.snapchatInstalled, Modifier.align(Alignment.CenterHorizontally).padding(bottom = 14.dp))
    }
}

@Composable
private fun Header(onHistory: () -> Unit, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_logo), null, Modifier.size(40.dp), tint = Color.Unspecified)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                stringResource(R.string.wordmark),
                fontFamily = WordmarkFont,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 21.sp,
                lineHeight = 26.sp,
                color = RedSnapColors.White,
            )
            Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodySmall, color = RedSnapColors.Muted)
        }
        IconAction(R.drawable.ic_history, stringResource(R.string.history_title), onHistory)
        IconAction(R.drawable.ic_settings, stringResource(R.string.settings_title), onSettings)
    }
}

/** Grande zone d'importation, cadrée comme dans un viseur. */
@Composable
private fun ImportZone(importing: Boolean, onImport: () -> Unit, modifier: Modifier = Modifier) {
    val breathing by rememberInfiniteTransition(label = "viseur").animateFloat(
        initialValue = 0f,
        targetValue = 0.12f,
        animationSpec = infiniteRepeatable(tween(2_400), RepeatMode.Reverse),
        label = "viseur",
    )
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(36.dp))
            .background(RedSnapColors.Surface)
            .clickable(enabled = !importing, role = Role.Button, onClick = onImport)
            .padding(28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize().viewfinder(RedSnapColors.White, radius = 26.dp, stroke = 4.dp, arm = 16.dp) { breathing },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier.size(88.dp).clip(RoundedCornerShape(28.dp)).background(RedSnapColors.Red),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_image), null, Modifier.size(40.dp), tint = RedSnapColors.White)
                }
                Text(
                    stringResource(R.string.home_hint),
                    Modifier.widthIn(max = 220.dp).padding(top = 16.dp),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Text(stringResource(R.string.home_formats), style = MaterialTheme.typography.bodySmall, color = RedSnapColors.Muted)
            }
        }
    }
}

@Composable
private fun RecentPhotos(items: List<HistoryItem>, onHistory: () -> Unit, onRecent: (HistoryItem) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.home_recent), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        QuietButton(stringResource(R.string.home_see_all), onHistory, color = RedSnapColors.Muted)
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(items, key = { it.id }) { item ->
            SnapThumbnail(
                item.thumbnail,
                stringResource(R.string.history_edit),
                Modifier
                    .height(104.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button) { onRecent(item) },
            )
        }
    }
}

@Composable
private fun SnapchatStatus(installed: Boolean, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painterResource(if (installed) R.drawable.ic_check else R.drawable.ic_alert),
            null,
            Modifier.size(16.dp),
            tint = if (installed) RedSnapColors.White else RedSnapColors.Red,
        )
        Text(
            stringResource(if (installed) R.string.snapchat_found else R.string.snapchat_absent),
            style = MaterialTheme.typography.bodySmall,
            color = RedSnapColors.Muted,
        )
    }
}
