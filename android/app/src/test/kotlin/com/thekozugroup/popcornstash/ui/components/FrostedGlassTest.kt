package com.thekozugroup.popcornstash.ui.components

import android.app.UiModeManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thekozugroup.popcornstash.navigation.AppShell
import com.thekozugroup.popcornstash.navigation.Tab
import com.thekozugroup.popcornstash.navigation.TabPage
import com.thekozugroup.popcornstash.ui.theme.DarkPopcornColors
import com.thekozugroup.popcornstash.ui.theme.LightPopcornColors
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The toolbar's glass (android/DESIGN.md, Floating toolbar) shows the colour of what is under
 * it and follows it live: a scroll and a change of tab both reach the glass. Robolectric runs
 * Android 16, so this is the captured glass (Android 12 to 17.1). The circle and toolbar are checked on extreme backgrounds. Higher system contrast uses an opaque bar.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class FrostedGlassTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** The shell with [tier], or with the tier the phone's settings give when it is null. */
    private fun shell(tier: GlassTier?, dark: Boolean = false, page: @Composable (TabPage) -> Unit) {
        compose.setContent {
            PopcornTheme(darkTheme = dark, reduceMotion = true) {
                if (tier == null) AppShell(page = page) else AppShell(glassTier = tier, page = page)
            }
        }
        compose.waitForIdle()
    }

    /** The glass at the top of the Downloads square, clear of its icon and the bar's edge. */
    private fun glass(): Color {
        val image = compose.onNodeWithTag("toolbar").captureToImage()
        val x = with(compose.density) { 10.dp.roundToPx() }
        return image.toPixelMap()[x, image.height / 2]
    }

    private fun Color.contrastWith(other: Color): Float {
        val first = luminance() + 0.05f
        val second = other.luminance() + 0.05f
        return maxOf(first, second) / minOf(first, second)
    }

    private fun Color.reddish() = red - blue > 0.1f
    private fun Color.bluish() = blue - red > 0.1f

    @Test
    fun theGlassShowsWhatIsUnderItAndFollowsAScroll() {
        // Bands far taller than the bar: red, blue, red, ... The bar (near the bottom) is over the second, blue.
        shell(GlassTier.Captured) { page -> Bands(page.tab, listOf(Red, Blue)) }
        val before = glass()
        assertTrue("Over a blue band the glass is bluish, not $before", before.bluish())

        compose.onNodeWithTag("bands Home").performScrollToIndex(1)
        compose.waitForIdle()
        val after = glass()
        assertTrue("After the scroll a red band is under the bar, and the glass is reddish, not $after", after.reddish())
    }

    @Test
    fun theGlassFollowsTheTabPages() {
        shell(GlassTier.Captured) { page -> Bands(page.tab, listOf(if (page.tab == Tab.Home) Red else Blue)) }
        val home = glass()
        assertTrue("Home is red under the bar, and the glass reddish, not $home", home.reddish())

        compose.onNodeWithTag("tab Search").performClick()
        compose.waitForIdle()
        val search = glass()
        assertTrue("Search has a blue backdrop, measured $search", search.bluish())
    }

    private fun checkChromeContrast(dark: Boolean, background: Color) {
        shell(GlassTier.Captured, dark) { page ->
            PageWithTopBar(header = { PageTopBar("Home", onSettings = page.openSettings) }) { _ ->
                Box(Modifier.fillMaxSize().background(background))
            }
        }
        val gear = compose.onNodeWithContentDescription("Settings").captureToImage()
        val circle = gear.toPixelMap()[with(compose.density) { 10.dp.roundToPx() }, gear.height / 2]
        val colors = if (dark) DarkPopcornColors else LightPopcornColors
        for (surface in listOf(glass(), circle)) {
            assertTrue("Navigation ink on $surface", surface.contrastWith(colors.navigationInk) >= 4.5f)
        }
        assertTrue("Control and toolbar use distinct materials: $circle, ${glass()}", kotlin.math.abs(circle.red - glass().red) > .02f)
    }

    @Test
    fun titleInterceptsTapsAboveTheScrollingBody() {
        var bodyTaps = 0
        shell(GlassTier.Captured) { page ->
            PageWithTopBar(header = { PageTopBar(page.tab.label, onSettings = page.openSettings) }) { _ ->
                Box(Modifier.fillMaxSize().clickable { bodyTaps++ })
            }
        }
        compose.onNodeWithText("Home").performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, bodyTaps) }
        compose.onNodeWithContentDescription("Settings").performTouchInput { click() }
        compose.onNodeWithText("Settings").assertExists()
    }

    @Test fun darkGlassOverWhiteKeepsBothIconsReadable() = checkChromeContrast(true, Color.White)
    @Test fun lightGlassOverBlackKeepsBothIconsReadable() = checkChromeContrast(false, Color.Black)

    @Test
    fun aPhoneSetToMoreContrastGetsTheOpaqueBarAndFollowsTheSetting() {
        val uiMode = shadowOf(compose.activity.getSystemService(UiModeManager::class.java))
        uiMode.setContrast(0.5f)
        shell(tier = null) { page -> Bands(page.tab, listOf(Red, Blue)) }
        val opaque = glass()
        assertTrue("At medium contrast the bar is the opaque white, not $opaque", opaque.red > 0.97f && opaque.green > 0.97f && opaque.blue > 0.97f)

        compose.runOnUiThread { uiMode.setContrast(0f) }
        compose.waitForIdle()
        val frosted = glass()
        assertTrue("Back at standard contrast the glass shows the blue band under it, not $frosted", frosted.bluish())
    }

    @Test
    fun withoutBlurTheBarIsTheOpaqueSurface() {
        shell(GlassTier.Opaque) { page -> Bands(page.tab, listOf(Red, Blue)) }
        val color = glass()
        assertTrue("The opaque bar is white, not $color", color.red > 0.97f && color.green > 0.97f && color.blue > 0.97f)
    }
}

private val Red = Color(0xFFE11D48)
private val Blue = Color(0xFF2563EB)

/** Bands of [colors], 600dp tall each, repeated down a long list. */
@Composable
private fun Bands(tab: Tab, colors: List<Color>) {
    LazyColumn(Modifier.fillMaxSize().testTag("bands ${tab.name}")) {
        items(12) { index ->
            Box(Modifier.fillMaxWidth().height(600.dp).background(colors[index % colors.size]))
        }
    }
}
