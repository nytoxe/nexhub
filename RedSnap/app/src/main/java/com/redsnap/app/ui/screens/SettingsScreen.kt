package com.redsnap.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.redsnap.app.BuildConfig
import com.redsnap.app.R
import com.redsnap.app.data.SnapSettings
import com.redsnap.app.ui.components.PrimaryButton
import com.redsnap.app.ui.components.QuietButton
import com.redsnap.app.ui.components.ScreenHeader
import com.redsnap.app.ui.theme.RedSnapColors

@Composable
fun SettingsScreen(
    clientId: String,
    snapModeEnabled: Boolean,
    onBack: () -> Unit,
    onSave: (String) -> Unit,
    onOpenPortal: () -> Unit,
) {
    Column(Modifier.fillMaxSize().imePadding()) {
        ScreenHeader(stringResource(R.string.settings_title), onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            CurrentMode(snapModeEnabled)
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (!snapModeEnabled) {
                    Text(stringResource(R.string.settings_how), style = MaterialTheme.typography.titleLarge)
                    listOf(
                        stringResource(R.string.settings_step_1),
                        stringResource(R.string.settings_step_2, BuildConfig.APPLICATION_ID),
                        stringResource(R.string.settings_step_3),
                        stringResource(R.string.settings_step_4),
                    ).forEachIndexed { index, text -> NumberedStep(index + 1, text) }
                    PortalLink(onOpenPortal)
                }
                ClientIdField(clientId, onSave)
                if (snapModeEnabled) {
                    QuietButton(stringResource(R.string.settings_disable), { onSave("") }, color = RedSnapColors.Muted)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_limit_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.settings_limit_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = RedSnapColors.Muted,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(R.drawable.ic_lock), null, Modifier.size(20.dp), tint = RedSnapColors.Muted)
                Text(
                    stringResource(R.string.settings_privacy),
                    style = MaterialTheme.typography.bodySmall,
                    color = RedSnapColors.Muted,
                )
            }
        }
    }
}

@Composable
private fun CurrentMode(enabled: Boolean) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(if (enabled) RedSnapColors.Red else RedSnapColors.Surface)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(if (enabled) R.string.settings_on else R.string.settings_off),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            stringResource(if (enabled) R.string.settings_on_body else R.string.settings_off_body),
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) RedSnapColors.White else RedSnapColors.Muted,
        )
    }
}

@Composable
private fun NumberedStep(number: Int, text: String) {
    Row {
        Text(
            number.toString(),
            Modifier.width(28.dp),
            style = MaterialTheme.typography.titleMedium,
            color = RedSnapColors.Red,
        )
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PortalLink(onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(RedSnapColors.Surface)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.settings_portal), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Icon(painterResource(R.drawable.ic_external), null, Modifier.size(20.dp), tint = RedSnapColors.Muted)
    }
}

@Composable
private fun ClientIdField(clientId: String, onSave: (String) -> Unit) {
    val focus = LocalFocusManager.current
    var text by rememberSaveable(clientId) { mutableStateOf(clientId) }
    val value = text.trim()
    val valid = SnapSettings.isValid(value)
    val save = { onSave(value); focus.clearFocus() }

    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.settings_client_id)) },
        textStyle = MaterialTheme.typography.bodyMedium,
        isError = value.isNotEmpty() && !valid,
        supportingText = if (value.isNotEmpty() && !valid) {
            { Text(stringResource(R.string.settings_client_id_invalid)) }
        } else {
            null
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { if (valid) save() }),
        shape = RoundedCornerShape(18.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = RedSnapColors.White, focusedLabelColor = RedSnapColors.White),
    )
    if (value != clientId) PrimaryButton(stringResource(R.string.settings_save), save, enabled = valid)
}
