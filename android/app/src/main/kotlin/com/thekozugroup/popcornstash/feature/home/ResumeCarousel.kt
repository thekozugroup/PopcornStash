package com.thekozugroup.popcornstash.feature.home

import androidx.compose.animation.core.snap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.DropdownMenu
import com.thekozugroup.popcornstash.ui.components.LocalShelfInset
import com.thekozugroup.popcornstash.ui.components.PopcornMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thekozugroup.popcornstash.data.api.Item
import com.thekozugroup.popcornstash.feature.library.MediaFormat
import com.thekozugroup.popcornstash.ui.components.MediaPicture
import com.thekozugroup.popcornstash.ui.components.TileShape
import com.thekozugroup.popcornstash.ui.icons.LibraryIcons
import com.thekozugroup.popcornstash.ui.icons.LucideIcon
import com.thekozugroup.popcornstash.ui.icons.PopcornIcons
import com.thekozugroup.popcornstash.ui.media.LocalPictures
import com.thekozugroup.popcornstash.ui.components.HeaderHeight
import com.thekozugroup.popcornstash.ui.theme.Popcorn

// Keep more than one landscape card in reach on an open foldable or tablet.
private class ResumePageSize(private val limit: Dp) : PageSize {
    override fun Density.calculateMainAxisPageSize(availableSpace: Int, pageSpacing: Int): Int =
        availableSpace.coerceAtMost(limit.roundToPx())
}

/**
 * Continue watching (android/DESIGN.md, Home): a pager of 16:9 frames, each card the
 * gutter-to-gutter width minus the peek of the next card, snapping one card at a time
 * (no glide under reduce motion). Tapping a card resumes it at once; its More button
 * offers "Details" and "Start from the beginning". No dots: the peek shows there is more.
 */
@Composable
fun ResumeCarousel(
    items: List<Item>,
    format: MediaFormat,
    libraryIcon: (Item) -> String?,
    onResume: (Item) -> Unit,
    onDetails: (Item) -> Unit,
    onFromStart: (Item) -> Unit,
    bottomClearance: Dp,
    modifier: Modifier = Modifier,
) {
    val carousel = Popcorn.carousel
    val gutter = Popcorn.spacing.gutter
    // Keep the menu and two lines of title above the floating dock when a phone turns.
    // In a very short window the caption fits better alongside the frame.
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val top = WindowInsets.statusBars.getTop(density)
    val type = Popcorn.type
    val room = with(density) {
        (window.height - top).toDp() - bottomClearance - HeaderHeight - Popcorn.spacing.s * 2 -
            type.title.lineHeight.toDp() - Popcorn.media.captionGap -
            maxOf(48.dp, type.item.lineHeight.toDp() * 2 + 2.dp + type.metadata.lineHeight.toDp())
    }
    val compact = window.width > window.height && room < 108.dp
    val cardWidth = if (compact || window.height <= 0) 440.dp else (room * (16f / 9f)).coerceIn(192.dp, 440.dp)
    val state = rememberPagerState { items.size }
    val fling = if (Popcorn.reduceMotion) {
        PagerDefaults.flingBehavior(state, snapAnimationSpec = snap())
    } else {
        PagerDefaults.flingBehavior(state)
    }
    HorizontalPager(
        state = state,
        contentPadding = PaddingValues(start = gutter + LocalShelfInset.current, end = if (items.size > 1) gutter + carousel.peek else gutter),
        pageSpacing = carousel.gap,
        pageSize = remember(cardWidth) { ResumePageSize(cardWidth) },
        flingBehavior = fling,
        key = { items[it].id },
        verticalAlignment = Alignment.Top,
        modifier = modifier.fillMaxWidth().testTag("continue watching"),
    ) { index ->
        val item = items[index]
        ResumeCard(item, format, libraryIcon(item), onResume, onDetails, onFromStart, compact)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ResumeCard(
    item: Item,
    format: MediaFormat,
    icon: String?,
    onResume: (Item) -> Unit,
    onDetails: (Item) -> Unit,
    onFromStart: (Item) -> Unit,
    compact: Boolean,
) {
    val colors = Popcorn.colors
    val pictures = LocalPictures.current
    val description = format.resumeDescription(item)
    var menu by remember { mutableStateOf(false) }
    val card = Modifier.fillMaxWidth()
        .clickable(role = Role.Button, onClickLabel = "Resume") { onResume(item) }
        .semantics { contentDescription = description }
    val picture: @Composable (Modifier) -> Unit = { modifier ->
        MediaPicture(
            url = pictures.thumb(item, large = true),
            shape = TileShape.Frame,
            glyph = LibraryIcons.glyph(icon),
            progress = format.watchedFraction(item.progress),
            modifier = modifier
                .clip(Popcorn.shapes.media)
                .clearAndSetSemantics { },
        )
    }
    val caption: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).clearAndSetSemantics { }) {
                Text(
                    format.resumeTitle(item),
                    style = Popcorn.type.item,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    format.resumeLine(item),
                    style = Popcorn.type.metadata,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Reserve the complete menu target inside this card, including at the end of the pager.
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                    tooltip = { PlainTooltip { Text("More") } },
                    state = rememberTooltipState(),
                ) {
                    IconButton(
                        onClick = { menu = true },
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "More for ${format.resumeTitle(item)}" },
                    ) {
                        LucideIcon(PopcornIcons.More, contentDescription = null, tint = colors.textMuted, size = 18.dp)
                    }
                }
                DropdownMenu(
                    expanded = menu,
                    onDismissRequest = { menu = false },
                    containerColor = colors.surface,
                    shape = Popcorn.shapes.panel,
                ) {
                    PopcornMenuItem(
                        text = { Text("Details", style = Popcorn.type.body) },
                        onClick = {
                            menu = false
                            onDetails(item)
                        },
                    )
                    PopcornMenuItem(
                        text = { Text("Start from the beginning", style = Popcorn.type.body) },
                        onClick = {
                            menu = false
                            onFromStart(item)
                        },
                    )
                }
            }
        }
    }
    if (compact) {
        Row(card) {
            picture(Modifier.fillMaxWidth(.32f))
            Spacer(Modifier.width(Popcorn.spacing.s))
            caption()
        }
    } else {
        Column(card) {
            picture(Modifier.fillMaxWidth())
            Spacer(Modifier.height(Popcorn.media.captionGap))
            caption()
        }
    }
}
