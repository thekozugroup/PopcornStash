package com.thekozugroup.popcornstash.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thekozugroup.popcornstash.ui.components.FloatingNavToolbar
import com.thekozugroup.popcornstash.ui.components.GlassTier
import com.thekozugroup.popcornstash.ui.components.glassSource
import com.thekozugroup.popcornstash.ui.components.rememberGlassBackdrop
import com.thekozugroup.popcornstash.ui.components.rememberGlassTier
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import com.thekozugroup.popcornstash.ui.theme.PopcornMotion

internal val LocalRailInset = staticCompositionLocalOf { 0.dp }
internal val LocalShellGlassTier = staticCompositionLocalOf<GlassTier?> { null }

/** What a tab's page needs from the shell. */
data class TabPage(
    val tab: Tab,
    /**
     * Padding a page leaves at its end (under its last row) so that, scrolled to the end, its last
     * row clears the bottom toolbar on phones and the system navigation bar. Wide layouts
     * reserve a separate strip on the leading edge for the rail.
     */
    val bottomClearance: Dp,
    /** Grows each time the person taps the tab they are already on: scroll to the top, or pop to the first page. */
    val reselections: Int,
    /**
     * Where the page's snackbars go ([com.thekozugroup.popcornstash.ui.components.TabSnackbarHost]):
     * padding inside the page that keeps them above the phone toolbar or beside the rail.
     */
    val snackbarPadding: PaddingValues = PaddingValues(0.dp),
    val openSettings: (() -> Unit)? = null,
    val closeSettings: (() -> Unit)? = null,
)

