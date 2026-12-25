package com.thekozugroup.popcornstash.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thekozugroup.popcornstash.data.api.*
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h2400dp-mdpi")
class LibraryConversionPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun activityCountsOnePendingVideo() {
        val view = LibraryConversion(policy = ConversionPolicy(enabled = true), pending = 1)
        compose.setContent { PopcornTheme {
            LibraryConversionPage(ConversionUi(view, view.policy), {}, {}, {}, {})
        } }
        compose.onNodeWithText("1 video waiting to be checked.").performScrollTo().assertIsDisplayed()
    }

    @Test fun onlyTheActiveConversionButtonAnnouncesWorking() {
        val view = LibraryConversion(policy = ConversionPolicy(enabled = true),
            jobs = listOf(ConversionJob("one", title = "Sample", state = "failed")))
        val saved = ConversionUi(view, view.policy)
        val current = mutableStateOf(saved)
        compose.setContent { PopcornTheme(reduceMotion = true) {
            LibraryConversionPage(current.value, {}, {}, {}, {})
        } }
        val working = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Working")
        val progress = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)
        val buttons = mapOf(
            ConversionOperation.Save to "Save changes",
            ConversionOperation.Clear to "Clear finished activity",
            ConversionOperation.Retry to "Retry stopped conversions",
        )
        for ((operation, label) in buttons) {
            current.value = saved.copy(busy = true, operation = operation)
            compose.onNodeWithText(label).performScrollTo().assert(working)
            compose.onAllNodes(working).assertCountEquals(1)
            compose.onAllNodes(progress, useUnmergedTree = true).assertCountEquals(1)
            buttons.values.forEach { compose.onNodeWithText(it).assertIsNotEnabled() }
        }
        current.value = saved
        compose.onAllNodes(working).assertCountEquals(0)
        compose.onAllNodes(progress, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w320dp-h600dp-mdpi")
    fun saveFailureReturnsToTheDraftAndRequiresConfirmationAgain() {
        val view = LibraryConversion()
        val draft = ConversionUi(view, view.policy.copy(enabled = true))
        val current = mutableStateOf(draft)
        var saves = 0
        lateinit var input: InputModeManager
        compose.setContent { PopcornTheme {
            input = LocalInputModeManager.current
            LibraryConversionPage(current.value, {}, { saves++; current.value = draft.copy(busy = true) }, {}, {})
        } }
        val save = compose.onNodeWithText("Save changes")
        save.performScrollTo().performClick()
        compose.onNodeWithText("Turn on").performClick()
        save.assertIsNotEnabled()
        compose.onNodeWithText("Automatic conversion").performScrollTo().assertIsOn()
        compose.runOnIdle {
            input.requestInputMode(InputMode.Keyboard)
            current.value = draft.copy(error = "Could not save.")
        }
        compose.onNodeWithText("Could not save.").assertIsDisplayed().assertIsFocused()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        save.assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(1, saves)
    }

    @Test
    @Config(qualifiers = "w320dp-h600dp-mdpi")
    fun activityFailuresRevealTheCorrectActionWithoutScrollingByHand() {
        val view = LibraryConversion(policy = ConversionPolicy(enabled = true),
            jobs = List(10) { ConversionJob("$it", title = "Sample $it", state = "failed") })
        val saved = ConversionUi(view, view.policy)
        val current = mutableStateOf(saved)
        compose.setContent { PopcornTheme {
            LibraryConversionPage(current.value, {}, {}, {}, {})
        } }
        for ((operation, label) in listOf(
            ConversionOperation.Retry to "Retry stopped conversions",
            ConversionOperation.Clear to "Clear finished activity",
        )) {
            current.value = saved.copy(busy = true, operation = operation)
            compose.onNodeWithText("Automatic conversion").performScrollTo()
            current.value = current.value.copy(busy = false, error = "Server unavailable.")
            compose.onNodeWithText("Server unavailable.").assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            compose.onNodeWithText(label).assertIsDisplayed().assertIsEnabled()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h600dp-mdpi")
    fun failedRefreshThenConflictFocusesEachWarningWithoutDiscardingTheDraft() {
        val view = LibraryConversion()
        val draft = ConversionUi(view, view.policy.copy(enabled = true))
        val current = mutableStateOf(draft)
        var accepted = 0
        lateinit var input: InputModeManager
        compose.setContent { PopcornTheme {
            input = LocalInputModeManager.current
            LibraryConversionPage(current.value, {}, {}, {}, {},
                onReload = { current.value = draft.copy(conflict = true) }, onUseLatest = { accepted++ })
        } }
        compose.onNodeWithText("Save changes").performScrollTo()
        compose.runOnIdle {
            input.requestInputMode(InputMode.Keyboard)
            current.value = draft.copy(loadError = "Offline", conflict = true)
        }
        compose.onNodeWithText("Showing the last update. Offline").assertIsDisplayed().assertIsFocused()
        compose.onNodeWithText("Try again").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("These settings changed", substring = true).assertIsDisplayed().assertIsFocused()
        compose.onNodeWithText("Load latest settings").assertIsDisplayed().assertIsNotFocused()
        compose.onNodeWithText("Save changes").assertIsNotEnabled()
        assertEquals(0, accepted)
    }

    @Test fun clearRequiresConfirmationForTheReviewedLibraryAndNeverSavesTheDraft() {
        var clears = 0
        var saves = 0
        val policy = ConversionPolicy(enabled = true)
        val view = LibraryConversion(libraryName = "Sample library", policy = policy,
            jobs = listOf(ConversionJob("one", title = "Synthetic video", state = "complete")))
        val current = mutableStateOf(view)
        compose.setContent { PopcornTheme {
            LibraryConversionPage(ConversionUi(current.value, policy.copy(quality = "small")), {}, { saves++ }, {}, {}, onClearActivity = { clears++ })
        } }
        val clear = compose.onNodeWithText("Clear finished activity")
        clear.performScrollTo().performClick()
        compose.onNodeWithText("Hides finished entries in Sample library.", substring = true).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        clear.performClick()
        current.value = view.copy(libraryName = "Renamed")
        compose.onNodeWithText("Clear activity").assertDoesNotExist()
        assertEquals(0, clears)
        clear.performClick()
        current.value = current.value.copy(pending = 3)
        compose.onNodeWithText("Clear activity").performClick()
        assertEquals(1, clears)
        assertEquals(0, saves)
        current.value = view.copy(jobs = listOf(view.jobs.single().copy(state = "encoding")))
        clear.assertIsNotEnabled()
    }
    @Test fun clearingDoesNotRemoveTheAbilityToRetryHiddenFailures() {
        val policy = ConversionPolicy(enabled = true)
        val view = LibraryConversion(policy = policy, retryable = 2)
        compose.setContent { PopcornTheme {
            LibraryConversionPage(ConversionUi(view, policy), {}, {}, {}, {})
        } }
        compose.onNodeWithText("Clear finished activity").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Retry stopped conversions").performScrollTo().assertIsEnabled()
    }

    @Test fun theDetailedEditorAlsoConfirmsReplacementBeforeSaving() {
        var saves = 0
        val view = LibraryConversion(policy = ConversionPolicy(enabled = false))
        compose.setContent { PopcornTheme {
            LibraryConversionPage(ConversionUi(view, view.policy.copy(enabled = true)), {}, { saves++ }, {}, {}, name = "Movies")
        } }
        compose.onNodeWithText("Save changes").performScrollTo().performClick()
        compose.onNodeWithText("You can’t undo replacements.", substring = true).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(0, saves)
        compose.onNodeWithText("Save changes").performClick()
        compose.onNodeWithText("Turn on").performClick()
        assertEquals(1, saves)
    }

    @Test fun confirmationUsesTheReviewedLibraryNameAndExpiresWithItsToken() {
        val view = LibraryConversion(libraryName = "Reviewed", policyToken = "a".repeat(64))
        val current = androidx.compose.runtime.mutableStateOf(view)
        var saves = 0
        compose.setContent { PopcornTheme {
            LibraryConversionPage(ConversionUi(current.value, view.policy.copy(enabled = true)), {}, { saves++ }, {}, {}, name = "Old")
        } }
        compose.onNodeWithText("Save changes").performScrollTo().performClick()
        compose.onNodeWithText("replaces originals in Reviewed", substring = true).assertExists()
        current.value = view.copy(policyToken = "b".repeat(64))
        compose.onNodeWithText("Turn on").assertDoesNotExist()
        assertEquals(0, saves)
    }

    @Test fun retryRequiresTheVisibleSettingsToMatchTheSavedEnabledPolicy() {
        val policy = ConversionPolicy(enabled = true)
        val view = LibraryConversion(policy = policy, retryable = 1)
        val saved = ConversionUi(view, policy)
        val current = androidx.compose.runtime.mutableStateOf(saved)
        var retries = 0
        compose.setContent { PopcornTheme {
            LibraryConversionPage(current.value, {}, {}, { retries++ }, {}, name = "Movies",
                onUseLatest = { current.value = saved })
        } }
        val retry = compose.onNodeWithText("Retry stopped conversions")
        for (state in listOf(
            saved.copy(draft = policy.copy(enabled = false)),
            saved.copy(draft = policy.copy(quality = "small")),
            saved.copy(conflict = true), saved.copy(loadError = "Offline"), saved.copy(busy = true),
            saved.copy(draft = policy.copy(enabled = false), view = view.copy(policy = policy.copy(enabled = false))),
        )) {
            current.value = state
            retry.performScrollTo().assertIsNotEnabled()
        }
        current.value = saved.copy(draft = policy.copy(enabled = false))
        compose.onNodeWithText("Undo changes").performScrollTo().performClick()
        assertEquals(0, retries)
        retry.performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, retries)
    }
}
