package com.thekozugroup.popcornstash.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import com.thekozugroup.popcornstash.feature.settings.TranscodingFixtures as F

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h1500dp-mdpi")
class TranscodingPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val state = mutableStateOf(TranscodingUi(F.data))
    private val actions = mutableListOf<TranscodingAction>()
    private var retries = 0

    private fun show() {
        compose.setContent {
            PopcornTheme(reduceMotion = true) {
                TranscodingPage(state.value, 24.dp, {}, {}, { retries++ }, {}, { actions.add(it) })
            }
        }
    }

    @Test fun cancelDoesNothingAndConfirmChangesOnlyTheSelectedLibrarySwitch() {
        show()
        val family = compose.onNodeWithText("Home Videos")
        family.assertIsOff().performClick()
        compose.onNodeWithText("You can’t undo replacements.", substring = true).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(actions.isEmpty())
        family.assertIsOff().performClick()
        compose.onNodeWithText("Turn on").performClick()
        val library = F.data.libraries.last()
        assertEquals(TranscodingAction.Change(library, library.policy.copy(enabled = true)), actions.single())
        family.assertIsOff()
        compose.onNodeWithText("Movies").assertIsOn().performClick()
        compose.onNodeWithText("Videos already replaced stay converted.", substring = true).assertExists()
        compose.onNodeWithText("Turn off").performClick()
        val movies = F.data.libraries.first()
        assertEquals(TranscodingAction.Change(movies, movies.policy.copy(enabled = false)), actions.last())
    }

    @Test fun codecSelectionAsksFirstAndPreservesOtherOptions() {
        show()
        compose.onNodeWithContentDescription("Format and options for Movies").performClick()
        compose.onNode(hasText("H.265") and isSelectable()).performClick()
        compose.onNodeWithText("Change conversion to H.265?").assertExists()
        assertTrue(actions.isEmpty())
        compose.onNodeWithText("Save changes").performClick()
        val library = F.data.libraries.first()
        assertEquals(TranscodingAction.Change(library, library.policy.copy(codec = "hevc")), actions.single())
    }

    @Test fun activityIsLabelledAndClearNeedsConfirmation() {
        show()
        compose.onNodeWithText("Movies · Converting · 42%").assertRangeInfoEquals(ProgressBarRangeInfo(.42f, 0f..1f))
        compose.onNodeWithText("Shows · Checking video · 86%").assertRangeInfoEquals(ProgressBarRangeInfo(.86f, 0f..1f))
        compose.onNodeWithText("52.5 GB saved (37.5%)").assertExists()
        compose.onNodeWithText("The converted file was not smaller.").assertExists()
        compose.onNodeWithText("Clear finished").performClick()
        assertTrue(actions.isEmpty())
        compose.onNodeWithText("Clear activity").performClick()
        assertEquals(TranscodingAction.Clear, actions.single())
        state.value = TranscodingUi(F.data.copy(jobs = F.data.jobs.take(2)))
        compose.onNodeWithText("Clear finished").assertDoesNotExist()
        compose.onNodeWithText("Paper Boats").assertExists()
    }

    @Test fun copyAndPublicationNeverClaimCompletion() {
        val jobs = F.data.jobs
        state.value = TranscodingUi(F.data.copy(jobs = listOf(
            jobs.first().copy(encoder = "MKV · Stream copy"),
            jobs[1].copy(state = "publishing", progress = 1.0),
        )))
        show()
        compose.onNodeWithText("Movies · Copying to MKV · 42%").assertExists()
        compose.onNodeWithText("Shows · Replacing original").assertExists()
        compose.onNodeWithText("100%", substring = true).assertDoesNotExist()
    }

    @Test fun loadingErrorRetryEmptyAndStaleStates() {
        state.value = TranscodingUi()
        show()
        compose.onNodeWithContentDescription("Loading transcoding").assertExists()
        state.value = TranscodingUi(loadError = "Server unavailable.")
        compose.onNodeWithText("Try again").performClick()
        assertEquals(1, retries)
        state.value = TranscodingUi(F.data.copy(libraries = emptyList(), jobs = emptyList()))
        compose.onNodeWithText("Create a video library", substring = true).assertExists()
        state.value = TranscodingUi(F.data, loadError = "Server unavailable.")
        compose.onNodeWithText("Showing the last update.", substring = true).assertExists()
        compose.onNodeWithText("Movies").assertIsNotEnabled()
        compose.onNodeWithText("Clear finished").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Format and options for Movies").assertIsNotEnabled()
    }
}
