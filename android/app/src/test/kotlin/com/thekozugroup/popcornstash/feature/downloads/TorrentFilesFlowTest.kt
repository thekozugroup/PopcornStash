package com.thekozugroup.popcornstash.feature.downloads

import androidx.activity.ComponentActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thekozugroup.popcornstash.data.api.ApiException
import com.thekozugroup.popcornstash.data.api.TorrentFile
import com.thekozugroup.popcornstash.data.api.TorrentFileKind
import com.thekozugroup.popcornstash.data.api.TorrentFiles
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Drives the Downloads row, live sheet and controller against a synthetic in-memory manifest. */
@RunWith(AndroidJUnit4::class)
class TorrentFilesFlowTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun refreshOrDiscardStaleReview() {
        val files = listOf(
            TorrentFile(4, "clip.mkv", 1000, TorrentFileKind.Video, true),
            TorrentFile(8, "subtitle.srt", 100, TorrentFileKind.Subtitle, false),
        )
        var manifest = TorrentFiles(true, files, reviewRequired = true)
        compose.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                TorrentFilesController({ manifest }, { _, _ -> error("Unexpected write") }, scope)
            }
            LaunchedEffect(controller) { controller.open(DownloadsSamples.downloading) }
            PopcornTheme(darkTheme = false, reduceMotion = true) { TorrentFilesDialog(controller) }
        }
        val list = compose.onNodeWithTag("torrent file list")
        val subtitle = compose.onNodeWithTag("torrent file 8")
        list.performScrollToKey(8)
        subtitle.performClick().assertIsOn()
        compose.runOnIdle { manifest = TorrentFiles(false) }
        val start = compose.onNodeWithText("Start download")
        start.performClick().assertIsNotEnabled()
        compose.runOnIdle { manifest = TorrentFiles(true, files, reviewRequired = true) }
        val refresh = compose.onNodeWithText("Refresh files")
        refresh.assertIsDisplayed().performClick()
        list.performScrollToKey(8)
        subtitle.assertIsOn()
        compose.runOnIdle { manifest = manifest.copy(files = files.map { it.copy(selected = false) }) }
        start.assertIsEnabled().performClick()
        compose.onNodeWithText("The file selection changed.", substring = true).assertIsDisplayed()
        refresh.assertDoesNotExist()
        compose.onNodeWithText("Discard and reopen").assertIsDisplayed().performClick()
        list.performScrollToKey(8)
        subtitle.assertIsOff()
        compose.onNodeWithTag("torrent file 4").assertIsOff()
        start.assertIsNotEnabled()
    }

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun reviewToFinishOnPhone() = exerciseTransfer()

    @Test @Config(qualifiers = "w800dp-h1100dp-xhdpi")
    fun reviewToFinishOnTablet() = exerciseTransfer()

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun dismissProtectsFiltersAndManualChoices() {
        showCompactReview()
        val dialog = isDialog() and hasAnyDescendant(hasText("Discard changes?"))
        val cancelDiscard = compose.onNode(hasText("Cancel") and hasAnyAncestor(dialog))
        val min = compose.onNodeWithText("Min")
        min.performTextInput("7")
        compose.onNodeWithText("Cancel").performClick()
        cancelDiscard.assertIsDisplayed().performClick()
        compose.onNodeWithText("7").assertExists()
        compose.onNodeWithText("Discard filter changes").performScrollTo().performClick()
        compose.onNodeWithTag("torrent file list").performScrollToKey(8)
        val audio = compose.onNodeWithTag("torrent file 8")
        audio.performClick().assertIsOn()
        compose.onNodeWithTag("torrent files").performSemanticsAction(SemanticsActions.Dismiss)
        cancelDiscard.performClick()
        audio.assertIsOn()
        compose.onNodeWithTag("torrent file list").performScrollToKey("find")
        compose.onNodeWithText("Find files").performSemanticsAction(SemanticsActions.RequestFocus)
            .performKeyInput { pressKey(Key.Escape) }
        compose.onNodeWithText("Discard").performClick()
        compose.onNodeWithTag("torrent files").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun unchangedFilterKeepsSkipAndFinishAvailable() {
        val files = listOf(
            TorrentFile(4, "clip.mkv", 8_000_000, TorrentFileKind.Video, true, 8_000_000, true),
            TorrentFile(8, "part.mkv", 4_000_000, TorrentFileKind.Video, true, 100, false),
        )
        compose.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                TorrentFilesController({ TorrentFiles(true, files) }, { _, _ -> error("Unexpected write") }, scope)
            }
            LaunchedEffect(controller) { controller.open(DownloadsSamples.downloading) }
            PopcornTheme(darkTheme = false, reduceMotion = true) { TorrentFilesDialog(controller) }
        }
        compose.onNodeWithText("Edit selection").performClick()
        compose.onNodeWithText("Min").performScrollTo().performTextInput("1")
        compose.onNodeWithText("Filter").performScrollTo().performClick()
        compose.onNodeWithText("Selection unchanged").assertIsDisplayed()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        val list = compose.onNodeWithTag("torrent file list")
        list.performScrollToKey("filters")
        compose.onNodeWithText("Back to progress").performScrollTo().performClick()
        compose.onNodeWithText("Finish completed").performScrollTo().assertIsEnabled()
        list.performScrollToKey(8)
        compose.onNodeWithContentDescription("Skip part.mkv").performScrollTo().assertIsEnabled()
        list.performScrollToKey("filters")
        compose.onNodeWithText("Edit selection").performScrollTo().performClick()
        list.performScrollToKey("find")
        compose.onNodeWithText("Reset filters").performScrollTo().performClick()
        compose.onNodeWithText("Selection unchanged").assertDoesNotExist()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("torrent files").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun progressPreservesDraftAcrossFailedSaveAndRefresh() {
        val files = listOf(
            TorrentFile(4, "clip.mkv", 8_000_000, TorrentFileKind.Video, true, 100, false),
            TorrentFile(8, "audio.flac", 4_000_000, TorrentFileKind.Other, false, 0, false),
        )
        val writes = mutableListOf<List<Int>>()
        compose.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                TorrentFilesController({ TorrentFiles(true, files) }, { _, selection ->
                    writes += selection.indices
                    if (writes.size == 1) throw ApiException.network()
                }, scope)
            }
            LaunchedEffect(controller) { controller.open(DownloadsSamples.downloading) }
            PopcornTheme(darkTheme = false, reduceMotion = true) { TorrentFilesDialog(controller) }
        }
        compose.onNodeWithText("Edit selection").performClick()
        compose.onNodeWithText("Min").performTextInput("5")
        compose.onNodeWithText("Filter").performScrollTo().performClick()
        val list = compose.onNodeWithTag("torrent file list")
        list.performScrollToKey("find")
        compose.onNodeWithText("Find files").performTextInput("audio")
        val audio = compose.onNodeWithTag("torrent file 8")
        audio.performScrollTo().performClick().assertIsOn()
        val save = compose.onNodeWithText("Save")
        save.performClick().assertIsNotEnabled()
        compose.onNodeWithText("Back to progress").performScrollTo().performClick()
        compose.onNodeWithText("Refresh files").performClick()
        compose.onNodeWithText("1/2 selected", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Skipped", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Discard changes?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Resume editing").performClick()
        compose.onNodeWithText("5").assertExists()
        list.performScrollToKey("find")
        compose.onNodeWithText("audio").assertExists()
        audio.assertIsOn()
        save.assertIsEnabled().performClick()
        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
        compose.onNodeWithTag("torrent files").assertDoesNotExist()
        assertEquals(listOf(listOf(4, 8), listOf(4, 8)), writes)
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    fun discardKeepsManualChoicesAndReleasesFilterFocus() {
        showCompactReview()
        val discard = compose.onNodeWithText("Discard filter changes")
        val start = compose.onNodeWithText("Start download")
        val audio = compose.onNodeWithTag("torrent file 8")
        val min = compose.onNodeWithText("Min")
        discard.assertDoesNotExist()
        min.performTextInput("10")
        compose.onNodeWithText("Choose Filter or discard changes.").assertIsDisplayed()
        compose.onNodeWithTag("torrent file list").performScrollToKey(8)
        audio.performScrollTo().performClick().assertIsOn()
        start.assertIsNotEnabled()
        min.performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
        min.assertIsFocused()
        discard.performScrollTo().assertIsDisplayed().performClick()
        discard.assertDoesNotExist()
        min.assertIsNotFocused()
        start.assertIsEnabled()
        audio.performScrollTo().assertIsOn()
        compose.onNodeWithTag("torrent file 4").assertIsOn()
    }

    private fun showCompactReview() {
        val files = listOf(
            TorrentFile(4, "clip.mkv", 8_000_000, TorrentFileKind.Video, true),
            TorrentFile(8, "audio.flac", 4_000_000, TorrentFileKind.Other, false),
        )
        compose.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                TorrentFilesController({ TorrentFiles(true, files, reviewRequired = true) },
                    { _, _ -> error("Filtering must stay local") }, scope)
            }
            LaunchedEffect(controller) { controller.open(DownloadsSamples.downloading) }
            PopcornTheme(darkTheme = false, reduceMotion = true) { TorrentFilesDialog(controller) }
        }
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    fun compactFilterShowsWhichTypesWillReplaceManualChoices() {
        showCompactReview()
        val audio = compose.onNodeWithTag("torrent file 8")
        audio.performScrollTo().performClick().assertIsOn()
        compose.onNodeWithText("Min").performScrollTo().performTextInput("1")
        val filter = compose.onNodeWithText("Filter")
        filter.performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Types · Videos, Subtitles").assertIsDisplayed()
        filter.performClick()
        audio.performScrollTo().assertIsOff()
        compose.onNodeWithTag("torrent file 4").assertIsOn()

        compose.onNodeWithText("More rules").performScrollTo().performClick()
        compose.onNodeWithText("Other files").performScrollTo().performClick()
        compose.onNodeWithText("Hide rules").performScrollTo().performClick()
        filter.performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Types · Videos, Subtitles, Other files").assertIsDisplayed()
        filter.performClick()
        audio.performScrollTo().assertIsOn()

        compose.onNodeWithText("More rules").performScrollTo().performClick()
        for (type in listOf("Videos", "Subtitles", "Other files")) {
            compose.onNodeWithText(type).performScrollTo().performClick()
        }
        filter.performScrollTo()
        compose.onNodeWithText("No file types selected. Filter will clear all choices.").assertIsDisplayed()
        compose.onNodeWithText("Start download").assertIsNotEnabled()
        filter.performClick()
        audio.assertIsDisplayed().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText("Start download").assertIsEnabled()
    }

    @Test @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    fun onlySuccessfulFilterRevealsTheFirstMatch() {
        val files = (1..50).map { TorrentFile(it, "clip-$it.mkv", it * 1_000_000L, TorrentFileKind.Video, it == 1) }
        compose.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                TorrentFilesController({ TorrentFiles(true, files, reviewRequired = true) },
                    { _, _ -> error("Filtering must stay local") }, scope)
            }
            LaunchedEffect(controller) { controller.open(DownloadsSamples.downloading) }
            PopcornTheme(darkTheme = false, reduceMotion = true) { TorrentFilesDialog(controller) }
        }
        val min = compose.onNodeWithText("Min")
        val filter = compose.onNodeWithText("Filter")
        min.performTextInput("4e1")
        filter.performScrollTo().performClick()
        compose.onNodeWithText("without thousands separators", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Start download").assertIsNotEnabled()
        min.performScrollTo().performTextReplacement("39,5")
        compose.onNodeWithText("Start download").assertIsNotEnabled()
        filter.performScrollTo().performClick()
        compose.onNodeWithTag("torrent file 40").assertIsDisplayed().assertIsOn().performClick().assertIsOff()
    }

    private fun exerciseTransfer() {
        val writes = mutableListOf<String>()
        val skipResponse = CompletableDeferred<Unit>()
        val finishResponse = CompletableDeferred<Unit>()
        val download = DownloadsSamples.downloading.copy(name = "Synthetic transfer")
        val files = listOf(
            TorrentFile(4, "clip-a.mkv", 1000, TorrentFileKind.Video, true),
            TorrentFile(8, "captions.srt", 100, TorrentFileKind.Subtitle, true),
            TorrentFile(12, "clip-b.mkv", 1000, TorrentFileKind.Video, false),
        )
        compose.setContent {
            val scope = rememberCoroutineScope()
            var manifest by remember { mutableStateOf(TorrentFiles(true, files, reviewRequired = true)) }
            val controller = remember {
                TorrentFilesController(
                    load = { manifest },
                    save = { _, _ -> error("Unexpected selection replacement") },
                    scope = scope,
                    start = { _, selection ->
                        val indices = selection.indices
                        assertEquals(listOf(4, 8), selection.expectedSelected)
                        writes += "start $indices"
                        manifest = manifest.copy(reviewRequired = false, files = manifest.files.map {
                            it.copy(selected = it.index in indices, complete = it.index == 4,
                                verifiedBytes = if (it.index == 4) it.size else it.size / 2)
                        })
                    },
                    skip = { _, index ->
                        writes += "skip $index"
                        skipResponse.await()
                        manifest = manifest.copy(files = manifest.files.map { if (it.index == index) it.copy(selected = false) else it })
                    },
                    finish = { _, request ->
                        writes += "finish selected=${request.expectedSelected} complete=${request.expectedComplete}"
                        finishResponse.await()
                    },
                )
            }
            val row = download.copy(error = if (manifest.reviewRequired) "Ready to choose files." else null)
            PopcornTheme(darkTheme = false, reduceMotion = true) {
                DownloadRow(row, busy = false, onPauseOrResume = {}, onRemove = {}, onChooseFiles = { controller.open(row) })
                TorrentFilesDialog(controller)
            }
        }

        fun open(label: String) {
            compose.onNodeWithContentDescription("More for ${download.name}").performClick()
            compose.onNodeWithText(label).performClick()
        }
        compose.onNodeWithContentDescription("Review files for ${download.name}").performClick()
        compose.onNodeWithText("Review torrent").assertIsDisplayed()
        compose.onNodeWithText("Finish completed").assertDoesNotExist()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .performSemanticsAction(SemanticsActions.Dismiss)
        compose.onNodeWithTag("torrent files").assertDoesNotExist()
        assertEquals(emptyList<String>(), writes)

        open("Choose files")
        val list = compose.onNodeWithTag("torrent file list")
        list.performTouchInput { swipeUp(durationMillis = 70) }
        list.performTouchInput { swipeDown(durationMillis = 70) }
        compose.onNodeWithText("Review torrent").assertIsDisplayed()
        compose.onNodeWithText("Filter").performScrollTo().performClick()
        compose.onNodeWithText("Start download").performClick()
        compose.onNodeWithText("Torrent files").assertIsDisplayed()
        compose.onNodeWithText("Start download").assertDoesNotExist()
        assertEquals(listOf("start [4, 8, 12]"), writes)

        compose.onNodeWithText("100%", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Skip captions.srt").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithTag("torrent files").assertDoesNotExist()
        assertEquals(listOf("start [4, 8, 12]"), writes)

        open("Files and progress")
        compose.onNodeWithContentDescription("Skip captions.srt").performClick()
        compose.onNodeWithText("Skip file").performClick()
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        compose.onNodeWithText("Skipping file…").assertIsDisplayed().assert(polite)
        compose.onNodeWithText("Close").assertIsNotEnabled()
        compose.runOnIdle { skipResponse.complete(Unit) }
        compose.onNodeWithText("Skipping file…").assertDoesNotExist()
        compose.onNodeWithText("Skipped · 50%", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Finish completed").performClick()
        compose.onNodeWithText("1 of 2 selected files verified", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("start [4, 8, 12]", "skip 8"), writes)

        compose.onNodeWithText("Finish completed").performClick()
        val confirmation = isDialog() and hasAnyDescendant(hasText("Finish completed files?"))
        compose.onNode(hasText("Finish completed") and hasAnyAncestor(confirmation)).performClick()
        compose.onNodeWithText("Finishing completed files…").assertIsDisplayed().assert(polite)
        compose.onNodeWithText("Close").assertIsNotEnabled()
        compose.runOnIdle { finishResponse.complete(Unit) }
        compose.onNodeWithTag("torrent files").assertDoesNotExist()
        assertEquals(listOf("start [4, 8, 12]", "skip 8", "finish selected=[4, 12] complete=[4]"), writes)
    }
}
