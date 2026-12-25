package com.thekozugroup.popcornstash.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thekozugroup.popcornstash.data.api.Library
import com.thekozugroup.popcornstash.ui.icons.LibraryIcons
import com.thekozugroup.popcornstash.ui.icons.LucideIcon
import com.thekozugroup.popcornstash.ui.icons.PopcornIcons
import com.thekozugroup.popcornstash.ui.theme.Popcorn

// Observe the menu anchor's focus without adding another focusable or clickable target.
@Composable
internal fun Modifier.libraryPickerSurface(expanded: Boolean, error: Boolean = false): Modifier {
    var focused by remember { mutableStateOf(false) }
    val shape = Popcorn.shapes.control
    val colors = Popcorn.colors
    val ring = when {
        error -> colors.error
        expanded || focused -> colors.focus
        else -> null
    }
    return this
        .onFocusChanged { focused = it.hasFocus }
        .clip(shape)
        .background(colors.subtle)
        .then(if (ring != null) Modifier.border(2.dp, ring, shape) else Modifier)
}

/** Uses the same field treatment and 48dp targets as the Inbox library picker. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadDestinationPicker(libraries: List<Library>, selected: String?, onChoose: (String?) -> Unit, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    val library = libraries.find { it.id == selected }
    val name = if (selected == null) "Sorted automatically" else library?.name ?: "Choose another library"
    val colors = Popcorn.colors
    Column(verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.xs)) {
        Text("Where it goes", style = Popcorn.type.action, color = colors.text)
        ExposedDropdownMenuBox(expanded = open && enabled, onExpandedChange = { if (enabled) open = it }) {
            Row(
                Modifier.libraryPickerSurface(open && enabled)
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = enabled)
                    .fillMaxWidth().heightIn(min = 48.dp)
                    .padding(horizontal = Popcorn.spacing.m, vertical = Popcorn.spacing.xs)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "Where it goes"
                        stateDescription = name
                        role = Role.DropdownList
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Popcorn.spacing.xs),
            ) {
                if (library != null) LucideIcon(LibraryIcons.glyph(library.icon), contentDescription = null, tint = colors.textMuted, size = 18.dp)
                Text(name, style = Popcorn.type.item, color = if (enabled) colors.text else colors.textMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                LucideIcon(PopcornIcons.Expand, contentDescription = null, tint = colors.textMuted,
                    size = 16.dp, modifier = Modifier.rotate(if (open && enabled) 180f else 0f))
            }
            ExposedDropdownMenu(expanded = open && enabled, onDismissRequest = { open = false },
                containerColor = colors.surface, shape = Popcorn.shapes.panel,
                shadowElevation = 8.dp,
                modifier = Modifier.heightIn(max = 320.dp)) {
                PopcornChoiceMenuItem("Sorted automatically", selected == null) { open = false; onChoose(null) }
                libraries.forEach { item ->
                    PopcornChoiceMenuItem(item.name, item.id == selected,
                        leadingIcon = { LucideIcon(LibraryIcons.glyph(item.icon), contentDescription = null, size = 18.dp) },
                    ) { open = false; onChoose(item.id) }
                }
            }
        }
    }
}

@Composable
internal fun PopcornChoiceMenuItem(
    label: String,
    chosen: Boolean,
    leadingIcon: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    PopcornMenuItem(
        text = { Text(label, style = Popcorn.type.item) },
        leadingIcon = leadingIcon,
        trailingIcon = if (chosen) {
            { LucideIcon(PopcornIcons.Chosen, contentDescription = null, tint = Popcorn.colors.text, size = 18.dp) }
        } else null,
        modifier = Modifier.semantics { selected = chosen },
        onClick = onClick,
    )
}
