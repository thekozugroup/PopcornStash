package com.thekozugroup.popcornstash.feature.downloads

import com.thekozugroup.popcornstash.testing.hasPlainText
import com.thekozugroup.popcornstash.testing.plain
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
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
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thekozugroup.popcornstash.data.api.Library
import com.thekozugroup.popcornstash.data.api.DownloadState
import com.thekozugroup.popcornstash.navigation.Tab
import com.thekozugroup.popcornstash.navigation.TabPage
import com.thekozugroup.popcornstash.testing.drawnTextColor
import com.thekozugroup.popcornstash.ui.theme.LightPopcornColors
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** What each control on the Downloads page does, and what it says to a screen reader. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class DownloadsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val s = DownloadsSamples
    private val calls = mutableListOf<String>()
    private val shown = mutableStateOf<DownloadsUiState?>(null)

    private val actions = DownloadsActions(
        onOpenVpnSettings = { calls += "vpn settings" },
        onPauseOrResume = { calls += "toggle ${it.id}" },
        onRetryDownload = { calls += "retry ${it.id}" },
        onChooseFiles = { calls += "review ${it.id}" },
        onAskRemove = { calls += "remove ${it.id}" },
        onConfirmRemove = { calls += "confirm remove" },
        onOpenAdd = { calls += "open add" },
        onManageInbox = { calls += "manage" },
        onAddText = { text ->
            calls += "text $text"
            shown.value = shown.value?.let { it.copy(add = it.add?.copy(text = text, fromClipboard = false)) }
        },
        onSubmitAdd = { calls += "add" },
        onCloseAdd = { shown.value = shown.value?.copy(add = null) },
        onChoose = { id, target -> calls += "choose $id ${target.name}" },
        onAccept = { calls += "accept ${it.item.id}" },
        onEdit = { calls += "edit ${it.item.id}" },
        onCloseEdit = { calls += "close edit" },
        onResolveDiscard = { edit, discard -> calls += "discard ${edit.itemId} $discard" },
        onIgnore = { calls += "ignore ${it.item.id}" },
        onAskAcceptAll = { calls += "accept all" },
        onStopUpload = { calls += "stop $it" },
        onOpenPlace = { calls += "open ${it.name}" },
    )

    private var started = false

    /** Shows [state]; a later call swaps the state on the same page (setContent runs once per test). */
    private fun show(state: DownloadsUiState) {
        shown.value = state
        if (!started) {
            started = true
            compose.setContent {
                PopcornTheme(darkTheme = false, reduceMotion = true) {
                    shown.value?.let { DownloadsPage(TabPage(Tab.Downloads, 120.dp, 0), it, actions, s.NOW) }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun scrollTo(key: String) {
        compose.onNodeWithTag("list Downloads").performScrollToKey(key)
        compose.waitForIdle()
    }

    @Test
    fun percentageAlignsWithTheNetworkIndicators() {
        show(s.content())
        val percent = compose.onNodeWithContentDescription("Progress: 64%").fetchSemanticsNode().boundsInRoot
        val speed = compose.onNodeWithContentDescription("Download speed: ${formatBytes(s.downloading.downBps)}/s").fetchSemanticsNode().boundsInRoot
        val name = compose.onNodeWithText(s.downloading.name).fetchSemanticsNode().boundsInRoot
        assertEquals(speed.center.y, percent.center.y, 0.5f)
        assertEquals(speed.height, percent.height, 0.5f)
        assertTrue(percent.top >= name.bottom)
    }

    private fun assertWrapsAtSeparators(layout: TextLayoutResult, name: String) {
        val rendered = layout.layoutInput.text.text
        assertEquals(name, plain(rendered))
        assertFalse(layout.hasVisualOverflow)
        assertTrue(layout.lineCount > 1)
        for (line in 1 until layout.lineCount) {
            val prefix = plain(rendered.take(layout.getLineStart(line)))
            assertTrue("Unexpected break after $prefix", prefix.last() in "._- ")
        }
    }

    @Test
    fun episodeIdentifierFitsBesideAlignedDownloadActions() {
        val file = s.downloading
        show(s.content().copy(inProgress = listOf(file), uploads = emptyList()))
        val results = mutableListOf<TextLayoutResult>()
        val name = compose.onNodeWithText(file.name)
        name.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        assertEquals(2, layout.lineCount)
        assertWrapsAtSeparators(layout, file.name)
        val pause = compose.onNodeWithContentDescription("Pause ${file.name}").fetchSemanticsNode().boundsInRoot
        val more = compose.onNodeWithContentDescription("More for ${file.name}").fetchSemanticsNode().boundsInRoot
        assertTrue(name.fetchSemanticsNode().boundsInRoot.right <= pause.left)
        assertEquals(pause.center.y, more.center.y, 0.5f)
    }

    @Test
    fun longTransferNamesStayCompactAndKeepTheFullAccessibleName() {
        val file = s.downloading.copy(name = "Synthetic".repeat(15) + "-002.mkv")
        show(s.content().copy(inProgress = listOf(file), uploads = emptyList()))
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(file.name).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertEquals(2, results.single().lineCount)
        assertTrue(results.single().isLineEllipsized(1))
        compose.onNodeWithContentDescription("Pause ${file.name}").assertIsDisplayed()
    }

    @Test
    fun reviewAndBusyActionsAnnounceTheirActualState() {
        val review = s.downloading.copy(state = DownloadState.Paused, error = "Ready to choose files.")
        val state = s.content().copy(inProgress = listOf(review), uploads = emptyList())
        show(state)
        compose.onNodeWithText("Ready to choose files").assertIsDisplayed()
        compose.onNodeWithContentDescription("Resume ${review.name}").assertDoesNotExist()
        compose.onNodeWithContentDescription("Review files for ${review.name}").performClick()
        assertEquals(listOf("review ${review.id}"), calls)
        show(state.copy(inProgress = listOf(s.downloading), busyDownloads = setOf(s.downloading.id)))
        compose.onNodeWithContentDescription("Pause ${s.downloading.name}").assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Working"))
        compose.onNodeWithContentDescription("More for ${s.downloading.name}").assertIsNotEnabled()
    }

    @Test
    fun unknownProgressDoesNotReadAsZeroPercent() {
        val pending = s.downloading.copy(totalBytes = null, doneBytes = 0, progress = 0.0)
        show(s.content().copy(inProgress = listOf(pending), uploads = emptyList()))
        compose.onNodeWithContentDescription("${pending.name} progress")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 2.0f)
    fun largeTextWrapsAtSeparatorsAndPreservesTheFullName() {
        val file = s.queued
        show(s.content().copy(inProgress = listOf(file), uploads = emptyList()))
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(file.name).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertWrapsAtSeparators(results.single(), file.name)
        compose.onNodeWithContentDescription("More for ${file.name}").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 2.0f)
    fun largeTextGivesTheTransferNameItsOwnLine() {
        val file = s.downloading.copy(name = "Sunday Morning Walk 002.mkv")
        show(s.content().copy(inProgress = listOf(file), uploads = emptyList()))
        val results = mutableListOf<TextLayoutResult>()
        val name = compose.onNodeWithText(file.name)
        name.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertFalse(results.single().hasVisualOverflow)
        val pause = compose.onNodeWithContentDescription("Pause ${file.name}").fetchSemanticsNode().boundsInRoot
        assertTrue(pause.top >= name.fetchSemanticsNode().boundsInRoot.bottom)
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 2.0f)
    fun ownerActionsRemainReachableWithLargeText() {
        show(s.content())
        compose.onNodeWithContentDescription("Add a link").assertIsDisplayed()
        compose.onNodeWithContentDescription("More download actions").performClick()
        compose.onNodeWithText("Group by library").assertIsDisplayed()
        compose.onNodeWithText("Manage Inbox").performClick()
        assertEquals(listOf("manage"), calls)
        show(s.content(isOwner = false))
        compose.onNodeWithContentDescription("More download actions").assertDoesNotExist()
        compose.onNodeWithContentDescription("Download grouping").assertIsDisplayed()
    }

    @Test
    fun pauseResumeAndRemoveNameTheDownload() {
        show(s.content())
        compose.onNodeWithContentDescription("Pause ${s.downloading.name}").performClick()
        compose.onNodeWithContentDescription("Resume ${s.paused.name}").performClick()
        compose.onNodeWithContentDescription("More for ${s.paused.name}").performClick()
        compose.onNodeWithText("Remove").performClick()
        assertEquals(listOf("toggle d-lantern", "toggle d-trailer", "remove d-trailer"), calls)
    }

    @Test
    fun downloadsCanBeGroupedByAnAssignedVisibleLibrary() {
        val library = Library("movies", "Movies collection", "film")
        show(s.content().copy(
            inProgress = listOf(s.downloading.copy(libraryId = library.id), s.paused.copy(libraryId = "unavailable-id")),
            uploads = emptyList(),
            destinationLibraries = listOf(library),
        ))
        compose.onNodeWithText(library.name).assertDoesNotExist()
        compose.onNodeWithContentDescription("Download grouping").performClick()
        compose.onNodeWithText("Group by library").performClick()
        compose.onNodeWithText("In progress").assertIsDisplayed()
        scrollTo("group active movies")
        compose.onNodeWithText(library.name).assertIsDisplayed()
        compose.onNodeWithText(s.downloading.name).assertExists()
        scrollTo("group active ")
        compose.onNodeWithText("Library unavailable").assertIsDisplayed()
        compose.onNodeWithText("unavailable-id").assertDoesNotExist()
        compose.onNodeWithContentDescription("Download grouping").performClick()
        compose.onNodeWithText("Show by status only").performClick()
        compose.onNodeWithText(library.name).assertDoesNotExist()
    }

    @Test
    fun theRemoveDialogSaysWhatHappensToTheFiles() {
        show(s.content().copy(removing = s.downloading))
        compose.onNodeWithText("Remove this download?").assertIsDisplayed()
        compose.onNodeWithText("What was downloaded so far is deleted.").assertIsDisplayed()
        // Destructive, like every action that removes or deletes (android/DESIGN.md).
        assertEquals(LightPopcornColors.error, compose.onNodeWithText("Remove", useUnmergedTree = true).drawnTextColor())
        assertEquals(LightPopcornColors.text, compose.onNodeWithText("Cancel", useUnmergedTree = true).drawnTextColor())
        compose.onNodeWithText("Remove").performClick()
        assertEquals(listOf("confirm remove"), calls)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-xhdpi", fontScale = 1.3f)
    fun removalWarningPrecedesScrollableName() {
        val file = s.paused.copy(name = "download-".repeat(100) + "tail.mp4")
        show(s.content().copy(removing = file))
        val warning = compose.onNodeWithText(removeExplanation(file)).assertIsDisplayed()
        val name = compose.onNode(hasPlainText(file.name))
        assertTrue(warning.fetchSemanticsNode().boundsInRoot.top < name.fetchSemanticsNode().boundsInRoot.top)
        val scroll = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy) and hasAnyAncestor(isDialog()))
        val range = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(range.maxValue() > 0f)
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, range.maxValue()) }
        name.assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.onNodeWithText("Remove").assertIsDisplayed().performClick()
        assertEquals(listOf("confirm remove"), calls)
    }

    @Test
    fun theFirstImportAcceptsEditsAndIgnores() {
        show(s.content())
        scrollTo("import i-clip")
        compose.onNode(hasTestTag("import i-clip")).assertIsDisplayed()
        compose.onNodeWithContentDescription("Accept for clip_final_v2.mkv").performClick()
        compose.onNodeWithContentDescription("Edit clip_final_v2.mkv").performClick()
        compose.onNodeWithContentDescription("More for clip_final_v2.mkv").performClick()
        compose.onNodeWithText("Ignore").performClick()
        assertEquals(listOf("accept i-clip", "edit i-clip", "ignore i-clip"), calls)
    }

    @Test
    fun thePickerListsOnlyPlacesThatFitAndSendsTheChoice() {
        show(s.content())
        scrollTo("import i-clip")
        compose.onNodeWithTag("picker clip_final_v2.mkv")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Movies"))
            .performClick()
        compose.onNodeWithText("Kids").assertIsDisplayed()
        compose.onNodeWithText("Kids").performClick()
        assertEquals(listOf("choose i-clip Kids"), calls)
    }

    @Test
    fun aPhotoIsOfferedOnlyPhotosAndOtherFiles() {
        show(s.content())
        scrollTo("import i-photo")
        compose.onNodeWithTag("picker IMG_4821.HEIC").performClick()
        compose.onAllNodesWithText("Movies").fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        compose.onAllNodesWithText("Photos").fetchSemanticsNodes().let { assertEquals(2, it.size) }
    }

    @Test
    fun withoutALibraryAcceptWaitsForAChoice() {
        val row = s.row(s.lowConfidence.copy(suggestion = s.lowConfidence.suggestion!!.copy(libraryId = null, place = null)))
        show(s.content().copy(imports = listOf(row)))
        scrollTo("import i-clip")
        compose.onNodeWithText("Choose a library").assertIsDisplayed()
        compose.onAllNodesWithText("Accept").onFirst().assertIsNotEnabled()
        compose.onAllNodesWithText("Edit").onFirst().assertIsEnabled()
    }

    @Test
    fun aSeriesWithoutDetailsAsksForThemInsteadOfAccepting() {
        val row = s.row(s.lowConfidence, chosen = ImportTarget(s.kids))
        show(s.content().copy(imports = listOf(row)))
        scrollTo("import i-clip")
        compose.onNodeWithText("Add details").performClick()
        assertEquals(listOf("accept i-clip"), calls)
    }

    @Test
    fun editDismissalsKeepTheSheetUntilDiscard() {
        val row = s.row(s.lowConfidence)
        val original = initialMoveForm(row.item, row.target)
        val edit = EditState(row.item.id, original.copy(title = "Draft"), original = original)
        show(s.content().copy(edit = edit))
        val sheet = compose.onNodeWithTag("edit sheet")
        fun checkDismissal() {
            compose.waitForIdle()
            assertTrue(calls.isNotEmpty() && calls.all { it == "close edit" })
            calls.clear()
            sheet.assertIsDisplayed()
            compose.onNodeWithText("Draft").assertExists()
        }
        compose.onNodeWithText("Cancel").performScrollTo().performClick()
        checkDismissal()
        val field = compose.onNodeWithTag("title field")
        field.performSemanticsAction(SemanticsActions.RequestFocus).performKeyInput { pressKey(Key.Escape) }
        checkDismissal()
        compose.runOnUiThread {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        checkDismissal()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .performSemanticsAction(SemanticsActions.Dismiss)
        checkDismissal()
        val top = sheet.fetchSemanticsNode().boundsInRoot.top
        sheet.performTouchInput { click(Offset(center.x, 1f - top)) }
        checkDismissal()
        sheet.performTouchInput { swipeDown(durationMillis = 100) }
        checkDismissal()
        show(s.content().copy(edit = edit.copy(confirmingDiscard = true)))
        val dialog = isDialog() and hasAnyDescendant(hasText("Discard changes?"))
        compose.onNode(hasText("Cancel") and hasAnyAncestor(dialog)).performClick()
        compose.onNodeWithText("Discard").performClick()
        assertEquals(listOf("discard i-clip false", "discard i-clip true"), calls)
    }

    @Test
    fun aMissingEpisodeIsSaidOnce() {
        val row = s.content().imports.first()
        val form = initialMoveForm(row.item, ImportTarget(s.kids)).copy(show = "Puddle Club", season = "1", episode = "")
        show(s.content().copy(edit = EditState(row.item.id, form)))
        val showBounds = compose.onNodeWithTag("show field").getUnclippedBoundsInRoot()
        val episodeBounds = compose.onNodeWithTag("episode field").getUnclippedBoundsInRoot()
        assertEquals(12f, (episodeBounds.top - showBounds.bottom).value, 0.5f)
        compose.onNodeWithText("Add the episode number to see where it goes.").assertExists()
        show(s.content().copy(edit = EditState(row.item.id, form, errors = mapOf(MoveField.Episode to "Enter the episode number."))))
        compose.onNodeWithText("Enter the episode number.").assertExists()
        compose.onNodeWithText("Add the episode number", substring = true).assertDoesNotExist()
    }

    @Test
    fun unavailableFolderExplainsOnlyAvailableRecoveryActions() {
        show(s.empty.copy(imports = listOf(s.row(s.photo))))
        compose.onNodeWithText("Choose another destination below or tap Accept to retry.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Accept").performClick()
        assertEquals(listOf("accept i-photo"), calls)

        show(s.empty.copy(imports = listOf(s.row(s.photo, isOwner = false))))
        compose.onNodeWithText("Tap Accept to retry.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Choose another destination", substring = true).assertDoesNotExist()

        show(s.empty.copy(imports = listOf(s.row(s.photo, chosen = ImportTarget.OtherFiles))))
        compose.onNodeWithText("folder is not available", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Accept").assertIsEnabled()
    }

    @Test
    fun approvalCountsOnlyReadyDestinations() {
        val rows = listOf(
            s.row(s.lowConfidence),
            s.row(s.episode, chosen = ImportTarget(s.movies)),
            s.row(s.document),
            s.row(s.lowConfidence.copy(id = "missing"), chosen = ImportTarget(s.kids)),
        )
        show(s.content().copy(imports = rows, acceptAll = AcceptAllState(total = 3, unchosen = 1)))
        compose.onNodeWithText("2 files to Movies").assertIsDisplayed()
        compose.onNodeWithText("1 file to Other files").assertIsDisplayed()
        compose.onNodeWithText("1 file left for review.").assertIsDisplayed()
        compose.onNodeWithText("1 file to Kids").assertDoesNotExist()
    }

    @Test
    fun failedImportAnnouncesItsOwnReasonAndAllowsRetry() {
        val row = s.row(s.lowConfidence).copy(moveError = "Choose another library.")
        show(s.content().copy(imports = listOf(row)))
        scrollTo("import i-clip")
        compose.onNode(hasText("Couldn’t move this file. Choose another library.") and hasAnyAncestor(hasTestTag("import i-clip")))
            .assertIsDisplayed().assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithContentDescription("Accept for ${row.fileName}").performClick()
        assertEquals(listOf("accept i-clip"), calls)
    }

    @Test
    fun acceptAllIsOfferedForTwoOrMoreReadyFiles() {
        show(s.content())
        scrollTo("imports")
        compose.onNodeWithText("Accept all").performClick()
        assertEquals(listOf("accept all"), calls)
        show(s.content().copy(imports = s.content().imports.take(1)))
        scrollTo("imports")
        assertTrue(compose.onAllNodesWithText("Accept all").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun ignoredFilesWaitUnderAClosedDisclosure() {
        show(s.content())
        scrollTo("ignored")
        compose.onNodeWithText("Left where they are (1)").assertIsDisplayed()
        assertTrue(compose.onAllNodes(hasTestTag("import i-sample")).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Left where they are (1)").performClick()
        scrollTo("ignored i-sample")
        compose.onNode(hasTestTag("import i-sample")).assertIsDisplayed()
    }

    @Test
    fun aMissingFileOffersNewLinkGuidanceAndRemovalOnly() {
        val file = s.failed.copy(error = "The file is not on the server any more (410).")
        show(s.empty.copy(finished = listOf(FinishedRow(file, file.finishedOutcome(s.libraries, true)))))
        compose.onNodeWithText("Failed. The file isn’t at this address. Add a new link.").assertIsDisplayed()
        compose.onNodeWithText("Try again").assertDoesNotExist()
        compose.onNodeWithContentDescription("More for ${file.name}").performClick()
        compose.onNodeWithText("Try again").assertDoesNotExist()
        compose.onNodeWithText("Remove").performClick()
        assertEquals(listOf("remove ${file.id}"), calls)
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 2.0f)
    fun retryIsDirectNamedAndDisabledWhileWorking() {
        val file = s.failed.copy(error = "The server had a problem (503).")
        val state = s.empty.copy(finished = listOf(FinishedRow(file, file.finishedOutcome(s.libraries, true))))
        show(state)
        scrollTo("finished ${file.id}")
        val retry = compose.onNodeWithContentDescription("Try again for ${file.name}")
        val more = compose.onNodeWithContentDescription("More for ${file.name}")
        val minimum = 48 * compose.density.density
        for (action in listOf(retry, more)) {
            val bounds = action.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.width >= minimum && bounds.height >= minimum)
        }
        retry.assert(hasText("Try again")).performClick()
        assertEquals(listOf("retry ${file.id}"), calls)
        show(state.copy(busyDownloads = setOf(file.id)))
        retry.assertIsNotEnabled().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Working"))
        more.assertIsNotEnabled()
        show(state)
        more.performClick()
        compose.onAllNodesWithText("Try again").assertCountEquals(1)
        compose.onNodeWithText("Remove").performClick()
        assertEquals(listOf("retry ${file.id}", "remove ${file.id}"), calls)
    }

    @Test
    fun aFinishedDownloadOpensTheLibraryItWentInto() {
        show(s.content())
        scrollTo("finished d-harbor")
        compose.onNode(hasText("In Movies") and hasClickAction()).performClick()
        assertEquals(listOf("open Movies"), calls)
    }

    @Test
    fun filesStillWaitingLeadBackToReadyToImport() {
        show(s.content())
        scrollTo("finished d-puddle-1")
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("2 waiting to import").performClick()
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText("Ready to import").assertIsDisplayed()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun theOwnersVpnLineOpensTheSettingsAndAMembersDoesNot() {
        show(s.content())
        compose.onNodeWithTag("vpn line").assert(hasClickAction()).performClick()
        assertEquals(listOf("vpn settings"), calls)
        show(s.content(isOwner = false))
        compose.onNodeWithTag("vpn line").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Role))
    }

    @Test
    fun stoppingRequiresConfirmationAndCancelKeepsTheUpload() {
        show(s.content())
        fun ask() {
            compose.onNodeWithContentDescription("More for ${s.upload.label}").performClick()
            compose.onNodeWithText("Stop uploading").performClick()
            compose.onNodeWithText("Unfinished uploads lose their progress.", substring = true).assertIsDisplayed()
            compose.onNodeWithText(s.upload.names.last()).assertIsDisplayed()
        }
        ask()
        compose.onNodeWithText("Cancel").performClick()
        ask()
        assertTrue(calls.isEmpty())
        compose.onNodeWithText("Stop uploading").performClick()
        assertEquals(listOf("stop batch-1"), calls)
        show(s.content().copy(stoppingUploads = setOf(s.upload.id)))
        compose.onNodeWithText("Stopping upload…").assertIsDisplayed()
        compose.onNodeWithContentDescription("More for ${s.upload.label}").assertIsNotEnabled()
    }

    @Test
    fun stopConfirmationTracksCompletedFilesWhileOpen() {
        fun progress(done: Int) = show(s.content().copy(uploads = listOf(s.upload.copy(doneFiles = done))))
        fun checkFile(index: Int, status: String) {
            compose.onNodeWithText(s.upload.names[index]).assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, status))
        }
        progress(0)
        compose.onNodeWithContentDescription("More for ${s.upload.label}").performClick()
        compose.onNodeWithText("Stop uploading").performClick()
        compose.onNodeWithText("Completed files stay.").assertDoesNotExist()
        checkFile(1, "Unfinished")
        progress(2)
        compose.onNodeWithText("Completed files stay.").assertIsDisplayed()
        checkFile(0, "Completed")
        checkFile(1, "Completed")
        checkFile(2, "Unfinished")
        fun top(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top
        val divider = top("Completed files stay.")
        assertTrue(top(s.upload.names[2]) < divider)
        assertTrue(top(s.upload.names[0]) > divider && top(s.upload.names[1]) > divider)
        progress(3)
        compose.onNodeWithText("Unfinished uploads", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Stop uploading").assertIsNotEnabled()
        assertTrue(calls.isEmpty())
    }

    @Test
    fun theTopBarAndTheEmptyPageBothAddALink() {
        show(s.empty)
        compose.onNodeWithText("Nothing downloading").assertIsDisplayed()
        compose.onNode(hasContentDescription("Add a link") and hasClickAction()).performClick()
        compose.onNode(hasText("Add a link") and hasClickAction()).performClick()
        assertEquals(listOf("open add", "open add"), calls)
    }

    @Test
    fun addLinkBackAndScrimKeepEditsUntilDiscard() {
        val initial = AddLinkState(text = "https://example.org/clip", fromClipboard = true)
        val edited = initial.copy(text = "https://example.org/other", fromClipboard = false)
        val page = s.empty.copy(destinationLibraries = listOf(s.kids))
        show(page.copy(add = initial))
        val field = compose.onNodeWithTag("link field")
        field.performTextReplacement(edited.text)
        field.assertTextContains(edited.text)
        val sheet = compose.onNodeWithTag("add link sheet")
        val dialog = isDialog() and hasAnyDescendant(hasText("Discard changes?"))
        val stay = compose.onNode(hasText("Cancel") and hasAnyAncestor(dialog))
        // Dispatch Back only after the sheet has recomposed with the edited value.
        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        stay.assertIsDisplayed().performClick()
        field.assertIsDisplayed().assertTextContains(edited.text)
        show(page.copy(add = edited.copy(libraryId = s.kids.id)))
        val top = sheet.fetchSemanticsNode().boundsInRoot.top
        sheet.performTouchInput { click(Offset(center.x, 1f - top)) }
        stay.assertIsDisplayed().performClick()
        field.assertIsDisplayed().assertTextContains(edited.text)
        compose.onNodeWithText(s.kids.name).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Discard").performClick()
        sheet.assertDoesNotExist()
    }

    @Test
    fun destinationAloneRequiresDiscardButRevertedClipboardDoesNot() {
        val initial = AddLinkState(text = "https://example.org/clip", fromClipboard = true)
        val page = s.empty.copy(destinationLibraries = listOf(s.kids))
        show(page.copy(add = initial.copy(libraryId = s.kids.id)))
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Discard").assertIsDisplayed().performClick()
        compose.onNodeWithTag("add link sheet").assertDoesNotExist()
        show(page.copy(add = initial))
        val field = compose.onNodeWithTag("link field")
        field.performTextReplacement("changed")
        field.assertTextContains("changed")
        field.performTextReplacement(initial.text)
        field.assertTextContains(initial.text)
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("add link sheet").assertDoesNotExist()
    }

    @Test
    fun theAddSheetTakesALinkAndSaysWhatItIs() {
        show(s.empty.copy(add = AddLinkState(text = "https://example.org/clip.mp4", fromClipboard = true)))
        compose.onNode(hasPlainText("From your clipboard. Web link from example.org. Downloads straight to PopcornStash.")).assertIsDisplayed()
        compose.onNodeWithTag("link field").performTextInput("x")
        compose.onNode(hasText("Add") and hasClickAction()).performClick()
        assertEquals("add", calls.last())
        assertTrue(calls.any { it.startsWith("text ") })
    }

    @Test
    fun connectionLossWarnsOnceWhileShowingCachedDownloads() {
        show(s.content().copy(connectionLost = true, vpn = null))
        compose.onNodeWithText("Not connected to the server. Trying again.").assertIsDisplayed()
        compose.onNodeWithText("Downloads could not be loaded").assertDoesNotExist()
    }

    @Test
    fun loadingAndFailuresShowTheirOwnPage() {
        show(s.loading)
        compose.onNodeWithContentDescription("Loading downloads").assertIsDisplayed()
        show(s.failedToLoad)
        compose.onNodeWithText("Downloads could not be loaded").assertIsDisplayed()
        compose.onNodeWithText(requireNotNull(s.failedToLoad.loadError)).assertIsDisplayed()
        compose.onNodeWithText("Not connected to the server. Trying again.").assertDoesNotExist()
        // Said once: no VPN line repeating it, and no claim that links and uploads still work.
        compose.onNodeWithTag("vpn line").assertDoesNotExist()
        compose.onNodeWithText("Web links and uploads still work.", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Try again").assertIsDisplayed()
    }
}
