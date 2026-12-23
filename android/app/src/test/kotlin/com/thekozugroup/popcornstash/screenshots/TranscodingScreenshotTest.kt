package com.thekozugroup.popcornstash.screenshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.thekozugroup.popcornstash.feature.settings.TranscodingFixtures
import com.thekozugroup.popcornstash.feature.settings.TranscodingPage
import com.thekozugroup.popcornstash.feature.settings.TranscodingUi
import com.thekozugroup.popcornstash.navigation.AppShell
import com.thekozugroup.popcornstash.navigation.Tab
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = PHONE)
class TranscodingScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(dark: Boolean, state: TranscodingUi = TranscodingUi(TranscodingFixtures.data)) {
        compose.setContent {
            PopcornTheme(darkTheme = dark, reduceMotion = true) {
                AppShell(initialTab = Tab.Settings) { page ->
                    if (page.tab == Tab.Settings) TranscodingPage(state, page.bottomClearance, {}, {}, {}, {}, {})
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun light() {
        show(false)
        compose.onRoot().captureRoboImage(screenshot("transcoding-light"))
    }

    @Test fun dark() {
        show(true)
        compose.onRoot().captureRoboImage(screenshot("transcoding-dark"))
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun confirmReplacement() {
        show(false)
        compose.onNodeWithText("Home Videos").performClick()
        compose.waitForIdle()
        captureScreenRoboImage(screenshot("transcoding-confirm-light"))
    }

    @Test
    @Config(qualifiers = "w360dp-h960dp-mdpi", fontScale = 2f)
    fun largeText() {
        val view = TranscodingFixtures.data
        val library = view.libraries[1].copy(name = "Wildlife documentaries")
        show(true, TranscodingUi(view.copy(libraries = listOf(library), jobs = emptyList())))
        compose.onRoot().captureRoboImage(screenshot("transcoding-large-dark"))
    }

    @Test
    @Config(qualifiers = "w320dp-h740dp-mdpi")
    fun narrow() {
        val view = TranscodingFixtures.data
        val library = view.libraries.first().copy(name = "Wildlife documentaries")
        show(false, TranscodingUi(view.copy(libraries = listOf(library), jobs = view.jobs.take(1))))
        compose.onRoot().captureRoboImage(screenshot("transcoding-narrow-light"))
    }

    @Test fun stale() {
        show(false, TranscodingUi(TranscodingFixtures.data, loadError = "The server did not answer."))
        compose.onRoot().captureRoboImage(screenshot("transcoding-stale-light"))
    }
}
