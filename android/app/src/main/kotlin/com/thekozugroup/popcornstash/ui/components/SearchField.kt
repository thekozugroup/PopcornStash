package com.thekozugroup.popcornstash.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thekozugroup.popcornstash.ui.icons.LucideIcon
import com.thekozugroup.popcornstash.ui.icons.PopcornIcons
import com.thekozugroup.popcornstash.ui.theme.Popcorn

/** A 44dp fill in a 48dp target. Keep the hint independent of the single-line editor. */
@Composable
internal fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = Popcorn.colors
    val shape = Popcorn.shapes.control
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        textStyle = Popcorn.type.body.copy(color = if (enabled) colors.text else colors.textMuted),
        cursorBrush = SolidColor(colors.text),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .semantics { if (value.isNotEmpty()) contentDescription = label },
        decorationBox = { editor ->
            Box(Modifier.fillMaxWidth().heightIn(min = Popcorn.spacing.minTouch), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.matchParentSize().padding(vertical = 2.dp)
                        .background(colors.subtle, shape)
                        .then(if (enabled && focused) Modifier.border(2.dp, colors.focus, shape) else Modifier),
                )
                Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    LucideIcon(PopcornIcons.Search, contentDescription = null, tint = colors.textMuted, size = 17.dp)
                    Box(Modifier.weight(1f).padding(start = 10.dp, end = if (value.isEmpty()) 14.dp else 0.dp)
                        .padding(vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text(label, style = Popcorn.type.body, color = colors.textMuted,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        editor()
                    }
                    if (value.isNotEmpty()) {
                        IconButton(onClick = { onValueChange("") }, enabled = enabled) {
                            LucideIcon(PopcornIcons.Close, contentDescription = "Clear search", size = 17.dp)
                        }
                    }
                }
            }
        },
    )
}
