package com.thekozugroup.popcornstash.share

import com.thekozugroup.popcornstash.testing.hasPlainText
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thekozugroup.popcornstash.data.api.Download
import com.thekozugroup.popcornstash.data.api.DownloadKind
import com.thekozugroup.popcornstash.data.api.DownloadState
import com.thekozugroup.popcornstash.feature.downloads.findLink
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
class ShareSheetTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val actions = ShareActions(
        onAddLink = { calls += "add" },
        onUpload = { calls += "upload" },
        onOpenApp = { calls += "open app" },
        onOpenDownloads = { calls += "open downloads" },
        onReviewFiles = { calls += "review ${it.id}" },
        onClose = { calls += "close" },
    )

    private fun show(state: ShareSheetState) {
        compose.setContent { PopcornTheme(darkTheme = false, reduceMotion = true) { ShareSheetContent(state, actions) } }
        compose.waitForIdle()
    }

    private fun assertWrappedInFull(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertEquals(text, layout.layoutInput.text.text)
        assertTrue(layout.lineCount > 2)
        assertFalse(layout.hasVisualOverflow)
    }

    @Test
    @Config(qualifiers = "w480dp-h240dp-land-mdpi", fontScale = 2f)
    fun fullLinkCanBeCheckedBeforeAdding() {
        val url = "https://example.org/sample.mp4?part=" + "abc123".repeat(24) + "&end=%2Ffinal"
        show(ShareSheetState.Link(findLink(url)!!))
        compose.onNodeWithText("Show full link").performScrollTo().assertIsDisplayed().performClick()
        assertWrappedInFull(url)
        compose.onNodeWithText("Show less").performScrollTo().performClick()
        assertTrue(calls.isEmpty())
        compose.onNodeWithText("Add to Downloads").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf("add"), calls)
    }

    @Test
    @Config(qualifiers = "w480dp-h240dp-land-mdpi", fontScale = 2f)
    fun busyLinkDisablesAddAndCancel() {
        val link = findLink("https://example.org/sample.torrent")!!
        show(ShareSheetState.Link(link, busy = true))
        compose.onNodeWithText("Add to Downloads").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "w480dp-h240dp-land-mdpi", fontScale = 2f)
    fun allNamesAndUploadActionsAreReachable() {
        val files = (1..8).map { SharedFile("content://sample/$it", "sample".repeat(14) + "-$it.jpg", 1200) }
        show(ShareSheetState.Files(files, refused = 1, userName = "Test", server = "example.org"))
        val list = compose.onNodeWithTag("shared files")
        assertWrappedInFull(files.first().name)
        list.performScrollToNode(hasText("Show all 8 files"))
        compose.onNodeWithText("Show all 8 files").performScrollTo().assertIsDisplayed().performClick()
        for (file in files.drop(3)) {
            list.performScrollToNode(hasText(file.name))
            assertWrappedInFull(file.name)
        }
        list.performScrollToNode(hasText("Upload"))
        assertTrue(calls.isEmpty())
        compose.onNodeWithText("Upload").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Cancel").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf("upload", "close"), calls)
    }

    @Test
    @Config(qualifiers = "w480dp-h240dp-land-mdpi", fontScale = 2f)
    fun busyUploadDisablesConfirmationAndCancel() {
        val file = SharedFile("content://sample/1", "sample.jpg")
        show(ShareSheetState.Files(listOf(file), 0, "Test", "example.org", busy = true))
        compose.onNodeWithTag("shared files").performScrollToNode(hasText("Upload"))
        compose.onNodeWithText("Upload").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun emptyBatchCannotBeUploaded() {
        show(ShareSheetState.Files(emptyList(), 1, "Test", "example.org"))
        compose.onNodeWithText("Upload").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "w480dp-h240dp-land-mdpi", fontScale = 2f)
    fun unusableShareCanBeClosed() {
        show(ShareSheetState.Unusable(refused = 1))
        compose.onNodeWithText("Close").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf("close"), calls)
    }

    @Test
    @Config(qualifiers = "w480dp-h144dp-land-mdpi", fontScale = 2f)
    fun checkingHasAScrollContainer() {
        show(ShareSheetState.Checking)
        compose.onNode(hasScrollAction()).assertExists()
    }

    @Test
    fun aLinkIsAddedOnlyWhenThePersonSaysSo() {
        show(ShareSheetState.Link(findLink("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Harbor+Lights")!!))
        compose.onNodeWithText("Add to Downloads?").assertIsDisplayed()
        compose.onNodeWithText("Magnet link. Downloads as a torrent, only through the VPN.").assertIsDisplayed()
        compose.onNodeWithText("Start download", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Add to Downloads").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("add", "close"), calls)
    }

    @Test
    fun anAddedLinkOffersDownloads() {
        val web = Download("web", DownloadKind.Http, "a.mp4", state = DownloadState.Downloading)
        show(ShareSheetState.Link(findLink("https://example.org/a.mp4")!!, added = web))
        compose.onNodeWithText("Added to Downloads").assertIsDisplayed()
        compose.onNodeWithText("Review files").assertDoesNotExist()
        compose.onNodeWithText("Done").assertIsDisplayed()
        compose.onNodeWithText("Open Downloads").performClick()
        assertEquals(listOf("open downloads"), calls)
    }

    @Test
    fun addedMagnetOffersReviewInsteadOfDone() {
        val magnet = findLink("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567")!!
        val added = Download("shared", DownloadKind.Torrent, "Sample", state = DownloadState.Queued)
        show(ShareSheetState.Link(magnet, added = added))
        compose.onNodeWithText("Start download", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Done").assertDoesNotExist()
        compose.onNodeWithText("Review files").performClick()
        assertEquals(listOf("review shared"), calls)
    }

    @Test
    @Config(qualifiers = "w480dp-h240dp-land-mdpi", fontScale = 2f)
    fun laterClosesWithoutOpeningOrStartingTheTorrent() {
        val added = Download("shared", DownloadKind.Torrent, "Sample", state = DownloadState.Paused)
        show(ShareSheetState.Link(findLink("https://example.org/sample.torrent")!!, added = added))
        compose.onNodeWithText("Review files").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Later").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf("close"), calls)
    }

    @Test
    fun filesNameThreeAndCountTheRestAndSayWhoUploads() {
        val files = (1..5).map { SharedFile("content://m/$it", "PXL_2026101${it}_1815.jpg", 2_400_000L, "image/jpeg") }
        show(ShareSheetState.Files(files, refused = 0, userName = "Ana Ribeiro", server = "stash.example.com"))
        compose.onNodeWithText("Upload 5 files?").assertIsDisplayed()
        compose.onNodeWithText("PXL_20261013_1815.jpg").assertIsDisplayed()
        compose.onNodeWithText("Show all 5 files").assertIsDisplayed()
        compose.onNodeWithText(files.last().name).assertDoesNotExist()
        compose.onNode(hasPlainText("Uploads as Ana Ribeiro to stash.example.com.")).assertIsDisplayed()
        compose.onNodeWithText("Upload").performClick()
        assertEquals(listOf("upload"), calls)
    }

    @Test
    @Config(qualifiers = "w480dp-h240dp-land-mdpi", fontScale = 2f)
    fun signedOutAsksToSignInFirst() {
        show(ShareSheetState.SignedOut)
        compose.onNodeWithText("Sign in to PopcornStash first.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Open PopcornStash").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf("open app"), calls)
    }
}