/**
 * The signed-in app: three main tabs, Settings, and the floating toolbar over them
 * (android/DESIGN.md, Navigation).
 *
 * - Phones use a horizontal toolbar at the bottom, including landscape. Windows at least
 *   600dp wide and 480dp tall use a vertically centered leading rail, with content beside it.
 * - Page transitions follow the toolbar axis; reduced motion uses crossfades.
 * - Each tab keeps its state and scroll position while another tab shows (one saveable
 *   state holder entry per tab).
 * - Back from Settings returns to the opening tab. Elsewhere Back returns to Home or leaves the app.
 * - The toolbar floats over the pages and leaves (towards the edge it lives on) while a page
 *   asks it to ([HideToolbarWhileShown]: the photo viewer) and while the keyboard is open. The
 *   player is its own activity, so the shell is not on screen while it plays.
 * - The toolbar is frosted glass as [glassTier] allows (FrostedGlass.kt). On Android 12 to
 *   17.1 the pages are recorded once per frame into one layer the toolbar draws blurred; on
 *   Android 17 QPR2 and later the platform blurs the window itself, so nothing is recorded.
 *   There the toolbar fades without an offscreen layer: the platform would blur that empty
 *   layer instead of the window, and the pages would show sharp under the tint while it fades.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppShell(
    modifier: Modifier = Modifier,
    initialTab: Tab = Tab.Start,
    readyToImport: Int = 0,
    /** A tab asked for from outside (a notification, the share sheet): shown once, then [onOpenedTab]. */
    openTab: Tab? = null,
    onOpenedTab: () -> Unit = {},
    glassTier: GlassTier = rememberGlassTier(),
    page: @Composable (TabPage) -> Unit,
) {
    var current by rememberSaveable { mutableStateOf(initialTab) }
    var settingsReturn by rememberSaveable { mutableStateOf(Tab.Start) }
    fun select(tab: Tab) {
        if (tab == Tab.Settings && current != tab) settingsReturn = current
        current = tab
    }
    LaunchedEffect(openTab) {
        if (openTab != null) {
            select(openTab)
            onOpenedTab()
        }
    }
    val reselections = remember { Tab.entries.associateWith { mutableIntStateOf(0) } }
    val holder = rememberSaveableStateHolder()
    val toolbarRequests = remember { ToolbarRequests() }
    val reduceMotion = Popcorn.reduceMotion
    val toolbar = Popcorn.toolbar
    // The bar and snackbars keep clear of navigation bars and display cutouts on either side.
    val edges = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val bottomInset = with(density) { edges.getBottom(density).toDp() }
    val rtl = layoutDirection == LayoutDirection.Rtl
    val startInset = with(density) { (if (rtl) edges.getRight(density, layoutDirection) else edges.getLeft(density, layoutDirection)).toDp() }
    val endInset = with(density) { (if (rtl) edges.getLeft(density, layoutDirection) else edges.getRight(density, layoutDirection)).toDp() }
    val towardLeading = if (rtl) 1 else -1
    BoxWithConstraints(modifier.fillMaxSize().background(Popcorn.colors.page)) {
        val vertical = navigationPlacement(maxWidth, maxHeight) == NavigationPlacement.Leading
        val clearance = (if (vertical) toolbar.contentGap else toolbar.thickness + toolbar.margin + toolbar.contentGap) + bottomInset
        val snackbarPadding = PaddingValues(
            start = startInset + if (vertical) toolbar.besideClearance else toolbar.margin,
            end = endInset + toolbar.margin,
            bottom = bottomInset + if (vertical) toolbar.margin else toolbar.thickness + toolbar.margin + toolbar.contentGap,
        )
        val backdrop = rememberGlassBackdrop(glassTier)

        BackHandler(enabled = current != Tab.Start) { current = if (current == Tab.Settings) settingsReturn else Tab.Start }

        Box(Modifier.fillMaxSize()) {
            CompositionLocalProvider(
                LocalToolbarRequests provides toolbarRequests,
                LocalRailInset provides if (vertical && !toolbarRequests.hidden) startInset + toolbar.besideClearance else 0.dp,
                LocalShellGlassTier provides glassTier,
            ) {
                AnimatedContent(
                    targetState = current,
                    transitionSpec = { tabTransition(initialState, targetState, reduceMotion, vertical, layoutDirection) },
                    label = "tab pages",
                    modifier = Modifier.fillMaxSize().glassSource(backdrop),
                ) { tab ->
                    holder.SaveableStateProvider(tab.name) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(Popcorn.colors.page)
                                .testTag("page ${tab.name}"),
                        ) {
                            page(TabPage(tab, clearance, reselections.getValue(tab).intValue, snackbarPadding,
                                openSettings = if (tab != Tab.Settings) ({ select(Tab.Settings) }) else null,
                                closeSettings = if (tab == Tab.Settings) ({ current = settingsReturn }) else null,
                            ))
                        }
                    }
                }
            }

            // The platform's backdrop blur reads the window only when the bar is not drawn into a
            // layer of its own, so on that tier the fade is drawn per operation (ModulateAlpha).
            val fadeThroughLayer = glassTier != GlassTier.Backdrop
            // Slide offsets are in screen pixels: the rail leaves towards the leading edge, half its width.
            AnimatedVisibility(
                visible = !toolbarRequests.hidden && !WindowInsets.isImeVisible,
                enter = (if (reduceMotion) EnterTransition.None else if (vertical) slideInHorizontally(tween(PopcornMotion.TOOLBAR_SHOW_HIDE_MS)) { towardLeading * it / 2 }
                    else slideInVertically(tween(PopcornMotion.TOOLBAR_SHOW_HIDE_MS)) { it / 2 }) +
                    if (fadeThroughLayer) fadeIn(tween(PopcornMotion.TOOLBAR_SHOW_HIDE_MS)) else EnterTransition.None,
                exit = (if (reduceMotion) ExitTransition.None else if (vertical) slideOutHorizontally(tween(PopcornMotion.TOOLBAR_SHOW_HIDE_MS)) { towardLeading * it / 2 }
                    else slideOutVertically(tween(PopcornMotion.TOOLBAR_SHOW_HIDE_MS)) { it / 2 }) +
                    if (fadeThroughLayer) fadeOut(tween(PopcornMotion.TOOLBAR_SHOW_HIDE_MS)) else ExitTransition.None,
                // The column the bar may use: from under the status bar to above the navigation bar,
                // in from the leading edge. The bar is centered in that safe height and only shrinks if needed.
                modifier = (if (vertical) Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .windowInsetsPadding(WindowInsets.statusBars.union(edges).only(WindowInsetsSides.Top + WindowInsetsSides.Start + WindowInsetsSides.Bottom))
                    .padding(PaddingValues(top = toolbar.margin, start = toolbar.margin, bottom = toolbar.margin))
                    else Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(edges.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(horizontal = toolbar.margin, vertical = toolbar.margin)),
            ) {
                val fade = if (fadeThroughLayer) {
                    Modifier
                } else {
                    val alpha by transition.animateFloat(
                        transitionSpec = { tween(PopcornMotion.TOOLBAR_SHOW_HIDE_MS) },
                        label = "toolbar fade",
                    ) { state -> if (state == EnterExitState.Visible) 1f else 0f }
                    Modifier.graphicsLayer {
                        this.alpha = alpha
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                }
                Box((if (vertical) Modifier.fillMaxHeight() else Modifier.fillMaxWidth()).then(fade), contentAlignment = if (vertical) Alignment.Center else Alignment.BottomCenter) {
                    FloatingNavToolbar(
                        selected = current,
                        readyToImport = readyToImport,
                        glass = glassTier,
                        backdrop = backdrop,
                        vertical = vertical,
                        onSelect = { tab ->
                            if (tab == current) {
                                reselections.getValue(tab).intValue++
                            } else {
                                current = tab
                            }
                        },
                    )
                }
            }
        }
    }
}
