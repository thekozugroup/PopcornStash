package com.thekozugroup.popcornstash.feature.library

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thekozugroup.popcornstash.feature.library.LibraryViewModel.Content
import com.thekozugroup.popcornstash.navigation.AppShell
import com.thekozugroup.popcornstash.navigation.Tab
import com.thekozugroup.popcornstash.screenshots.assertNothingUnderTheToolbar
import com.thekozugroup.popcornstash.testing.SampleMedia
import com.thekozugroup.popcornstash.testing.WithSampleImages
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w320dp-h640dp-mdpi")
class LibraryScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val movies = Content.Items(ItemSort.Added, Paged(SampleMedia.recentMovies))

    private fun show(actions: LibraryActions, content: Content = movies, owner: Boolean = true) {
        val library = SampleMedia.movies
        compose.setContent {
            PopcornTheme(reduceMotion = true) {
                WithSampleImages {
                    AppShell(initialTab = Tab.Home) { page ->
                        if (page.tab == Tab.Home) LibraryScreen(
                            library.name, library.icon, LibraryViewModel.Ui(library, content), owner, page.bottomClearance, actions,
                        )
                    }
                }
            }
        }
    }

    @Test fun compactOwnerKeepsTitleSortAndSearchWithManagementInLibraryView() {
        val calls = mutableListOf<String>()
        show(LibraryActions(
            view = { calls += it.label }, folders = { calls += "folders" }, edit = { calls += "edit" },
            search = { calls += "search" }, sort = { calls += it.label },
        ))
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Movies").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse(layouts.single().isLineEllipsized(0))
        for (label in listOf("Back", "Sort", "Search library", "Library view")) {
            compose.onNodeWithContentDescription(label).assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
        }
        compose.onNodeWithContentDescription("Search library").performClick()
        compose.onNodeWithContentDescription("Sort").performClick()
        compose.onNodeWithText("Title").performClick()
        for (label in listOf("Organize files", "Edit library", "Folder view")) {
            compose.onNodeWithContentDescription("Library view").performClick()
            compose.onNodeWithText("All videos").assertIsSelected()
            compose.onNodeWithText(label).performClick()
        }
        assertEquals(listOf("search", "Title", "folders", "edit", "Folder view"), calls)
    }

    @Test fun compactMemberCanBrowseWithoutOwnerActions() {
        var browsed = false
        show(LibraryActions(view = {}, folders = { browsed = true }), owner = false)
        compose.onNodeWithContentDescription("Edit library").assertDoesNotExist()
        compose.onNodeWithContentDescription("Library view").performClick()
        compose.onNodeWithText("Edit library").assertDoesNotExist()
        compose.onNodeWithText("Organize files").assertDoesNotExist()
        compose.onNodeWithText("Browse folders").performClick()
        assertTrue(browsed)
    }

    @Test
    @Config(qualifiers = "w840dp-h640dp-land-mdpi", fontScale = 2f)
    fun wideOwnerKeepsDirectActionsBesideTheRail() {
        show(LibraryActions(view = {}))
        for (label in listOf("Sort", "Search library", "Organize files", "Edit library", "Library view")) {
            compose.onNodeWithContentDescription(label).assertIsDisplayed().assertHasClickAction()
        }
        compose.onNodeWithContentDescription("Library view").performClick()
        compose.onNodeWithText("All videos").assertIsSelected()
        compose.onNodeWithText("Organize files").assertDoesNotExist()
        compose.onNodeWithText("Edit library").assertDoesNotExist()
    }

    private fun tapAboveDock(text: String) {
        compose.onNode(hasScrollAction() and hasAnyAncestor(hasTestTag("library page")))
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 2_000f) }
        val button = compose.onNodeWithText(text).assertIsDisplayed()
        val visible = button.fetchSemanticsNode().boundsInRoot
        assertTrue(visible.height >= 48 * compose.density.density)
        assertTrue(visible.top >= compose.onNodeWithTag("library page").fetchSemanticsNode().boundsInRoot.top)
        compose.assertNothingUnderTheToolbar(clearance = 16.dp)
        button.performTouchInput { click() }
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w480dp-h240dp-land-mdpi", fontScale = 2f)
    fun shortFailureScrollsRetryAboveDock() {
        var retries = 0
        show(LibraryActions(view = {}, retry = { retries++ }), Content.Failed("Check the connection and try again."))
        tapAboveDock("Try again")
        assertEquals(1, retries)
    }

    @Test
    @Config(qualifiers = "w480dp-h240dp-land-mdpi", fontScale = 2f)
    fun shortEmptyLibraryScrollsEditAboveDock() {
        var edits = 0
        show(LibraryActions(view = {}, edit = { edits++ }), Content.Items(ItemSort.Added, Paged(emptyList())))
        tapAboveDock("Edit library")
        assertEquals(1, edits)
    }
}
