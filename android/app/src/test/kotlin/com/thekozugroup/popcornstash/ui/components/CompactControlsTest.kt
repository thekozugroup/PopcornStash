package com.thekozugroup.popcornstash.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CompactControlsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun clearingSearchRestoresHintAndRespectsDisabledState() {
        val value = mutableStateOf("")
        val enabled = mutableStateOf(true)
        compose.setContent {
            PopcornTheme {
                SearchField(value.value, { value.value = it }, "Find titles", enabled = enabled.value)
            }
        }
        compose.onNodeWithText("Find titles").assertExists()
        compose.onNodeWithContentDescription("Clear search").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertTouchHeightIsEqualTo(48.dp).performTextInput("abc")
        compose.runOnIdle { assertEquals("abc", value.value); enabled.value = false }
        compose.onNodeWithContentDescription("Clear search").assertIsNotEnabled()
        compose.runOnIdle { enabled.value = true }
        compose.onNodeWithContentDescription("Clear search").assertTouchHeightIsEqualTo(48.dp).performClick()
        compose.runOnIdle { assertEquals("", value.value) }
        compose.onNodeWithText("Find titles").assertExists()
    }

    @Test fun compactActionsKeepFullTouchHeight() {
        compose.setContent {
            PopcornTheme {
                Column {
                    PrimaryButton("Add", {})
                    SecondaryButton("Browse", {})
                }
            }
        }
        compose.onNodeWithText("Add").assertTouchHeightIsEqualTo(48.dp)
        compose.onNodeWithText("Browse").assertTouchHeightIsEqualTo(48.dp)
    }
}
