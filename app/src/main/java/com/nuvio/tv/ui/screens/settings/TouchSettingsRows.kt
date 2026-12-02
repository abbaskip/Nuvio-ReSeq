package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun TouchSettingsActionRow(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector,
    section: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val surface = if (section) {
        Modifier.clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerHigh)
    } else {
        Modifier
    }
    TouchSettingsRow(
        title = title,
        subtitle = subtitle,
        value = value,
        modifier = modifier.then(surface).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        enabled = enabled,
        section = section,
        leadingIcon = leadingIcon
    ) {
        Icon(trailingIcon, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun TouchSettingsToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
    enabled: Boolean = true
) {
    TouchSettingsRow(
        title = title,
        subtitle = subtitle,
        value = null,
        modifier = modifier
            .onFocusChanged { if (it.isFocused) onFocused() }
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = { onToggle() }),
        enabled = enabled
    ) {
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun TouchSettingsChoiceRow(
    title: String,
    subtitle: String?,
    value: String?,
    selected: Boolean,
    onClick: () -> Unit
) {
    TouchSettingsRow(
        title = title,
        subtitle = subtitle,
        value = value,
        modifier = Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick),
        enabled = true
    ) {
        RadioButton(selected = selected, onClick = null)
    }
}

@Composable
private fun TouchSettingsRow(
    title: String,
    subtitle: String?,
    value: String?,
    modifier: Modifier,
    enabled: Boolean,
    section: Boolean = false,
    leadingIcon: ImageVector? = null,
    trailing: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val alpha = if (enabled) 1f else 0.45f
    Column {
        Row(
            modifier = modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            leadingIcon?.let { Icon(it, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (section) FontWeight.SemiBold else FontWeight.Medium,
                    color = colors.onSurface.copy(alpha = alpha)
                )
                if (!value.isNullOrBlank()) {
                    Text(value, style = MaterialTheme.typography.bodyMedium, color = colors.primary.copy(alpha = alpha))
                }
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant.copy(alpha = alpha))
                }
            }
            trailing()
        }
        if (!section) {
            HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = colors.outlineVariant.copy(alpha = 0.5f))
        }
    }
}
