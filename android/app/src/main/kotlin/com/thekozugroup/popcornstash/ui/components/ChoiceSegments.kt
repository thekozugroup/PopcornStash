package com.thekozugroup.popcornstash.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.SegmentedButtonColors
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SingleChoiceSegmentedButtonRowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.thekozugroup.popcornstash.ui.icons.LucideIcon
import com.thekozugroup.popcornstash.ui.icons.PopcornIcons
import com.thekozugroup.popcornstash.ui.theme.Popcorn

/** One continuous track. The selected segment keeps its check as a non-colour cue. */
@Composable
internal fun ChoiceSegments(content: @Composable SingleChoiceSegmentedButtonRowScope.() -> Unit) {
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier.fillMaxWidth().background(Popcorn.colors.subtle, Popcorn.shapes.control),
        space = 0.dp,
        content = content,
    )
}

/** Separate the focus outline from the selected fill with a 1dp contrasting gap. */
@Composable
internal fun Modifier.choiceSegmentTarget(selected: Boolean): Modifier =
    heightIn(min = Popcorn.spacing.minTouch).actionFocus(contrastGap = selected)

@Composable
fun choiceSegmentColors(background: Color = Popcorn.colors.subtle): SegmentedButtonColors {
    val colors = Popcorn.colors
    return SegmentedButtonDefaults.colors(
        activeContainerColor = colors.accent,
        activeContentColor = colors.onAccent,
        activeBorderColor = Color.Transparent,
        inactiveContainerColor = background,
        inactiveContentColor = colors.textMuted,
        inactiveBorderColor = Color.Transparent,
        disabledActiveContainerColor = colors.divider,
        disabledActiveContentColor = colors.textMuted,
        disabledActiveBorderColor = Color.Transparent,
        disabledInactiveContainerColor = background,
        disabledInactiveBorderColor = Color.Transparent,
    )
}

/** The check before the chosen segment's words; nothing before the others. */
@Composable
fun ChoiceSegmentMark(selected: Boolean) {
    SegmentedButtonDefaults.Icon(active = selected, activeContent = {
        LucideIcon(PopcornIcons.Chosen, contentDescription = null, size = 18.dp)
    })
}
