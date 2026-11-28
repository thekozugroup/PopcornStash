package com.thekozugroup.popcornstash.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thekozugroup.popcornstash.navigation.Tab
import com.thekozugroup.popcornstash.ui.icons.LucideIcon
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import com.thekozugroup.popcornstash.ui.theme.PopcornMotion

/**
 * The leading rail and bottom bar share a frosted surface, a tonal selection and a shape
 * marker. The rail uses icons and tooltips to keep its width fixed as text size increases.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FloatingNavToolbar(
    selected: Tab,
    onSelect: (Tab) -> Unit,
    modifier: Modifier = Modifier,
    readyToImport: Int = 0,
    tabs: List<Tab> = Tab.entries,
    glass: GlassTier = GlassTier.Opaque,
    backdrop: GlassBackdrop? = null,
    vertical: Boolean = true,
) {
    val tokens = Popcorn.toolbar
    val colors = Popcorn.colors
    val reduceMotion = Popcorn.reduceMotion
    val barShape = RoundedCornerShape(tokens.outerRadius)
    val squareShape = RoundedCornerShape(tokens.squareRadius)
    val frosted = glass == GlassTier.Backdrop || (glass == GlassTier.Captured && backdrop != null)
    val glassStyle = GlassStyle(
        tint = colors.glass,
        opaque = colors.surface,
        blur = tokens.glassBlur,
        saturation = tokens.glassSaturation,
        elevation = tokens.elevation,
        shadow = colors.toolbarShadow,
    )

    BoxWithConstraints(modifier) {
        val available = if (vertical) maxHeight else maxWidth
        val gap = ((available - tokens.padding * 2 - tokens.minSquare * tabs.size) /
            (tabs.size - 1).coerceAtLeast(1)).coerceIn(0.dp, tokens.gap)
        val room = available - tokens.padding * 2 - gap * (tabs.size - 1)
        val along = (room / tabs.size).coerceIn(tokens.minSquare, if (vertical) tokens.square else tokens.compactTabWidth)
        val width = if (vertical) tokens.square else along
        val height = if (vertical) along else tokens.square
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val showLabels = !vertical && width >= 62.dp && LocalDensity.current.fontScale <= 1.15f
        val selectedIndex = tabs.indexOf(selected).coerceAtLeast(0)
        val indicatorOffset = animateDpAsState(
            targetValue = (along + gap) * selectedIndex,
            animationSpec = if (reduceMotion) snap() else PopcornMotion.indicatorSpring(),
            label = "toolbar indicator",
        )
        val ringShape = RoundedCornerShape(tokens.squareRadius + tokens.indicatorRing)

        Box(
            Modifier
                .testTag("toolbar")
                .frostedGlass(glass, backdrop, barShape, glassStyle)
                .border(tokens.border, if (frosted) colors.glassEdge else colors.divider, barShape)
                .padding(tokens.padding)
                .semantics { collectionInfo = CollectionInfo(rowCount = if (vertical) tabs.size else 1, columnCount = if (vertical) 1 else tabs.size) }
                .selectableGroup(),
        ) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .offset { if (vertical) IntOffset(0, indicatorOffset.value.roundToPx()) else IntOffset(indicatorOffset.value.roundToPx(), 0) }
                    .testTag("toolbar indicator")
                    .size(width, height)
                    .drawBehind {
                        // The opaque edge separates the tint from the changing material.
                        val ring = tokens.indicatorRing.toPx()
                        val outline = ringShape.createOutline(
                            Size(size.width + ring * 2, size.height + ring * 2),
                            layoutDirection,
                            this,
                        )
                        translate(-ring, -ring) { drawOutline(outline, colors.surface) }
                    }
                    .background(colors.tint, squareShape),
            ) {
                Box(
                    Modifier.align(if (vertical) Alignment.CenterStart else Alignment.BottomCenter)
                        .padding(start = if (vertical) 5.dp else 0.dp, bottom = if (vertical) 0.dp else 3.dp)
                        .size(if (vertical) 3.dp else 12.dp, if (vertical) 16.dp else 3.dp)
                        .background(colors.accent, RoundedCornerShape(4.dp)),
                )
            }
            val squares: @Composable () -> Unit = {
                tabs.forEachIndexed { index, tab ->
                    if (index > 0) Spacer(if (vertical) Modifier.height(gap) else Modifier.width(gap))
                    ToolbarSquare(
                        tab = tab,
                        index = index,
                        count = tabs.size,
                        selected = tab == selected,
                        vertical = vertical,
                        width = width,
                        height = height,
                        showLabel = showLabels,
                        rtl = rtl,
                        indicatorTop = {
                            val relative = indicatorOffset.value - (along + gap) * index
                            if (!vertical && rtl) -relative else relative
                        },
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
    count: Int,
    selected: Boolean,
    vertical: Boolean,
    width: Dp,
    height: Dp,
    showLabel: Boolean,
    rtl: Boolean,
    /** Offset along the bar from the tab to the current selection. */
    indicatorTop: () -> Dp,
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
                    .then(
                        if (focused) Modifier.border(2.dp, colors.focus, shape).border(4.dp, colors.surface, shape)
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
            ) {
                val iconOffset = if (showLabel) Modifier.offset(y = (-7).dp) else Modifier
                IconPart(indicatorTop, overSquare = false, vertical = vertical) {
                    Box(iconOffset) {
                        LucideIcon(tab.glyph, contentDescription = null, tint = colors.navigationInk, size = tokens.icon)
                    }
                }
                IconPart(indicatorTop, overSquare = true, vertical = vertical) {
                    Box(iconOffset) {
                        LucideIcon(tab.glyph, contentDescription = null, tint = colors.accent, size = tokens.icon)
                    }
                }
                if (showLabel) Text(
                    text = tab.label,
                    style = Popcorn.type.tag.copy(fontSize = 11.sp, lineHeight = 14.sp),
                    color = colors.navigationInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(start = 2.dp, end = 2.dp, bottom = 7.dp)
                        .clearAndSetSemantics { },
                )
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

/** Derive icon ink from the moving indicator instead of a separate animation. */
@Composable
private fun BoxScope.IconPart(indicatorTop: () -> Dp, overSquare: Boolean, vertical: Boolean, icon: @Composable () -> Unit) {
    Box(
        Modifier
            .matchParentSize()
            .drawWithContent {
                val top = indicatorTop().toPx()
                clipRect(
                    left = if (vertical) 0f else top,
                    top = if (vertical) top else 0f,
                    right = if (vertical) size.width else top + size.width,
                    bottom = if (vertical) top + size.height else size.height,
                    clipOp = if (overSquare) ClipOp.Intersect else ClipOp.Difference,
                ) {
                    this@drawWithContent.drawContent()
                }
            },
        contentAlignment = Alignment.Center,
    ) { icon() }
}

/** The count of files ready to import, in the corner of the Downloads square. Never a status colour. */
@Composable
private fun ToolbarBadge(count: Int, modifier: Modifier = Modifier) {
    val tokens = Popcorn.toolbar
    val colors = Popcorn.colors
    val shape = RoundedCornerShape(tokens.badgeHeight / 2)
    Text(
        text = if (count > 99) "99+" else count.toString(),
        style = Popcorn.type.tag,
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
