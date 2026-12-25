package com.thekozugroup.popcornstash.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.thekozugroup.popcornstash.navigation.Tab
import com.thekozugroup.popcornstash.ui.icons.LucideIcon
import com.thekozugroup.popcornstash.ui.theme.Popcorn

/**
 * The leading rail and bottom bar share a frosted surface and tonal selection fill. Names are available through TalkBack and long press.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FloatingNavToolbar(
    selected: Tab,
    onSelect: (Tab) -> Unit,
    modifier: Modifier = Modifier,
    readyToImport: Int = 0,
    tabs: List<Tab> = Tab.dock,
    glass: GlassTier = GlassTier.Opaque,
    backdrop: GlassBackdrop? = null,
    vertical: Boolean = true,
) {
    val tokens = Popcorn.toolbar
    val barShape = RoundedCornerShape(tokens.outerRadius)
    BoxWithConstraints(modifier) {
        val available = if (vertical) maxHeight else maxWidth
        val gap = ((available - tokens.padding * 2 - tokens.minSquare * tabs.size) /
            (tabs.size - 1).coerceAtLeast(1)).coerceIn(0.dp, tokens.gap)
        val room = available - tokens.padding * 2 - gap * (tabs.size - 1)
        val along = (room / tabs.size).coerceIn(tokens.minSquare, tokens.square)
        val width = if (vertical) tokens.square else along
        val height = if (vertical) along else tokens.square
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        Box(
            Modifier
                .testTag("toolbar")
                .navigationGlass(glass, backdrop, barShape, tokens.elevation, Popcorn.colors.glass)
                // Shield only the glass itself. Space beside the bar still belongs to the page.
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(tokens.padding)
                .semantics { collectionInfo = CollectionInfo(rowCount = if (vertical) tabs.size else 1, columnCount = if (vertical) 1 else tabs.size) }
                .selectableGroup(),
        ) {
            val squares: @Composable () -> Unit = {
                tabs.forEachIndexed { index, tab ->
                    if (index > 0) Spacer(if (vertical) Modifier.height(gap) else Modifier.width(gap))
                    ToolbarSquare(
                        tab = tab,
                        index = index,
                        selected = tab == selected,
                        vertical = vertical,
                        width = width,
                        height = height,
                        rtl = rtl,
                        badge = if (tab == Tab.Downloads) readyToImport else 0,
                        onClick = { onSelect(tab) },
                    )
                }
            }
            if (vertical) Column(content = { squares() }) else Row(content = { squares() })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolbarSquare(
    tab: Tab,
    index: Int,
    selected: Boolean,
    vertical: Boolean,
    width: Dp,
    height: Dp,
    rtl: Boolean,
    badge: Int,
    onClick: () -> Unit,
) {
    val tokens = Popcorn.toolbar
    val colors = Popcorn.colors
    val description = when {
        tab == Tab.Downloads && badge > 0 -> "${tab.label}, $badge ready to import"
        else -> tab.label
    }
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(tokens.squareRadius)
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            when {
                !vertical -> TooltipAnchorPosition.Above
                rtl -> TooltipAnchorPosition.Left
                else -> TooltipAnchorPosition.Right
            },
            spacingBetweenTooltipAndAnchor = tokens.padding + tokens.tooltipGap,
        ),
        tooltip = { PlainTooltip { Text(tab.label) } },
        state = rememberTooltipState(),
    ) {
        Box(Modifier.size(width, height)) {
            Box(
                Modifier
                    .testTag("tab ${tab.name}")
                    .size(width, height)
                    .clip(shape)
                    .then(if (selected) Modifier.background(colors.tint) else Modifier)
                    .then(
                        if (focused) Modifier.border(2.dp, colors.focus, shape)
                        else Modifier,
                    )
                    .selectable(
                        selected = selected,
                        onClick = onClick,
                        role = Role.Tab,
                        interactionSource = interactionSource,
                        indication = ripple(color = colors.navigationInk),
                    )
                    .semantics {
                        contentDescription = description
                        collectionItemInfo = CollectionItemInfo(
                            rowIndex = if (vertical) index else 0,
                            rowSpan = 1,
                            columnIndex = if (vertical) 0 else index,
                            columnSpan = 1,
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                LucideIcon(tab.glyph, contentDescription = null, tint = if (selected) colors.link else colors.navigationInk, size = tokens.icon)
            }
            if (badge > 0) {
                // On the top-left corner, the side away from the screen edge, in every layout direction.
                ToolbarBadge(
                    count = badge,
                    modifier = Modifier
                        .align(AbsoluteAlignment.TopLeft)
                        .absoluteOffset(x = -tokens.badgeOffset, y = -tokens.badgeOffset),
                )
            }
        }
    }
}

/** The count of files ready to import, in the corner of the Downloads square. Never a status colour. */
@Composable
private fun ToolbarBadge(count: Int, modifier: Modifier = Modifier) {
    val tokens = Popcorn.toolbar
    val colors = Popcorn.colors
    val shape = RoundedCornerShape(tokens.badgeHeight / 2)
    // The full count is in the tab label. Keep the visual counter clear of the glyph.
    val tag = Popcorn.type.tag
    val badgeStyle = with(LocalDensity.current) {
        if (fontScale <= 1.1f) tag else tag.copy(fontSize = 13.dp.toSp(), lineHeight = 17.dp.toSp())
    }
    Text(
        text = if (count > 99) "99+" else count.toString(),
        style = badgeStyle,
        maxLines = 1,
        color = colors.onBadge,
        textAlign = TextAlign.Center,
        modifier = modifier
            .testTag("toolbar badge")
            .clearAndSetSemantics { }
            .defaultMinSize(minWidth = tokens.badgeHeight, minHeight = tokens.badgeHeight)
            .border(tokens.badgeRing, colors.surface, shape)
            .background(colors.badge, shape)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}
