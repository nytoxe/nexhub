package com.redsnap.app.ui.screens

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.redsnap.app.R
import com.redsnap.app.data.HandoffTarget
import com.redsnap.app.data.HistoryItem
import com.redsnap.app.ui.components.IconAction
import com.redsnap.app.ui.components.MessageDialog
import com.redsnap.app.ui.components.QuietButton
import com.redsnap.app.ui.components.ScreenHeader
import com.redsnap.app.ui.components.SnapThumbnail
import com.redsnap.app.ui.theme.RedSnapColors

@Composable
fun HistoryScreen(
    items: List<HistoryItem>,
    onBack: () -> Unit,
    onShare: (HistoryItem) -> Unit,
    onEdit: (HistoryItem) -> Unit,
    onDelete: (HistoryItem) -> Unit,
    onClear: () -> Unit,
) {
    var confirmClear by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(stringResource(R.string.history_title), onBack) {
            if (items.isNotEmpty()) {
                QuietButton(stringResource(R.string.history_clear), { confirmClear = true }, color = RedSnapColors.Muted)
            }
        }
        if (items.isEmpty()) {
            EmptyHistory(Modifier.weight(1f))
        } else {
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items, key = { it.id }) { item ->
                    HistoryRow(item, { onShare(item) }, { onEdit(item) }, { onDelete(item) }, Modifier.animateItem())
                }
            }
        }
    }

    if (confirmClear) {
        MessageDialog(
            title = stringResource(R.string.history_clear_title),
            body = stringResource(R.string.history_clear_body),
            confirm = stringResource(R.string.history_clear),
            onConfirm = { confirmClear = false; onClear() },
            onDismiss = { confirmClear = false },
            dismiss = stringResource(R.string.cancel),
        )
    }
}

@Composable
private fun HistoryRow(
    item: HistoryItem, onShare: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(RedSnapColors.Surface)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SnapThumbnail(item.thumbnail, null, Modifier.height(120.dp).clip(RoundedCornerShape(14.dp)))
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            val date = remember(item.createdAt) {
                DateUtils.getRelativeTimeSpanString(
                    item.createdAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS,
                ).toString().replaceFirstChar(Char::uppercase)
            }
            Text(date, style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(
                    when (item.handoff) {
                        HandoffTarget.SNAPCHAT -> R.string.history_status_snapchat
                        HandoffTarget.GALLERY -> R.string.history_status_gallery
                        HandoffTarget.OTHER -> R.string.history_status_other
                        null -> R.string.history_status_none
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = RedSnapColors.Muted,
            )
            // Décalage : aligne le dessin de l'icône, et non sa zone tactile, sur le texte.
            Row(Modifier.padding(top = 8.dp).offset(x = (-12).dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconAction(R.drawable.ic_share, stringResource(R.string.history_share), onShare)
                IconAction(R.drawable.ic_pencil, stringResource(R.string.history_edit), onEdit)
                IconAction(R.drawable.ic_trash, stringResource(R.string.history_delete), onDelete)
            }
        }
    }
}

@Composable
private fun EmptyHistory(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(painterResource(R.drawable.ic_history), null, Modifier.size(36.dp), tint = RedSnapColors.Red)
            Text(stringResource(R.string.history_empty_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.history_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = RedSnapColors.Muted,
                textAlign = TextAlign.Center,
            )
        }
    }
}
