package app.jarvis.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

private val cut = CutCornerShape(topStart = 12.dp, bottomEnd = 12.dp)
val ButtonShape = CutCornerShape(topStart = 8.dp, bottomEnd = 8.dp)

@Composable
fun HudIcon(@DrawableRes id: Int, label: String? = null, tint: Color = Hud.Cyan, size: Int = 22) =
    Icon(painterResource(id), label, Modifier.size(size.dp), tint)

@Composable
fun Panel(modifier: Modifier = Modifier, accent: Color = Hud.Line, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val m = modifier.fillMaxWidth()
    val body: @Composable () -> Unit = { Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp), content = content) }
    if (onClick != null) Surface(onClick, m, shape = cut, color = Hud.Panel, border = BorderStroke(1.dp, accent), content = body)
    else Surface(m, cut, Hud.Panel, border = BorderStroke(1.dp, accent), content = body)
}

/** Écran défilant avec son titre. */
@Composable
fun Screen(title: String, trailing: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f).semantics { heading() }, Hud.Ice, style = MaterialTheme.typography.headlineMedium)
                trailing()
            }
        }
        content()
    }
}

@Composable
fun SectionTitle(text: String) = Text(text, Modifier.padding(top = 12.dp).semantics { heading() }, Hud.Cyan, style = MaterialTheme.typography.titleMedium)

@Composable
fun Note(text: String, color: Color = Hud.Muted) = Text(text, color = color, style = MaterialTheme.typography.bodySmall)

@Composable
fun Primary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, modifier.heightIn(min = 48.dp), enabled, ButtonShape, ButtonDefaults.buttonColors(Hud.Cyan, Hud.Black, Hud.PanelHigh, Hud.Muted)) { Text(text) }

@Composable
fun Secondary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Hud.Cyan, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier.heightIn(min = 48.dp), enabled, ButtonShape, ButtonDefaults.outlinedButtonColors(contentColor = color, disabledContentColor = Hud.Muted),
        border = BorderStroke(1.dp, if (enabled) color.copy(alpha = 0.6f) else Hud.Line)) { Text(text) }

@Composable
fun IconAction(@DrawableRes id: Int, label: String, tint: Color = Hud.Muted, enabled: Boolean = true, onClick: () -> Unit) =
    IconButton(onClick, enabled = enabled) { HudIcon(id, label, if (enabled) tint else Hud.Line) }

@Composable
fun Toggle(title: String, detail: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Switch, onValueChange = onChange).heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) Hud.Ice else Hud.Muted, style = MaterialTheme.typography.bodyLarge)
            detail?.let { Note(it) }
        }
        Switch(checked, null, enabled = enabled, colors = SwitchDefaults.colors(checkedThumbColor = Hud.Black, checkedTrackColor = Hud.Cyan, uncheckedThumbColor = Hud.Muted, uncheckedTrackColor = Hud.PanelHigh, uncheckedBorderColor = Hud.Line))
    }
}

@Composable
fun Field(value: String, label: String, modifier: Modifier = Modifier, secret: Boolean = false, number: Boolean = false, single: Boolean = true, help: String? = null, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = single, maxLines = if (single) 1 else 6,
        supportingText = help?.let { { Text(it) } }, textStyle = MaterialTheme.typography.bodyLarge, shape = ButtonShape,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = !secret, keyboardType = if (secret) KeyboardType.Password else if (number) KeyboardType.Number else KeyboardType.Text))

@Composable
fun Choice(text: String, selected: Boolean, onClick: () -> Unit) = FilterChip(selected, onClick, { Text(text) }, shape = ButtonShape,
    colors = FilterChipDefaults.filterChipColors(containerColor = Hud.Panel, labelColor = Hud.Muted, selectedContainerColor = Hud.Cyan.copy(alpha = 0.16f), selectedLabelColor = Hud.Cyan))

@Composable
fun LinkRow(@DrawableRes icon: Int, title: String, detail: String? = null, tint: Color = Hud.Cyan, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        HudIcon(icon, tint = tint)
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.bodyLarge); detail?.let { Note(it) } }
        HudIcon(app.jarvis.R.drawable.ic_chevron_right, tint = Hud.Muted)
    }
}

@Composable
fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, containerColor = Hud.PanelHigh, shape = cut,
    title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton({ onConfirm(); onDismiss() }) { Text(action, color = Hud.Red) } },
    dismissButton = { TextButton(onDismiss) { Text("Garder") } },
)
