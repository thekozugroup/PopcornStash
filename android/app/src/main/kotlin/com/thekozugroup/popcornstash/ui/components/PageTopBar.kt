package com.thekozugroup.popcornstash.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thekozugroup.popcornstash.navigation.LocalRailInset
import com.thekozugroup.popcornstash.navigation.LocalShellGlassTier
import com.thekozugroup.popcornstash.ui.icons.LucideGlyph
import com.thekozugroup.popcornstash.ui.icons.LucideIcon
import com.thekozugroup.popcornstash.ui.icons.PopcornIcons
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import com.thekozugroup.popcornstash.ui.theme.PopcornMotion

internal val HeaderHeight = 64.dp
private val LocalHeaderSource = staticCompositionLocalOf<GlassBackdrop?> { null }

/** The scrolling body paints first. Only its layer is sampled by the circles above it. */
@Composable
internal fun PageWithTopBar(
    modifier: Modifier = Modifier,
    leadingInset: Dp = LocalRailInset.current,
    scrolling: Boolean = true,
    header: @Composable () -> Unit,
    content: @Composable (topInset: Dp) -> Unit,
) {
    val tier = LocalShellGlassTier.current ?: rememberGlassTier()
    // Page transitions and the title's solid backing can isolate a window backdrop. Sample the
    // body's own layer for these small controls, even on devices with window backdrop support.
    val source = rememberGlassBackdrop(if (tier == GlassTier.Opaque) tier else GlassTier.Captured)
    val rail = LocalRailInset.current
    Box(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
        Box(Modifier.fillMaxSize().padding(start = leadingInset).glassSource(source).background(Popcorn.colors.page)) {
            Box(Modifier.fillMaxSize().padding(top = if (scrolling) 0.dp else HeaderHeight)) {
                content(if (scrolling) HeaderHeight else 0.dp)
            }
        }
        CompositionLocalProvider(LocalHeaderSource provides source) {
            Box(Modifier.padding(start = rail)) { header() }
        }
    }
}

/**
 * The top of a page (android/DESIGN.md, Top app bar). Part of the page, so it slides
 * with it. A tab's first page shows its title in the headline style; a pushed page
 * ([onBack] set) shows a back button and the title in the title style. A 1dp rule
 * appears under it once the page scrolls under it ([scrolled]). A page that starts with
 * its own large heading (an item, a show) shows the bar's title only once that heading
 * has scrolled away ([titleVisible]).
 */
@Composable
fun PageTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    scrolled: Boolean = false,
    titleVisible: Boolean = true,
    onSettings: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = Popcorn.colors
    val titleAlpha by animateFloatAsState(
        targetValue = if (titleVisible) 1f else 0f,
        animationSpec = PopcornMotion.fast(),
        label = "top bar title",
    )
    val rule by animateColorAsState(
        targetValue = if (scrolled) colors.divider else Color.Transparent,
        animationSpec = PopcornMotion.fast(),
        label = "top bar rule",
    )
    Box(
        modifier.fillMaxWidth().background(colors.page).windowInsetsPadding(WindowInsets.statusBars)
            // A touch on the title or in an action gap must not activate a row hidden behind the bar.
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(HeaderHeight)
                .padding(
                    start = if (onBack != null) Popcorn.spacing.xxs else Popcorn.spacing.gutter,
                    end = Popcorn.spacing.xxs,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
        ) {
            if (onBack != null) {
                TopBarAction(PopcornIcons.Back, "Back", onBack)
                Box(Modifier.width(Popcorn.spacing.xxs))
            }
            Text(
                text = title,
                style = if (onBack != null) Popcorn.type.title else Popcorn.type.headline,
                autoSize = if (onBack == null && LocalDensity.current.fontScale > 1.3f) {
                    TextAutoSize.StepBased(
                        minFontSize = Popcorn.type.title.fontSize,
                        maxFontSize = Popcorn.type.headline.fontSize,
                    )
                } else null,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer { alpha = titleAlpha }
                    .then(if (titleVisible) Modifier.semantics { heading() } else Modifier.clearAndSetSemantics { }),
            )
            actions()
            if (onSettings != null) TopBarAction(PopcornIcons.Settings, "Settings", onSettings)
        }
        HorizontalDivider(
            color = rule,
            thickness = 1.dp,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

/** A 48dp icon button for the top bar, with its name as the content description and a tooltip. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopBarAction(glyph: LucideGlyph, label: String, onClick: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        val source = LocalHeaderSource.current
        IconButton(onClick = onClick, modifier = Modifier.size(48.dp).actionFocus(shape = CircleShape, contrastGap = true)) {
            Box(
                Modifier.size(40.dp).navigationGlass(if (source != null) GlassTier.Captured else GlassTier.Opaque, source, CircleShape, 2.dp, Popcorn.colors.controlGlass),
                contentAlignment = Alignment.Center,
            ) {
                LucideIcon(glyph, contentDescription = label, tint = Popcorn.colors.navigationInk)
            }
        }
    }
}
