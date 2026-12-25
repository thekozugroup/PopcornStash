package com.thekozugroup.popcornstash.feature.downloads

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thekozugroup.popcornstash.data.api.TorrentFile
import com.thekozugroup.popcornstash.data.api.TorrentFileKind
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class TorrentFilesSheetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val files = listOf(
        TorrentFile(4, "Film.mkv", 8_000_000_000L, TorrentFileKind.Video, true),
        TorrentFile(8, "English.srt", 54_000, TorrentFileKind.Subtitle, false),
    )
    private val shown = mutableStateOf(TorrentFilesState(DownloadsSamples.downloading, loading = false, ready = true, files = files, selected = setOf(4)))
    private val calls = mutableListOf<String>()

    private lateinit var inputMode: InputModeManager

    private var ring = 0
    private var gap = 0
    private fun show(dark: Boolean = false, onFilter: () -> Set<Int>? = { calls += "filter"; null }) {
        compose.setContent {
            inputMode = LocalInputModeManager.current
            PopcornTheme(darkTheme = dark, reduceMotion = true) {
                ring = Popcorn.colors.focus.toArgb()
                gap = Popcorn.colors.onAccent.toArgb()
                TorrentFilesContent(
                    shown.value,
                    onToggle = { index ->
                        val state = shown.value
                        shown.value = state.copy(selected = if (index in state.selected) state.selected - index else state.selected + index)
                    },
                    onSave = { calls += "save" },
                    onCancel = { calls += "cancel" },
                    onRetry = { calls += "retry" },
                    onFilter = onFilter,
                    onSkip = { calls += "skip ${it.index} ${it.path}" },
                    onFinish = { calls += "finish selected=${it.selected.sorted()} complete=${it.completed.sorted()}" },
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h700dp-mdpi")
    fun selectedUnitHasAContrastingFocusGapInLight() = checkSelectedFocus(false)

    @Test
    @Config(qualifiers = "w360dp-h700dp-mdpi")
    fun selectedUnitHasAContrastingFocusGapInDark() = checkSelectedFocus(true)

    private fun checkSelectedFocus(dark: Boolean) {
        show(dark)
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        val selected = compose.onNodeWithText("MB")
        selected.performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
        val pixels = selected.captureToImage().toPixelMap()
        val x = pixels.width / 2
        val y = pixels.height / 2
        for (edge in listOf<(Int) -> Int>(
            { pixels[x, it].toArgb() }, { pixels[x, pixels.height - 1 - it].toArgb() },
            { pixels[it, y].toArgb() }, { pixels[pixels.width - 1 - it, y].toArgb() },
        )) {
            assertEquals(ring, edge(0))
            assertEquals(ring, edge(1))
            assertEquals(gap, edge(2))
        }
    }

    @Test
    fun savedChoicesAreVisibleAndSubtitlesAreFullyOptional() {
        show()
        compose.onNodeWithTag("torrent file list").performScrollToKey(4)
        compose.onNodeWithTag("torrent file 4").assertIsOn()
        compose.onNodeWithTag("torrent file 8").assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText("Save").assertIsEnabled()
        compose.onNodeWithTag("torrent file 8").performClick().assertIsOff()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithTag("torrent file 4").performClick()
        compose.onNodeWithText("Select at least one file.").assertExists()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithTag("torrent file 8").performClick()
        compose.onNodeWithText("Save").assertIsEnabled().performClick()
        assertEquals(listOf("save"), calls)
    }

    @Test
    fun savedNameFiltersOpenWhenTheManifestArrives() {
        val manifest = shown.value
        shown.value = manifest.copy(loading = true, ready = false, files = emptyList())
        show()
        compose.runOnIdle {
            shown.value = manifest.copy(draft = TorrentRuleDraft(enabled = true, include = "Film"))
        }
        compose.onNodeWithText("Name contains").assertExists()
        compose.onNodeWithText("Matches file and folder names.", substring = true).assertExists()
        compose.onNodeWithText("Hide name filters").performScrollTo().performClick()
        compose.onNodeWithText("Name contains").assertDoesNotExist()
        compose.runOnIdle { shown.value = shown.value.copy(refreshing = true) }
        compose.onNodeWithText("Name contains").assertDoesNotExist()
        compose.onNodeWithText("Name filters").assertExists()
        compose.onNodeWithText("Names · 1 included").performScrollTo().assertIsDisplayed()
        assertEquals(setOf(4), shown.value.selected)
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    fun compactFilterShowsExclusions() {
        shown.value = shown.value.copy(draft = TorrentRuleDraft(enabled = true, include = "clip", exclude = "sample, , trailer"))
        show()
        val filter = compose.onNodeWithText("Filter")
        val cue = compose.onNodeWithText("Names · 1 included, 2 excluded")
        filter.performScrollTo().assertIsDisplayed()
        cue.assertIsDisplayed()
        compose.onNodeWithText("Hide rules").performScrollTo().performClick()
        filter.performScrollTo().assertIsDisplayed()
        cue.assertIsDisplayed()
        compose.runOnIdle { shown.value = shown.value.copy(draft = TorrentRuleDraft(exclude = "trailer")) }
        compose.onNodeWithText("Names · 1 excluded").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun metadataWaitingOffersRetryAndCancelWithoutSaving() {
        shown.value = shown.value.copy(ready = false, files = emptyList(), selected = emptySet())
        show()
        compose.onNodeWithText("Check again").performClick()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("retry", "cancel"), calls)
    }

    @Test
    fun filteringDoesNotLeaveKeyboardFocusBehindAnEmptySearch() {
        shown.value = shown.value.copy(reviewRequired = true)
        show { setOf(4) }
        compose.onNodeWithText("Find files").performScrollTo().performTextInput("missing")
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("Filter").performScrollTo()
            .performSemanticsAction(SemanticsActions.RequestFocus).performClick()
        compose.onNodeWithContentDescription("Find files").assertIsDisplayed().assertIsFocused()
        compose.onNodeWithText("No matching files.").assertIsDisplayed()
    }

    @Test
    fun applyingFilterWithAKeyboardFocusesTheFirstMatchEvenWhenOffscreen() {
        val many = (1..99).map { TorrentFile(it, "Part $it.mkv", 1000, TorrentFileKind.Video, it == 1) }
        shown.value = shown.value.copy(files = many, reviewRequired = true, selected = setOf(1))
        show {
            setOf(83, 92).also { shown.value = shown.value.copy(selected = it) }
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("Filter").performScrollTo()
            .performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused().performClick()
        compose.onNodeWithTag("torrent file 83").assertIsDisplayed().assertIsFocused().assertIsOn()
            .performClick().assertIsOff().assertIsFocused()
    }

    @Test @Config(qualifiers = "w640dp-h320dp-land-xxhdpi", fontScale = 2.0f)
    fun shortReviewKeepsTheChangingCountAndStartVisibleAtTheLastFile() {
        val many = (1..99).map { TorrentFile(it, "Part $it.mkv", 1000, TorrentFileKind.Video, true) }
        shown.value = shown.value.copy(files = many, reviewRequired = true, selected = many.map { it.index }.toSet())
        show()
        compose.onNodeWithTag("torrent file list").performScrollToKey(99)
        compose.onNodeWithContentDescription("99 of 99 selected").assertIsDisplayed()
        compose.onNodeWithTag("torrent file 99").assertIsDisplayed().performClick().assertIsOff()
        compose.onNodeWithContentDescription("98 of 99 selected").assertIsDisplayed()
        compose.onNodeWithText("Start download").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun aLargeManifestScrollsToTheLastFileAndKeepsSaveVisible() {
        val many = (0..499).map { TorrentFile(it * 3, "Episode $it.mkv", 1000, TorrentFileKind.Video, true) }
        shown.value = shown.value.copy(files = many, selected = many.map { it.index }.toSet())
        show()
        compose.onNodeWithTag("torrent file list").performScrollToKey(1497)
        compose.onNodeWithTag("torrent file 1497").performClick().assertIsOff()
        compose.onNodeWithText("Save").assertIsEnabled().performClick()
        assertEquals(listOf("save"), calls)
    }

    @Test
    fun aSaveFailureFromTheEndOfTheListRevealsRecovery() {
        val many = (0..90).map { TorrentFile(it, "Part $it.mkv", 1000, TorrentFileKind.Video, true) }
        shown.value = shown.value.copy(files = many, selected = setOf(4))
        show()
        compose.onNodeWithTag("torrent file list").performScrollToKey(90)
        compose.onNodeWithText("Save").performClick()
        compose.runOnIdle { shown.value = shown.value.copy(error = "Could not save changes.") }
        compose.onNodeWithText("Could not save changes.").assertIsDisplayed()
        compose.onNodeWithText("Refresh files").assertIsDisplayed().performClick()
        assertEquals(listOf("save", "retry"), calls)
    }

    @Test
    fun staleReviewMovesKeyboardFocusFromSearchToRecovery() {
        shown.value = shown.value.copy(reviewRequired = true, selected = setOf(4, 8))
        show()
        compose.onNodeWithTag("torrent file list").performScrollToKey("find")
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        val search = compose.onNodeWithText("Find files")
        search.performSemanticsAction(SemanticsActions.RequestFocus)
        search.assertIsFocused()
        compose.runOnIdle {
            shown.value = shown.value.copy(needsRefresh = true, requiresReopen = true, error = "The file selection changed.")
        }
        compose.onNodeWithText("The file selection changed.").assertIsDisplayed()
        compose.onNodeWithText("Discard and reopen").assertIsDisplayed().assertIsFocused()
    }

    @Test
    fun aSaveInProgressLocksChoicesAndCancel() {
        shown.value = shown.value.copy(operation = TorrentFilesOperation.Submit)
        show()
        compose.onNodeWithTag("torrent file list").performScrollToKey(4)
        compose.onNodeWithTag("torrent file 4").assertIsNotEnabled()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").assertIsNotEnabled()
    }

    private fun showActiveFiles() {
        val active = listOf(
            files[0].copy(verifiedBytes = files[0].size, complete = true),
            files[1].copy(selected = true, verifiedBytes = 27_000, complete = false),
        )
        shown.value = shown.value.copy(files = active, selected = setOf(4, 8))
        show()
    }

    @Test
    fun activeFilePathExpandsAndCollapsesWithoutSkipping() {
        val path = "Synthetic/".repeat(14) + "chapter.mkv"
        val active = files[0].copy(path = path, selected = true, verifiedBytes = 1, complete = false)
        shown.value = shown.value.copy(files = listOf(active, files[1].copy(selected = true)), selected = setOf(4, 8))
        show()
        fun layout(): TextLayoutResult {
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(path, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            return results.single()
        }
        assertEquals(2, layout().lineCount)
        compose.onNodeWithText("Show full path").performClick()
        assertTrue(layout().lineCount > 2)
        assertFalse(layout().hasVisualOverflow)
        compose.onNodeWithText("Collapse path").performClick()
        assertEquals(2, layout().lineCount)
        compose.onNodeWithContentDescription("Skip $path").assertIsEnabled()
        assertTrue(calls.isEmpty())
    }

    @Test
    fun skipShowsTheCompletePathAndRefusesAReplacementAtTheSameIndex() {
        val prefix = "Synthetic/".repeat(12) + "episode".repeat(10)
        val active = files.mapIndexed { index, file ->
            file.copy(path = "$prefix-$index.mkv", selected = true, verifiedBytes = 1, complete = false)
        }
        shown.value = shown.value.copy(files = active, selected = setOf(4, 8))
        show()
        compose.onNodeWithContentDescription("Skip ${active[1].path}").performClick()
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText(active[1].path) and hasAnyAncestor(isDialog()))
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val path = layouts.single()
        assertTrue(path.lineCount > 2)
        assertFalse(path.hasVisualOverflow)
        compose.runOnIdle {
            shown.value = shown.value.copy(files = listOf(active[0], active[1].copy(path = "$prefix-2.mkv")))
        }
        compose.onNodeWithText("Skip file").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(calls.isEmpty())
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 2.0f)
    fun largeTextKeepsSizeRulesDirectAndSeparatesSelectionFromPendingChanges() {
        shown.value = shown.value.copy(reviewRequired = true)
        show()
        compose.onNodeWithText("Min").assertIsDisplayed()
        compose.onNodeWithText("Max").assertIsDisplayed()
        compose.onNodeWithText("Filter").assertIsDisplayed()
        compose.onNodeWithText("Find files").assertIsDisplayed()
        compose.onNodeWithTag("torrent file 4").assertIsDisplayed().assertIsOn()
        compose.onNodeWithText("More rules").performClick()
        compose.onNodeWithText("Match file types").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Name excludes").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { shown.value = shown.value.copy(filtersBeforeEdit = initialFilters, draft = TorrentRuleDraft(minimum = "1")) }
        compose.onNodeWithText("Tap Filter to update selection.").assertIsDisplayed()
        compose.onNodeWithText("Start download").assertIsNotEnabled()
        compose.onNodeWithTag("torrent file list").performScrollToKey(4)
        compose.onNodeWithTag("torrent file 4").assertIsOn()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xxhdpi", fontScale = 2.0f)
    fun narrowFilterKeepsTypeScopeAndFocusVisible() = checkFilterFocus()

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-xxhdpi", fontScale = 2.0f)
    fun landscapeFilterKeepsTypeScopeAndFocusVisible() = checkFilterFocus()

    private val initialFilters = TorrentFilesState.FilterSnapshot(TorrentRuleDraft(enabled = true), shown.value.types.toSet())

    private fun checkFilterFocus() {
        shown.value = shown.value.copy(reviewRequired = true, filtersBeforeEdit = initialFilters,
            types = listOf(TorrentFileKind.Video, TorrentFileKind.Subtitle, TorrentFileKind.Other))
        show()
        compose.onNodeWithTag("torrent file list").performScrollToKey("filters")
        // Material buttons accept focus when navigating by keyboard.
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        val filter = compose.onNodeWithText("Filter")
        filter.performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
        filter.assertIsFocused().assertIsDisplayed()
        compose.onNodeWithText("Types · Videos, Subtitles, Other files").assertIsDisplayed()
        compose.onNodeWithText("More rules").assertIsDisplayed()
        compose.onNodeWithText("Start download").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        filter.performClick()
        filter.assertIsFocused()
        assertEquals(listOf("filter"), calls)
    }

    @Test
    fun progressAndSkipNameEachFileAndCancelPreservesTheSelection() {
        showActiveFiles()
        compose.onNodeWithText("50%", substring = true).assertExists()
        val skip = compose.onNodeWithContentDescription("Skip ${files[1].path}")
        skip.performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<String>(), calls)
        skip.performClick()
        compose.onNodeWithText("Skip file").performClick()
        assertEquals(listOf("skip 8 ${files[1].path}"), calls)
    }

    @Test
    fun finishConfirmsFileLossBeforeSendingAndEditSelectionRestoresFilters() {
        showActiveFiles()
        compose.onNodeWithText("Refresh").performClick()
        compose.onNodeWithText("Finish completed").performClick()
        compose.onNodeWithText("Skipped and unfinished files will be discarded.", substring = true).assertExists()
        compose.onNode(hasText("Finish completed") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf("retry", "finish selected=[4, 8] complete=[4]"), calls)
        compose.onNodeWithText("Edit selection").performClick()
        compose.onNodeWithText("Match file types").assertExists()
        compose.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun newCompletionWhileConfirmingPreservesTheDisplayedReview() {
        showActiveFiles()
        compose.onNodeWithText("Finish completed").performClick()
        compose.runOnIdle {
            val state = shown.value
            shown.value = state.copy(files = state.files.map { it.copy(verifiedBytes = it.size, complete = true) })
        }
        compose.onNodeWithText("1 of 2 selected files verified", substring = true).assertExists()
        compose.onNode(hasText("Finish completed") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf("finish selected=[4, 8] complete=[4]"), calls)
    }

    @Test
    fun aChangedManifestDismissesAnOpenFinishConfirmation() {
        showActiveFiles()
        compose.onNodeWithText("Finish completed").performClick()
        compose.runOnIdle {
            shown.value = shown.value.copy(files = shown.value.files.map { it.copy(verifiedBytes = 0, complete = false) })
        }
        compose.onNodeWithText("Finish completed files?").assertDoesNotExist()
        compose.onNodeWithText("Finish completed").assertDoesNotExist()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun swappingAnUnfinishedFileDismissesConfirmationEvenWithIdenticalCounts() {
        showActiveFiles()
        compose.onNodeWithText("Finish completed").performClick()
        compose.runOnIdle {
            val current = shown.value
            shown.value = current.copy(files = listOf(current.files[0], current.files[1].copy(index = 12)), selected = setOf(4, 12))
        }
        compose.onNodeWithText("Finish completed files?").assertDoesNotExist()
        compose.onNodeWithText("Finish completed").assertIsEnabled()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun unknownProgressHidesDestructiveActionsForThatFile() {
        showActiveFiles()
        compose.runOnIdle {
            val current = shown.value
            shown.value = current.copy(files = listOf(current.files[0], current.files[1].copy(verifiedBytes = null)))
        }
        compose.onNodeWithContentDescription("Skip ${files[0].path}").assertDoesNotExist()
        compose.onNodeWithContentDescription("Skip ${files[1].path}").assertDoesNotExist()
        compose.onNodeWithText("Finish completed").assertDoesNotExist()
    }
}
