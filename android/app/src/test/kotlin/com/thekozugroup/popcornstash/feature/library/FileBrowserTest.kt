package com.thekozugroup.popcornstash.feature.library

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.thekozugroup.popcornstash.data.api.*
import com.thekozugroup.popcornstash.data.repo.StashData
import com.thekozugroup.popcornstash.navigation.ViewModelStores
import com.thekozugroup.popcornstash.testing.json
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.*
import mockwebserver3.*
import org.junit.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Native selection, partial failures and scopes, over the real HTTP client. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class FileBrowserTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temporary = TemporaryFolder()
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val paths = CopyOnWriteArrayList<String>()
    private val writes = CopyOnWriteArrayList<String>()
    private val restoration by lazy { StateRestorationTester(compose) }
    private val reselect = mutableIntStateOf(0)
    private val opened = mutableListOf<String>()
    @Volatile private var failNextPage = false
    @Volatile private var failDestination = false
    @Volatile private var holdSearch: CountDownLatch? = null
    private val initial = listOf(
        Item(id = "one", title = "Harbor One", relPath = "Movies/Harbor One.mkv", kind = MediaKind.Video),
        Item(id = "two", title = "Harbor Two", relPath = "Movies/Harbor Two.mkv", kind = MediaKind.Video),
    )
    @Volatile private var files = initial
    @Volatile private var subtitleResults: List<Item>? = null // null models servers that ignore file_type
    private lateinit var services: LibraryServices

    @Before fun setup() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += "${request.method} ${request.target}"
                val target = request.target.substringBefore('?')
                if (request.method == "POST") writes += request.body!!.utf8()
                if (target == "/api/items") holdSearch?.await(5, TimeUnit.SECONDS)
                val body = when {
                    target.endsWith("/move") -> {
                        val ids = Json.parseToJsonElement(writes.last()).jsonObject.getValue("item_ids").jsonArray
                        val completed = JsonArray(ids.filterNot { it.jsonPrimitive.content == "two" })
                        val failed = if ("two" in ids.map { it.jsonPrimitive.content }) {
                            """[{"id":"two","message":"A file already uses this name."}]"""
                        } else "[]"
                        """{"completed":$completed,"failed":$failed}"""
                    }
                    target == "/api/inbox/trash" -> {
                        files = files.filterNot { it.id == "one" }
                        """{"completed":["one"],"failed":[{"id":"two","message":"This file left Inbox."}]}"""
                    }
                    target.endsWith("/folders") && request.method == "POST" -> return MockResponse.Builder().code(201).build()
                    target.endsWith("/folders") && request.url.queryParameter("folder") == "Archive" ->
                        if (failDestination) return MockResponse.Builder().code(503).build()
                        else """{"folder":"Archive","folders":[]}"""
                    target.endsWith("/folders") -> """{"folder":"","folders":["Archive"]}"""
                    target == "/api/items" -> {
                        val cursor = request.url.queryParameter("cursor")
                        if (cursor != null && failNextPage) return MockResponse.Builder().code(503).build()
                        val source = if (request.url.queryParameter("file_type") == "subtitle") subtitleResults ?: files else files
                        val start = if (cursor == "more") 200 else cursor?.toInt() ?: 0
                        val limit = request.url.queryParameter("limit")!!.toInt()
                        val next = when {
                            start + limit >= source.size -> null
                            start + limit == 200 -> "more"
                            else -> (start + limit).toString()
                        }
                        json(ItemPage.serializer(), ItemPage(source.drop(start).take(limit), next))
                    }
                    target == "/api/inbox" -> """{"items":[],"ignored":[]}"""
                    target == "/api/libraries" -> """{"libraries":[{"id":"movies","name":"Cinema","icon":"clapperboard"}]}"""
                    else -> "{}"
                }
                return MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(body).build()
            }
        }
        server.start()
        val api = ApiClient(server.url("/"), baseHttpClient("test"))
        services = LibraryServices(api, StashData(api, emptyFlow(), scope), emptyFlow(), emptyFlow(), FileFetcher(baseHttpClient("test")), temporary.newFolder("opened"), ViewModelStores())
    }
    @After fun cleanup() { scope.cancel(); server.close() }

    private fun show(organize: Boolean = false, inbox: Boolean = false, dark: Boolean = false, owner: Boolean = true,
        onBack: (() -> Unit)? = null) {
        restoration.setContent {
            PopcornTheme(darkTheme = dark, reduceMotion = true) {
                Box(Modifier.fillMaxSize().background(Popcorn.colors.page)) {
                    FileBrowserScreen(services, 96.dp, owner, { opened += it.id }, if (organize) "movies" else null,
                        "Movies", organize, inbox, onBack = onBack, reselect = reselect.intValue)
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Harbor One").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitEnabled(text: String) {
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun loadNextPage(expectedCount: Int) {
        val list = compose.onNodeWithTag("file results")
        list.performScrollToKey("more")
        compose.onNodeWithText("Load more files").performClick()
        list.performScrollToIndex(0)
        waitEnabled("Select shown ($expectedCount)")
    }

    private fun selectAcrossPages() {
        files = listOf(initial.first()) + List(199) { Item("extra-$it", title = "Extra $it") } + initial.last()
        show(organize = true)
        val list = compose.onNodeWithTag("file results")
        list.performScrollToKey("more")
        compose.onNodeWithText("Load more files").performClick()
        list.performScrollToIndex(0)
        waitEnabled("Select shown (201)")
        compose.onNodeWithText("Select shown (201)").performClick()
        compose.onNodeWithText("201 selected").assertExists()
    }

    private fun moveSelected() {
        compose.onNodeWithText("Move selected").performClick()
        waitEnabled("Use this folder")
        compose.onNodeWithText("Use this folder").performClick()
        compose.onNodeWithText("Move files").performClick()
    }

    @Test fun filtersMarkTheCurrentLibraryAndType() {
        show(owner = false)
        compose.onNodeWithText("All libraries and Inbox").performClick()
        compose.onNode(hasText("All libraries and Inbox") and isSelectable()).assertIsSelected()
        waitEnabled("Cinema")
        compose.onNodeWithText("Cinema").assertIsNotSelected().performClick()
        compose.onNodeWithText("Cinema").performClick()
        compose.onNode(hasText("Cinema") and isSelectable()).assertIsSelected()
        compose.onNodeWithText("All libraries and Inbox").assertIsNotSelected().performClick()
        compose.onNodeWithText("All types").performClick()
        compose.onNode(hasText("All types") and isSelectable()).assertIsSelected()
        compose.onNodeWithText("Videos").assertIsNotSelected().performClick()
        compose.onNodeWithText("Videos").performClick()
        compose.onNode(hasText("Videos") and isSelectable()).assertIsSelected()
        compose.onNodeWithText("All types").assertIsNotSelected()
    }

    @Test fun refreshIsDisabledUntilPaginationFinishes() {
        files = initial + List(199) { Item("extra-$it", title = "Extra $it") }
        show(inbox = true)
        val pending = CountDownLatch(1)
        holdSearch = pending
        try {
            compose.onNodeWithTag("file results").performScrollToKey("more")
            compose.onNodeWithText("Load more files").performClick()
            compose.waitUntil(5_000) { paths.any { "cursor=more" in it } }
            compose.onNodeWithContentDescription("Refresh files").assertIsNotEnabled()
        } finally {
            pending.countDown()
        }
        compose.onNodeWithTag("file results").performScrollToIndex(0)
        waitEnabled("Select shown (201)")
        compose.onNodeWithContentDescription("Refresh files").assertIsEnabled()
    }

    @Test fun inboxLimitOffersDeletionAndNeverFetchesPast500() {
        files = initial + List(510) { Item("extra-$it", title = "Extra $it") }
        show(inbox = true)
        loadNextPage(400)
        loadNextPage(500)
        compose.onNodeWithTag("file results").performScrollToKey("more")
        compose.onNodeWithText("Showing 500 files. Narrow the search or delete selected files.").assertIsDisplayed()
        compose.onNodeWithText("Load more files").assertDoesNotExist()
        assertTrue(paths.any { "cursor=400" in it && "limit=100" in it })
    }

    @Test fun typeFilterRestartsPagingAndFindsSubtitlesBeyondTheUnfilteredLimit() {
        val captions = List(201) { Item("sub-$it", MediaKind.Other, title = "Caption $it", relPath = "$it.srt") }
        subtitleResults = captions
        files = initial + List(500) { Item("extra-$it", title = "Extra $it") } + captions
        show(inbox = true)
        loadNextPage(400)
        assertTrue(paths.none { "file_type" in it })
        compose.onNodeWithText("All types").performClick()
        compose.onNodeWithText("Subtitles").performClick()
        waitEnabled("Caption 0")
        compose.onNodeWithText("Select shown (200)").assertIsEnabled()
        assertTrue(paths.single { "file_type=subtitle" in it }.let { "place=incoming" in it && "cursor=" !in it })
        loadNextPage(201)
        assertTrue(paths.any { "file_type=subtitle" in it && "cursor=more" in it })
    }

    @Test fun oldServerFiltersOnlyOtherSubtitlesAndNeverDeletesHiddenRows() {
        val captions = listOf("SRT", "ass", "SSA", "sub", "IDX", "vtt", "SUP", "sMi", "TTML").map {
            Item(it, MediaKind.Other, title = "Caption $it", relPath = "caption.$it")
        }
        files = listOf(initial.first().copy(relPath = "video.srt"), initial.last().copy(kind = MediaKind.Other, relPath = "two.txt")) + captions
        show(inbox = true)
        compose.onNodeWithText("Harbor One").performClick()
        compose.onNodeWithText("All types").performClick()
        compose.onNodeWithText("Subtitles").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Harbor One").assertIsOn()
        assertTrue(paths.none { "file_type" in it })
        compose.onNodeWithText("All types").performClick()
        compose.onNodeWithText("Subtitles").performClick()
        compose.onNodeWithText("Clear selection").performClick()
        waitEnabled("Select shown (9)")
        compose.onNodeWithText("Delete selected").assertIsNotEnabled()
        compose.onNodeWithText("Subtitles").performClick()
        compose.onNodeWithText("Other files").performClick()
        waitEnabled("Select shown (1)")
        compose.onNodeWithText("Select shown (1)").performClick()
        compose.onNodeWithText("Harbor Two").assertIsOn()
        compose.onNodeWithText("Delete selected").performClick()
        compose.onNodeWithText("Move to Trash").performClick()
        compose.waitUntil(5_000) { writes.isNotEmpty() }
        val ids = Json.parseToJsonElement(writes.single()).jsonObject.getValue("item_ids").jsonArray
        assertEquals(listOf("two"), ids.map { it.jsonPrimitive.content })
    }

    @Test fun searchChangeRequiresConsentToClearSelection() {
        show(organize = true)
        compose.onNodeWithText("Harbor One").performClick()
        val search = compose.onNode(hasSetTextAction())
        search.performTextInput("Two")
        compose.onNodeWithText("Cancel").performClick()
        search.assertTextContains("")
        compose.onNodeWithText("Harbor One").assertIsOn()
        assertTrue(paths.none { "q=Two" in it })
        files = initial.takeLast(1)
        search.performTextReplacement("Two")
        compose.onNodeWithText("Clear selection?").assertIsDisplayed()
        assertTrue(paths.none { "q=Two" in it })
        compose.onNodeWithText("Clear selection").performClick()
        compose.waitUntil(5_000) { paths.any { "q=Two" in it } }
        waitEnabled("Select shown (1)")
        search.assertTextContains("Two")
        compose.onNodeWithText("Harbor Two").assertIsOff()
        compose.onNodeWithText("0 selected").assertExists()
        compose.onNodeWithText("Move selected").assertIsNotEnabled()
        assertTrue(writes.isEmpty())
    }

    @Test fun folderAndParentChangesRequireConsent() {
        show(organize = true)
        compose.onNodeWithText("Harbor One").performClick()
        compose.onNodeWithText("Archive").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Harbor One").assertIsOn()
        compose.onNodeWithText("Archive").performClick()
        assertTrue(paths.none { "folder=Archive" in it })
        compose.onNodeWithText("Clear selection").performClick()
        waitEnabled("Select shown (2)")
        assertTrue(paths.any { "folder=Archive" in it })
        compose.onNodeWithText("Harbor One").assertIsOff().performClick()
        compose.onNodeWithText("Up one folder").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Harbor One").assertIsOn()
        compose.onNodeWithText("Up one folder").performClick()
        compose.onNodeWithText("Clear selection").performClick()
        waitEnabled("Select shown (2)")
        compose.onNodeWithText("Library root").assertIsDisplayed()
        compose.onNodeWithText("0 selected").assertExists()
        assertTrue(writes.isEmpty())
    }

    @Test fun backKeepsSelectionUntilConfirmedDuringRefresh() {
        var exits = 0
        show(organize = true, onBack = { exits++ })
        compose.onNodeWithText("Harbor One").performClick()
        val held = CountDownLatch(1)
        holdSearch = held
        try {
            compose.onNodeWithContentDescription("Refresh files").performClick()
            compose.waitUntil(5_000) { paths.count { it.startsWith("GET /api/items?") } >= 2 }
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText("Clear selection?").assertIsDisplayed()
        } finally {
            held.countDown()
        }
        waitEnabled("Move selected")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Harbor One").assertIsOn()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(0, exits)
        compose.onNodeWithText("Clear selection").performClick()
        assertEquals(1, exits)
        assertTrue(writes.isEmpty())
    }

    @Test fun destinationRetryStaysInChosenFolderAndKeepsSelection() {
        show(organize = true)
        compose.onNodeWithText("Harbor One").performClick()
        compose.onNodeWithText("Move selected").performClick()
        waitEnabled("Use this folder")
        failDestination = true
        compose.onNode(hasText("Archive") and hasAnyAncestor(isDialog())).performClick()
        waitEnabled("Retry loading folder")
        compose.onNodeWithText("Use this folder").assertIsNotEnabled()
        compose.onNodeWithText(fallbackMessage(503)).assertIsDisplayed()
        assertTrue(writes.isEmpty())
        failDestination = false
        compose.onNodeWithText("Retry loading folder").performClick()
        waitEnabled("Use this folder")
        compose.onNodeWithText(fallbackMessage(503)).assertDoesNotExist()
        assertEquals(2, paths.count { "/folders?" in it && "folder=Archive" in it })
        compose.onNodeWithText("Use this folder").performClick()
        compose.onNodeWithText("Move files").performClick()
        compose.waitUntil(5_000) { writes.isNotEmpty() }
        val body = Json.parseToJsonElement(writes.single()).jsonObject
        assertEquals("Archive", body.getValue("folder").jsonPrimitive.content)
        assertEquals(listOf("one"), body.getValue("item_ids").jsonArray.map { it.jsonPrimitive.content })
    }

    @Test fun failedPageRetriesInPlaceAndKeepsSelection() {
        files = listOf(initial.first()) + List(199) { Item("extra-$it", title = "Extra $it") } + initial.last()
        failNextPage = true
        show(organize = true)
        compose.onNodeWithText("Harbor One").performClick()
        val list = compose.onNodeWithTag("file results")
        list.performScrollToKey("more")
        compose.onNodeWithText("Load more files").performClick()
        waitEnabled("Retry loading files")
        compose.onNodeWithText(fallbackMessage(503)).assertIsDisplayed()
        failNextPage = false
        compose.onNodeWithText("Retry loading files").performScrollTo().performClick()
        waitEnabled("Harbor Two")
        compose.onNodeWithText(fallbackMessage(503)).assertDoesNotExist()
        assertEquals(2, paths.count { "cursor=more" in it })
        list.performScrollToIndex(0)
        compose.onNodeWithText("Harbor One").assertIsOn()
        compose.onNodeWithText("1 selected").assertExists()
    }

    @Test fun returningReloadsAllSelectedPagesAndRetainsOnlyFailedMoves() {
        selectAcrossPages()
        restoration.emulateSavedInstanceStateRestore()
        waitEnabled("Move selected")
        compose.onNodeWithText("201 selected").assertExists()
        moveSelected()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("1 selected").fetchSemanticsNodes().isNotEmpty() }
        waitEnabled("Move selected")
        val ids = Json.parseToJsonElement(writes.single()).jsonObject.getValue("item_ids").jsonArray
        assertEquals(files.map { it.id }, ids.map { it.jsonPrimitive.content })
        compose.onNodeWithTag("file results").performScrollToKey("two")
        compose.onNodeWithText("Harbor Two").assertIsOn()
    }

    @Test fun failedRestorationCannotSubmitPartialSelectionAndRetryPrunesMissingIds() {
        selectAcrossPages()
        failNextPage = true
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(5_000) {
            paths.count { "cursor=more" in it } >= 2 && compose.onAllNodesWithText("Loading files…").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Move selected").assertIsNotEnabled()
        assertTrue(writes.isEmpty())
        failNextPage = false
        files = initial.take(1)
        compose.onNodeWithContentDescription("Refresh files").performClick()
        waitEnabled("Move selected")
        compose.onNodeWithText("1 selected").assertExists()
        moveSelected()
        compose.waitUntil(5_000) { writes.isNotEmpty() }
        assertTrue(writes.single().contains("\"item_ids\":[\"one\"]"))
    }

    @Test fun memberSearchShowsMediaDetailsAndOnlyRevealsPathsOnRequest() {
        files = listOf(initial.first().copy(libraryId = "movies", year = 2024, durationS = 120.0))
        show(owner = false)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Video · Cinema · 2024 · 2 min").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(files.first().relPath).assertDoesNotExist()
        compose.onNodeWithContentDescription("Show file path for Harbor One").performClick()
        compose.onNodeWithText(files.first().relPath).assertIsDisplayed()
        compose.onNodeWithContentDescription("Hide file path for Harbor One").performClick()
        compose.onNodeWithText(files.first().relPath).assertDoesNotExist()
        assertTrue(opened.isEmpty())
        compose.onNodeWithText("Harbor One").performClick()
        assertEquals(listOf("one"), opened)
    }

    @Test fun openAndPathActionsNeverToggleTheCheckbox() {
        val longPath = "Clips/" + "segment-".repeat(24) + "one.mkv"
        files = listOf(initial.first().copy(relPath = longPath))
        show(organize = true)
        compose.onNodeWithContentDescription("Show file path for Harbor One").performClick()
        compose.onNodeWithText(longPath).assertExists()
        compose.onNodeWithContentDescription("Open Harbor One").performClick()
        compose.onNodeWithText("Harbor One").assertIsOff().performClick()
        compose.onNodeWithText("1 selected").assertExists()
        assertEquals(listOf("one"), opened)
    }

    @Test fun searchRestoresTheFocusedQueryAfterReturning() {
        show(owner = false)
        compose.onNode(hasSetTextAction()).performTextInput("Harbor")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNode(hasSetTextAction()).assertTextContains("Harbor").assertIsFocused()
    }

    @Test fun typingWhileResultsReloadCancelsPendingResultFocus() {
        show(owner = false)
        compose.onNodeWithText("Harbor One").performClick()
        val pending = CountDownLatch(1)
        holdSearch = pending
        try {
            restoration.emulateSavedInstanceStateRestore()
            compose.onNode(hasSetTextAction()).performTextInput("Harbor")
            compose.onNode(hasSetTextAction()).assertIsFocused()
        } finally {
            pending.countDown()
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Harbor One").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).assertTextContains("Harbor").assertIsFocused()
    }

    @Test fun searchRestoresFocusedResultAndReselectionScrollsToTheQuery() {
        files = initial + List(30) { Item("other-$it", title = "Other $it") }
        show(owner = false)
        compose.onNodeWithTag("file results").performScrollToKey("other-20")
        compose.onNodeWithText("Other 20").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithText("Other 20").assertIsFocused().performClick()
        assertEquals(listOf("other-20"), opened)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Other 20").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Other 20").assertIsDisplayed().assertIsFocused()
        compose.runOnIdle { reselect.intValue++ }
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
    }

    @Test fun bulkMoveKeepsFailedFilesSelected() {
        show(organize = true)
        compose.onNodeWithText("Select shown (2)").performClick()
        moveSelected()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("1 file did not move. A file already uses this name.").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Harbor Two").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("1 selected").assertExists()
        compose.onNodeWithText("Harbor Two").assertIsOn()
        assertTrue(paths.any { it == "POST /api/libraries/movies/move" })
    }

    @Test fun inboxDeleteRemovesOnlySuccessAndRetainsFailedSelection() {
        show(inbox = true)
        compose.onNodeWithText("Select shown (2)").performClick()
        compose.onNodeWithText("Delete selected").performClick()
        compose.onNodeWithText("Move to Trash").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Harbor One").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Harbor Two").assertIsOn()
        compose.onNodeWithText("1 selected").assertExists()
    }

    @Test fun membersBrowseWithoutMovingOrDeleting() {
        show(organize = true, owner = false)
        compose.onNodeWithText("Archive").assertExists()
        compose.onNodeWithText("Create subfolder").assertDoesNotExist()
        compose.onNodeWithText("Select shown (2)").assertDoesNotExist()
    }

    @Test fun organizationLight() { show(organize = true); compose.onRoot().captureRoboImage("src/test/screenshots/files-organize-light.png") }
    @Test fun inboxDark() { show(inbox = true, dark = true); compose.onRoot().captureRoboImage("src/test/screenshots/files-inbox-dark.png") }
    @Test fun searchLight() { show(); compose.onRoot().captureRoboImage("src/test/screenshots/files-search-light.png") }
}
