package com.thekozugroup.popcornstash.feature.library

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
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
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.builtins.ListSerializer
import mockwebserver3.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class DownloadFoldersTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temporary = TemporaryFolder()
    private val restoration by lazy { StateRestorationTester(compose) }
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val paths = CopyOnWriteArrayList<String>()
    private val writes = CopyOnWriteArrayList<String>()
    @Volatile private var groups = listOf(DownloadFolder("download:one", "Harbor collection", 2, 900_000_000, 1), DownloadFolder("custom:archive", "Archive", 0, 0, 0, true))
    @Volatile private var videos = listOf(Item(id = "one", title = "Harbor One", relPath = "Movies/Original/deep/a.mkv", kind = MediaKind.Video), Item(id = "two", title = "Harbor Two", relPath = "Movies/Other/b.mkv", kind = MediaKind.Video))
    @Volatile private var failMove = false
    @Volatile private var failFolders = false
    @Volatile private var failNextPage = false
    @Volatile private var holdNextPage: CountDownLatch? = null
    private val reconnects = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    @Volatile private var blockFlatten = false
    private lateinit var services: LibraryServices
    @Before fun setup() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += "${request.method} ${request.target}"
                val target = request.target.substringBefore('?')
                if (request.method == "POST") writes += request.body!!.utf8()
                val body = when {
                    target.endsWith("/flatten-preview") -> """{"key":"download:one","folder":"Movies/Harbor collection","files":[{"item_id":"one","from":"Movies/Original/deep/a.mkv","to":"Movies/Harbor collection/a.mkv","kind":"video","fingerprint":"f"}],"blocked":${if (blockFlatten) "[\"A video is converting. Try again after it finishes.\"]" else "[]"},"token":"confirmed-preview"}"""
                    target.endsWith("/flatten") -> """{"completed":["one"],"failed":[]}"""
                    target.endsWith("/download-folders/move") -> return MockResponse.Builder().code(if (failMove) 409 else 204).body(if (failMove) """{"error":{"code":"conflict","message":"A video moved. Refresh and select it again."}}""" else "").build()
                    target.endsWith("/download-folders/create") && request.method == "POST" -> { groups = groups + DownloadFolder("custom:new", "My collection", 0, 0, 0, true); """{"key":"custom:new"}""" }
                    target.endsWith("/contents") && "folder=Clips" in request.target -> """{"folder":"Clips","folders":[]}"""
                    target.endsWith("/contents") -> """{"folder":"","folders":[{"name":"Clips","folder":"Clips","item_count":1,"size":100}]}"""
                    target.endsWith("/rename-preview") -> """{"from":"Movies/Original","to":"Movies/Renamed","file_count":3,"folder_count":2,"blocked":[],"token":"rename-proof"}"""
                    target.endsWith("/rename") -> return MockResponse.Builder().code(204).build()
                    target.endsWith("/download-folders") && failFolders -> return MockResponse.Builder().code(503).build()
                    target.endsWith("/download-folders") -> json(ListSerializer(DownloadFolder.serializer()), groups)
                    target == "/api/items" -> {
                        val start = request.url.queryParameter("cursor")?.toInt() ?: 0
                        if (start > 0) {
                            holdNextPage?.await(5, TimeUnit.SECONDS)
                            if (failNextPage) return MockResponse.Builder().code(503).build()
                        }
                        val source = when {
                            "custom%3Anew" in request.target -> emptyList()
                            "download_folder=Clips" in request.target -> listOf(Item("clip", title = "Short clip", kind = MediaKind.Video))
                            else -> videos
                        }
                        val page = source.drop(start).take(request.url.queryParameter("limit")!!.toInt())
                        val next = (start + page.size).takeIf { it < source.size }?.toString()
                        json(ItemPage.serializer(), ItemPage(page, next))
                    }
                    else -> "{}"
                }
                return MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(body).build()
            }
        }
        server.start()
        val api = ApiClient(server.url("/"), baseHttpClient("test"))
        services = LibraryServices(api, StashData(api, emptyFlow(), scope), emptyFlow(), reconnects, FileFetcher(baseHttpClient("test")), temporary.newFolder("opened"), ViewModelStores())
    }
    @After fun cleanup() { scope.cancel(); server.close() }
    private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    private fun show(dark: Boolean = false, owner: Boolean = true, initialKey: String = "", onBack: () -> Unit = {}) {
        restoration.setContent { PopcornTheme(darkTheme = dark, reduceMotion = true) { Box(Modifier.fillMaxSize().background(Popcorn.colors.page)) {
            DownloadFoldersScreen("movies", "Movies", services, owner, 96.dp, onBack, {}, {}, {}, initialKey = initialKey)
        } } }
        waitFor(if (failFolders) fallbackMessage(503) else "Harbor collection")
    }
    private fun open() { compose.onNodeWithText("Harbor collection").performClick(); waitFor("Harbor One") }
    private fun libraryMenu() { compose.onNodeWithContentDescription("Library view").performClick() }
    private fun action(label: String) { libraryMenu(); compose.onNodeWithText(label).performClick() }
    private fun waitEnabled(label: String) = compose.waitUntil(5_000) {
        compose.onAllNodes(hasText(label) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
    }
    private fun selectFirstVideo() {
        action("Select videos")
        compose.onNodeWithText("Select Harbor One").performClick()
        compose.onNodeWithText("Move to folder").performClick()
        compose.onNodeWithText("Archive").performClick()
        compose.onNodeWithText("Move selected").assertIsEnabled()
    }
    @Test fun sortAnnouncesAndMarksTheCurrentOrder() {
        show()
        val sort = compose.onNodeWithContentDescription("Sort folders")
        sort.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Name")).performClick()
        compose.onNode(hasText("Name") and isSelectable()).assertIsSelected()
        compose.onNodeWithText("Largest first").assertIsNotSelected().performClick()
        sort.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Largest first")).performClick()
        compose.onNode(hasText("Largest first") and isSelectable()).assertIsSelected()
        compose.onNodeWithText("Name").assertIsNotSelected()
    }
    @Test fun flatSourceContentsUseTheScopedPagedQuery() {
        show(); open()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Harbor Two"))
        compose.onNodeWithText("Harbor Two").assertExists()
        assertTrue(paths.any { it.startsWith("GET /api/items?") && it.contains("library_id=movies") && it.contains("download_group=download%3Aone") })
        assertTrue(paths.none { it.contains("/folders?") })
    }
    @Test fun folderSearchAndVideoSearchSurviveRecreationAndGuardedBackIndependently() {
        groups = groups + DownloadFolder("download:two", "Harbor lights", 2, 100, 2)
        show()
        val search = compose.onNode(hasSetTextAction())
        search.performTextInput("harB")
        waitFor("Harbor lights")
        compose.onNodeWithText("Archive").assertDoesNotExist()
        open()
        search.assertTextContains("").assertIsNotFocused()
        assertTrue(paths.none { "q=harB" in it })

        search.performTextInput("One")
        waitFor("Harbor One")
        selectFirstVideo()
        restoration.emulateSavedInstanceStateRestore()
        waitEnabled("Move selected")
        search.assertTextContains("One")
        assertTrue("q=One" in paths.last { it.startsWith("GET /api/items?") })
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Select Harbor One").assertIsOn()
        compose.onNodeWithText("Move selected").assertIsEnabled()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Clear selection").performClick()

        waitFor("Harbor lights")
        search.assertTextContains("harB")
        compose.onNodeWithText("Archive").assertDoesNotExist()
        compose.onNodeWithText("Harbor lights").performClick()
        waitFor("Harbor Two")
        search.assertTextContains("")
        compose.onNodeWithText("Move selected").assertDoesNotExist()
        val request = paths.last { it.startsWith("GET /api/items?") }
        assertTrue("download_group=download%3Atwo" in request)
        assertFalse("q=harB" in request || "q=One" in request)
        assertTrue(writes.isEmpty())
    }
    @Test fun toolbarBackRestoresFilteredFolderPositionAfterSortingVideos() {
        groups = groups + List(40) {
            DownloadFolder("download:shelf-$it", "Harbor shelf ${100 + it}", 2, 100, it.toLong())
        }
        show()
        compose.onNode(hasSetTextAction()).performTextInput("Harbor")
        waitFor("Harbor collection")
        val grid = compose.onNodeWithTag("folder results")
        grid.performScrollToKey("download:shelf-20")
        grid.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 37f) }
        val anchor = compose.onNodeWithText("Harbor shelf 121")
        val top = anchor.fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithText("Harbor shelf 122").performClick()
        waitFor("Harbor One")
        compose.onNodeWithContentDescription("Sort videos").performClick()
        compose.onNodeWithText("Recently added").performClick()
        waitFor("Harbor One")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Harbor shelf 121")
        assertEquals(top, anchor.fetchSemanticsNode().boundsInRoot.top, 1f)

        restoration.emulateSavedInstanceStateRestore()
        waitFor("Harbor shelf 121")
        assertEquals(top, anchor.fetchSemanticsNode().boundsInRoot.top, 1f)
        grid.performScrollToIndex(0)
        compose.onNode(hasSetTextAction()).assertTextContains("Harbor")
        compose.onNodeWithContentDescription("Sort folders")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Name"))
        compose.onNodeWithText("Archive").assertDoesNotExist()
    }
    @Test fun removedCollectionReturnsToFilteredFoldersUntilSearchIsCleared() {
        show()
        val search = compose.onNode(hasSetTextAction())
        search.performTextInput("Harbor")
        waitFor("Harbor collection")
        open()
        groups = groups.drop(1)
        action("Refresh folders")
        waitFor("No download folders match. New downloads appear here after import.")
        search.assertTextContains("Harbor")
        compose.onNodeWithText("Archive").assertDoesNotExist()
        compose.onNodeWithContentDescription("Clear search").performClick()
        waitFor("Archive")
        compose.onNodeWithText("Harbor collection").assertDoesNotExist()
        assertTrue(writes.isEmpty())
    }
    @Test fun refreshDropsDeletedCollectionAndReturnsToRemainingFolders() {
        show(); open()
        groups = groups.drop(1)
        action("Refresh folders")
        waitFor("Archive")
        compose.onNodeWithText("Harbor One").assertDoesNotExist()
        compose.onNodeWithText("This download folder has no videos yet.").assertDoesNotExist()
        assertTrue(writes.isEmpty())
    }
    @Test fun removedFeedCollectionGoesBackWithoutRequestingItsVideosAgain() {
        var returned = false
        show(initialKey = "download:one", onBack = { returned = true })
        waitFor("Harbor One")
        val before = paths.count { it.startsWith("GET /api/items?") }
        groups = groups.drop(1)
        action("Refresh folders")
        compose.waitUntil(5_000) { returned }
        assertEquals(before, paths.count { it.startsWith("GET /api/items?") })
        assertTrue(writes.isEmpty())
    }
    @Test fun bulkMoveSendsExactSelectedIdsAndFailureKeepsSelection() {
        failMove = true
        show(); open()
        compose.onNodeWithText("Select videos").assertDoesNotExist()
        action("Select videos")
        compose.onNodeWithText("Select shown").performClick()
        compose.onNodeWithText("Move to folder").performClick()
        compose.onNodeWithText("Archive").assertIsNotSelected().performClick()
        compose.onNodeWithText("Archive").performClick()
        compose.onNode(hasText("Archive") and isSelectable()).assertIsSelected().performClick()
        compose.onNodeWithText("Move selected").performClick()
        waitFor("A video moved. Refresh and select it again.")
        compose.onNodeWithText("2 selected").assertExists()
        assertTrue(writes.single().contains("\"item_ids\":[\"one\",\"two\"]"))
        assertTrue(writes.single().contains("custom:archive"))
    }
    @Test fun createFolderOpensTheNewEmptyCollection() {
        show()
        action("New folder…")
        compose.onNodeWithText("Folder name").performTextInput("My collection")
        compose.onNodeWithText("Create folder").performClick()
        waitFor("My collection")
        assertTrue(writes.single().contains("My collection"))
        assertTrue(writes.single().contains("name"))
    }
    @Test fun collectionsDefaultToCollapsedAndCanRestoreFolderHierarchy() {
        show(); open()
        assertFalse(paths.last { it.startsWith("GET /api/items?") }.contains("download_folder="))
        compose.onNodeWithText("Clips").assertDoesNotExist()
        compose.onNodeWithText("Download folders").assertDoesNotExist()
        action("Show subfolders")
        waitFor("Clips")
        compose.onNodeWithText("1 video · 100 B").assertIsDisplayed()
        assertTrue(paths.last { it.startsWith("GET /api/items?") }.contains("download_folder="))
        val itemRequests = paths.count { it.startsWith("GET /api/items?") }
        action("Collapse subfolders")
        compose.waitUntil(5_000) { paths.count { it.startsWith("GET /api/items?") } > itemRequests }
        assertFalse(paths.last { it.startsWith("GET /api/items?") }.contains("download_folder="))
        assertTrue(writes.isEmpty())
    }
    @Test fun renameRequiresTheExplicitPhysicalPreview() {
        show();open();action("Rename folder…")
        compose.onNodeWithText("Folder name").performTextReplacement("Renamed")
        compose.onNodeWithText("Preview rename").performClick();waitFor("Rename on your server")
        assertTrue(paths.none{it.endsWith("/rename")})
        compose.onNodeWithText("Rename on your server").performClick()
        compose.waitUntil(5_000){paths.any{it.endsWith("/rename")}}
        assertTrue(writes.last().contains("rename-proof"))
    }
    @Test fun nestedFolderUsesItsOwnScopedQuery() {
        show(); open(); action("Show subfolders"); waitFor("Clips"); compose.onNodeWithText("Clips").performClick()
        compose.waitUntil(5_000){paths.any{it.contains("download_folder=Clips")}}
        assertTrue(writes.isEmpty())
    }
    @Test fun breadcrumbRequiresConsentBeforeClearingChildSelectionAndDestination() {
        show(); open(); action("Show subfolders"); waitFor("Clips")
        compose.onNodeWithText("Clips").performClick()
        waitFor("Short clip")
        action("Select videos")
        compose.onNodeWithText("Select shown").performClick()
        compose.onNodeWithText("Move to folder").performClick()
        compose.onNodeWithText("Archive").performClick()
        compose.onNodeWithText("Move selected").assertIsEnabled()
        compose.onNodeWithText("Harbor collection").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Select Short clip").assertIsOn()
        compose.onNodeWithText("Move selected").assertIsEnabled()
        compose.onNodeWithText("Harbor collection").performClick()
        compose.onNodeWithText("Clear selection").performClick()
        waitFor("Harbor One")
        compose.onNodeWithText("Move selected").assertDoesNotExist()
        action("Select videos")
        compose.onNodeWithText("0 selected").assertExists()
        compose.onNodeWithText("Move selected").assertIsNotEnabled()
        compose.onNodeWithText("Select shown").performClick()
        compose.onNodeWithText("Move to folder").performClick()
        compose.onNodeWithText("Archive").performClick()
        compose.onNodeWithText("Move selected").performClick()
        compose.waitUntil(5_000) { writes.isNotEmpty() }
        assertTrue(writes.single().contains("\"item_ids\":[\"one\",\"two\"]"))
    }
    @Test fun queryChangeKeepsSelectionAndDestinationUntilConfirmed() {
        show(); open(); selectFirstVideo()
        val search = compose.onNode(hasSetTextAction())
        search.performTextInput("Two")
        compose.onNodeWithText("Cancel").performClick()
        search.assertTextContains("")
        compose.onNodeWithText("Select Harbor One").assertIsOn()
        compose.onNodeWithText("Move selected").assertIsEnabled()
        search.performTextReplacement("Two")
        compose.onNodeWithText("Clear selection?").assertIsDisplayed()
        assertTrue(paths.none { "q=Two" in it })
        videos = videos.takeLast(1)
        compose.onNodeWithText("Clear selection").performClick()
        waitEnabled("Select shown")
        assertTrue(paths.any { "q=Two" in it })
        search.assertTextContains("Two")
        compose.onNodeWithText("0 selected").assertIsDisplayed()
        compose.onNodeWithText("Move to folder").assertIsDisplayed()
        compose.onNodeWithText("Move selected").assertIsNotEnabled()
        assertTrue(writes.isEmpty())
    }
    @Test fun systemAndToolbarBackProtectTheSameSelection() {
        var exits = 0
        show(initialKey = "download:one", onBack = { exits++ })
        waitFor("Harbor One")
        selectFirstVideo()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Select Harbor One").assertIsOn()
        compose.onNodeWithText("Move selected").assertIsEnabled()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(0, exits)
        compose.onNodeWithText("Clear selection").performClick()
        assertEquals(1, exits)
        assertTrue(writes.isEmpty())
    }
    @Test fun changingHierarchyAndOpeningAChildWaitForConsent() {
        show(); open(); selectFirstVideo()
        action("Show subfolders")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Move selected").assertIsEnabled()
        assertTrue(paths.none { "download_folder=" in it })
        action("Show subfolders")
        compose.onNodeWithText("Clear selection").performClick()
        waitFor("Clips")
        selectFirstVideo()
        compose.onNodeWithText("Clips").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Select Harbor One").assertIsOn()
        assertTrue(paths.none { "download_folder=Clips" in it })
        compose.onNodeWithText("Clips").performClick()
        compose.onNodeWithText("Clear selection").performClick()
        waitFor("Short clip")
        compose.onNodeWithText("Move selected").assertDoesNotExist()
    }
    @Test fun pinnedActionsMoveExactSelectionAfterPageRetry() {
        videos = videos + List(59) { Item("extra-$it", title = "Extra $it", kind = MediaKind.Video) }
        failNextPage = true
        show(); open(); selectFirstVideo()
        val grid = compose.onNodeWithTag("folder results")
        grid.performScrollToKey("more")
        compose.onNodeWithText("Select Harbor One").assertDoesNotExist()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithText("Load more videos").performClick()
        waitEnabled("Retry loading videos")
        compose.onNodeWithText(fallbackMessage(503)).assertIsDisplayed()
        failNextPage = false
        compose.onNodeWithText("Retry loading videos").performScrollTo().performClick()
        waitEnabled("Move selected")
        grid.performScrollToKey("extra-58")
        compose.onNodeWithText("Select Extra 58").performClick()
        compose.onNodeWithText(fallbackMessage(503)).assertDoesNotExist()
        assertEquals(2, paths.count { "cursor=60" in it })
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        compose.onNodeWithText("Select shown").assertIsDisplayed()
        compose.onNodeWithText("Clear").assertIsDisplayed()
        compose.onNodeWithText("Archive").assertIsDisplayed()
        compose.onNodeWithText("Move selected").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { writes.isNotEmpty() }
        assertTrue(writes.single().contains("\"item_ids\":[\"one\",\"extra-58\"]"))
    }
    @Test fun initialFolderFailureOffersInlineRefreshInsteadOfEmptyState() {
        failFolders = true
        show()
        compose.onNodeWithText("No download folders match.", substring = true).assertDoesNotExist()
        failFolders = false
        compose.onNodeWithText("Refresh folders").assertIsDisplayed().performClick()
        waitFor("Harbor collection")
        compose.onNodeWithText(fallbackMessage(503)).assertDoesNotExist()
    }
    @Test fun failedRefreshRetriesInlineWithoutLosingSelection() {
        show(); open(); selectFirstVideo()
        failFolders = true
        action("Refresh folders")
        waitFor(fallbackMessage(503))
        waitEnabled("Refresh folders")
        compose.onNodeWithText(fallbackMessage(503)).assertIsDisplayed()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithText("Move selected").assertIsNotEnabled()
        failFolders = false
        compose.onNodeWithText("Refresh folders").performClick()
        waitEnabled("Move selected")
        compose.onNodeWithText("Select Harbor One").assertIsOn()
        compose.onNodeWithText(fallbackMessage(503)).assertDoesNotExist()
        assertTrue(writes.isEmpty())
    }
    @Test fun reconnectDuringPagingWaitsAndReplaysBothPages() {
        videos = videos + List(59) { Item("extra-$it", title = "Extra $it", kind = MediaKind.Video) }
        show(); open(); selectFirstVideo()
        val before = paths.count { it.endsWith("/download-folders") }
        val held = CountDownLatch(1)
        holdNextPage = held
        try {
            compose.onNodeWithTag("folder results").performScrollToKey("more")
            compose.onNodeWithText("Load more videos").performClick()
            compose.waitUntil(5_000) { paths.any { "cursor=60" in it } }
            compose.runOnIdle { assertTrue(reconnects.tryEmit(Unit)) }
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithText("1 selected").assertIsDisplayed()
            compose.onNodeWithText("Move selected").assertIsNotEnabled()
            assertEquals(before, paths.count { it.endsWith("/download-folders") })
        } finally {
            held.countDown()
        }
        compose.waitUntil(5_000) { paths.count { "cursor=60" in it } == 2 }
        waitEnabled("Move selected")
        assertEquals(before + 1, paths.count { it.endsWith("/download-folders") })
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithText("Select shown").performClick()
        compose.onNodeWithText("61 selected").assertIsDisplayed()
    }
    @Test fun refreshDropsMissingVideosAndRequiresChoosingDestinationAgain() {
        show(); open(); action("Select videos")
        compose.onNodeWithText("Select shown").performClick()
        compose.onNodeWithText("Move to folder").performClick()
        compose.onNodeWithText("Archive").performClick()
        videos = videos.takeLast(1)
        action("Refresh folders")
        waitFor("1 selected")
        compose.onNodeWithText("Move selected").assertIsNotEnabled()
        compose.onNodeWithText("Move to folder").performClick()
        compose.onNodeWithText("Archive").performClick()
        compose.onNodeWithText("Move selected").performClick()
        compose.waitUntil(5_000) { writes.isNotEmpty() }
        assertTrue(writes.single().contains("\"item_ids\":[\"two\"]"))
    }
    @Test fun chosenCollectionIncludesNestedVideosAndBackExitsToTheFeed() {
        var returned = false
        show(initialKey = "download:one", onBack = { returned = true })
        waitFor("Harbor One")
        val request = paths.last { it.startsWith("GET /api/items?") }
        assertTrue(request.contains("download_group=download%3Aone"))
        assertFalse(request.contains("download_folder="))
        assertTrue(paths.none { it.contains("/contents?") })
        libraryMenu()
        compose.onNodeWithText("Show subfolders").assertIsDisplayed().performClick()
        action("Collapse subfolders")
        compose.onNodeWithContentDescription("Back").performClick()
        assertTrue(returned)
        assertTrue(writes.isEmpty())
    }
    @Test fun collectionDescendantsLight() { show(initialKey = "download:one"); waitFor("Harbor One"); compose.onRoot().captureRoboImage("src/test/screenshots/collection-descendants-light.png") }
    @Test fun collectionDescendantsDark() { show(dark = true, initialKey = "download:one"); waitFor("Harbor One"); compose.onRoot().captureRoboImage("src/test/screenshots/collection-descendants-dark.png") }
    @Test fun membersCanBrowseButCannotEdit() {
        show(owner = false); open(); libraryMenu()
        compose.onNodeWithText("New subfolder…").assertDoesNotExist()
        compose.onNodeWithText("Rename folder…").assertDoesNotExist()
        compose.onNodeWithText("Select videos").assertDoesNotExist()
        compose.onNodeWithText("Flatten files…").assertDoesNotExist()
    }
    @Test fun flattenRequiresPreviewAndExplicitConfirmation() {
        show(); open()
        action("Flatten files…")
        waitFor("Move files")
        assertTrue(paths.none { it.endsWith("/flatten") })
        compose.onNodeWithText("Destination: Movies/Harbor collection").assertExists()
        compose.onNodeWithText("Move files").performClick()
        waitFor("1 video organized.")
        assertTrue(writes.last().contains("confirmed-preview"))
        assertTrue(paths.any { it.endsWith("/flatten") })
    }
    @Test fun blockedFlattenDisablesConfirmation() {
        blockFlatten = true; show(); open()
        action("Flatten files…"); waitFor("Move files")
        compose.onNodeWithText("Move files").assertIsNotEnabled()
        assertTrue(paths.none { it.endsWith("/flatten") })
    }
    @Test fun flattenPreviewDark() { show(dark = true); open(); action("Flatten files…"); waitFor("Move files"); compose.onRoot().captureRoboImage("src/test/screenshots/download-folder-flatten-dark.png") }
    @Test fun flattenPreviewLight() { show(); open(); action("Flatten files…"); waitFor("Move files"); compose.onRoot().captureRoboImage("src/test/screenshots/download-folder-flatten-light.png") }
    @Test fun foldersLight() { show(); compose.onRoot().captureRoboImage("src/test/screenshots/download-folders-light.png") }
    @Test fun foldersDark() { show(dark = true); compose.onRoot().captureRoboImage("src/test/screenshots/download-folders-dark.png") }
    @Test fun contentsLight() { show(); open(); compose.onRoot().captureRoboImage("src/test/screenshots/download-folder-videos-light.png") }
    @Test fun contentsDark() { show(dark = true); open(); compose.onRoot().captureRoboImage("src/test/screenshots/download-folder-videos-dark.png") }
}
