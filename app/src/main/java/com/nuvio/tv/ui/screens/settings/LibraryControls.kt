@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.screens.account.InputField
import com.nuvio.tv.ui.theme.LocalTouchSettings
import com.nuvio.tv.ui.theme.NuvioTheme

/** The same library items and actions are used for both touch and D-pad input. */
@Composable
internal fun LibraryCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    if (LocalTouchSettings.current) {
        CompositionLocalProvider(androidx.tv.material3.LocalContentColor provides NuvioTheme.colors.TextPrimary) {
            Column(modifier.clip(RoundedCornerShape(12.dp)).background(NuvioTheme.colors.BackgroundCard)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick), content = content)
        }
    } else {
        androidx.tv.material3.Card(onClick = onClick, modifier = modifier, onLongClick = onLongClick, content = content)
    }
}

@Composable
internal fun LibraryInput(
    value: String, onValueChange: (String) -> Unit, placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text, isPassword: Boolean = false,
    imeAction: ImeAction = ImeAction.Done, onImeAction: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (LocalTouchSettings.current) {
        OutlinedTextField(
            value = value, onValueChange = onValueChange, singleLine = true,
            label = { androidx.compose.material3.Text(placeholder) },
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            keyboardActions = KeyboardActions(onDone = { onImeAction(); defaultKeyboardAction(ImeAction.Done) }),
            visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = modifier.fillMaxWidth()
        )
    } else {
        InputField(value, onValueChange, placeholder, keyboardType, isPassword, imeAction, onImeAction, modifier)
    }
}

@Composable
internal fun LibraryChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    if (LocalTouchSettings.current) {
        androidx.compose.material3.FilterChip(selected, onClick, label = { androidx.compose.material3.Text(label) })
    } else SettingsChoiceChip(label, selected, onClick)
}
