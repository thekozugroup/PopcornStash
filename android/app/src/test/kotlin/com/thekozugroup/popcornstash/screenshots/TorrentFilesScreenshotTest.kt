package com.thekozugroup.popcornstash.screenshots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.thekozugroup.popcornstash.data.api.TorrentFile
import com.thekozugroup.popcornstash.data.api.TorrentFileKind
import com.thekozugroup.popcornstash.feature.downloads.DownloadsSamples
import com.thekozugroup.popcornstash.feature.downloads.TorrentFilesSheet
import com.thekozugroup.popcornstash.feature.downloads.TorrentFilesState
import com.thekozugroup.popcornstash.feature.downloads.TorrentRuleDraft
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalRoborazziApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = PHONE)
class TorrentFilesScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val files = listOf(
        TorrentFile(2, "Harbor Lights/Harbor Lights (2019).mkv", 8_000_000_000L, TorrentFileKind.Video, true),
        TorrentFile(5, "Harbor Lights/Subtitles/English.srt", 54_000, TorrentFileKind.Subtitle, true),
        TorrentFile(8, "Harbor Lights/Subtitles/Spanish.srt", 52_000, TorrentFileKind.Subtitle, false),
        TorrentFile(9, "Harbor Lights/Artwork/poster.jpg", 430_000, TorrentFileKind.Image, false),
        TorrentFile(12, "Harbor Lights/Read me.txt", 800, TorrentFileKind.Other, false),
    )
    private val ready = TorrentFilesState(
        DownloadsSamples.downloading.copy(name = "Harbor Lights (2019)"),
        loading = false,
        ready = true,
        reviewRequired = true,
        files = files,
        selected = setOf(2),
    )

    private fun capture(name: String, state: TorrentFilesState = ready, dark: Boolean = false, checkContent: () -> Unit = {}) {
        compose.setContent {
            PopcornTheme(darkTheme = dark, reduceMotion = true) {
                Box(Modifier.fillMaxSize().background(Popcorn.colors.page)) {
                    TorrentFilesSheet(state, {}, {}, {}, {})
                }
            }
        }
        compose.waitForIdle()
        checkContent()
        captureScreenRoboImage(screenshot(name))
    }

    private val transfer = ready.copy(
        download = DownloadsSamples.downloading.copy(
            name = "Synthetic transfer", progress = 0.93,
            doneBytes = 2_790_000_000L, totalBytes = 3_000_000_000L,
            downBps = 0, upBps = 0, peers = 0, etaS = null,
        ),
        reviewRequired = false,
        files = listOf(
            TorrentFile(2, "clip-a.mkv", 1_000_000_000, TorrentFileKind.Video, true, verifiedBytes = 1_000_000_000, complete = true),
            TorrentFile(5, "clip-b.mkv", 1_000_000_000, TorrentFileKind.Video, true, verifiedBytes = 930_000_000, complete = false),
            TorrentFile(8, "captions.srt", 20_000, TorrentFileKind.Subtitle, false, verifiedBytes = 400, complete = false),
            TorrentFile(12, "clip-c.mkv", 1_000_000_000, TorrentFileKind.Video, true, verifiedBytes = 860_000_000, complete = false),
        ),
        selected = setOf(2, 5, 12),
    )

    private fun captureTransfer(name: String, dark: Boolean = false) = capture(name, transfer, dark) {
        compose.onNodeWithText("Finish completed").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("93%", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Skipped", substring = true).assertIsDisplayed()
        for (file in transfer.files) {
            val skip = compose.onNodeWithContentDescription("Skip ${file.path}")
            if (file.selected && file.isVerifiedIncomplete) skip.assertIsDisplayed().assertIsEnabled()
            else skip.assertDoesNotExist()
        }
    }

    @Test fun transferPhoneLight() = captureTransfer("torrent-transfer-phone-light")

    @Test @Config(qualifiers = "w800dp-h1100dp-xhdpi")
    fun transferTabletDark() = captureTransfer("torrent-transfer-tablet-dark", dark = true)

    @Test
    fun transferLongPath() = capture("torrent-transfer-long-path-light", transfer.copy(
        files = transfer.files.map { file ->
            if (file.index == 5) file.copy(path = "Harbor Lights/Behind the scenes/Location scouting/Original camera footage/clip-b.mkv")
            else file
        },
    )) {
        compose.onNodeWithText("Show full path").assertIsDisplayed().assertIsEnabled()
    }

    @Test @Config(qualifiers = "w640dp-h320dp-land-xxhdpi", fontScale = 2.0f)
    fun shortWindowReview() = capture("torrent-files-landscape-dark", ready, dark = true) {
        compose.onNodeWithTag("torrent file list").performScrollToKey(12)
        compose.onNodeWithContentDescription("1 of 5 selected").assertIsDisplayed()
        compose.onNodeWithText("Start download").assertIsDisplayed()
    }

    private fun captureFilters(name: String, dark: Boolean) = capture(
        name,
        ready.copy(draft = TorrentRuleDraft(enabled = true, include = "Harbor", minimum = "500")),
        dark = dark,
    ) {
        compose.onNodeWithText("Filter").performScrollTo().assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("Hide name filters").assertIsDisplayed()
        compose.onNodeWithText("Name contains").assertIsDisplayed()
        compose.onNodeWithText("Name excludes").assertIsDisplayed()
    }

    @Test fun filtersLight() = captureFilters("torrent-files-filters-light", dark = false)
    @Test fun filtersDark() = captureFilters("torrent-files-filters-dark", dark = true)

    private fun captureDefaultReview(name: String, dark: Boolean = false) = capture(name, dark = dark) {
        compose.onNodeWithText("Match file types").assertIsDisplayed()
        compose.onNodeWithText("Minimum (MB)").assertIsDisplayed()
        compose.onNodeWithText("Maximum (MB)").assertIsDisplayed()
        compose.onNodeWithText("Filter").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("Name filters").assertIsDisplayed()
        compose.onNodeWithText("Name contains").assertDoesNotExist()
        compose.onNodeWithTag("torrent file 2").assertIsDisplayed()
    }

    @Test fun filesLight() = captureDefaultReview("torrent-files-light")
    @Test fun filesDark() = captureDefaultReview("torrent-files-dark", dark = true)
    @Test fun noFilesSelectedLight() = capture("torrent-files-empty-light", ready.copy(selected = emptySet()))
    @Test fun metadataPendingDark() = capture("torrent-files-pending-dark", ready.copy(ready = false, files = emptyList(), selected = emptySet()), dark = true)
    @Test
    @Config(qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 2.0f)
    fun largeTextLight() = capture("torrent-files-large-text-light") {
        compose.onNodeWithText("Find files").assertIsDisplayed()
        compose.onNodeWithTag("torrent file 2").assertIsDisplayed()
    }
}
