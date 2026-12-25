package com.thekozugroup.popcornstash.feature.downloads

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thekozugroup.popcornstash.data.api.DownloadKind
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PublishingUploadRowTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun queuedUploadOnlyShowsRecoveryWhileQueuedLinksKeepTheirActions() {
        val file = DownloadsSamples.queued.copy(kind = DownloadKind.Upload, progress = 1.0, error = null)
        val row = mutableStateOf(file)
        assertFalse(file.canPause())
        compose.setContent {
            PopcornTheme(darkTheme = false, reduceMotion = true) {
                DownloadRow(row.value, busy = false, onPauseOrResume = {}, onRemove = {})
            }
        }
        compose.onNodeWithText("Finishing upload").assertIsDisplayed()
        compose.onNodeWithText("The server will retry. Check storage if this continues.").assertIsDisplayed()
        compose.runOnIdle { row.value = file.copy(error = "Check write permissions. The server will retry.") }
        compose.onNodeWithText("Check write permissions. The server will retry.").assertIsDisplayed()
        compose.onNodeWithText("The server will retry. Check storage if this continues.").assertDoesNotExist()
        compose.onNodeWithContentDescription("${file.name} progress").assertDoesNotExist()
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)

        compose.runOnIdle { row.value = file.copy(kind = DownloadKind.Http) }
        compose.onNodeWithContentDescription("Pause ${file.name}").assertIsDisplayed()
        compose.onNodeWithContentDescription("More for ${file.name}").performClick()
        compose.onNodeWithText("Remove").assertIsDisplayed()
    }
}
