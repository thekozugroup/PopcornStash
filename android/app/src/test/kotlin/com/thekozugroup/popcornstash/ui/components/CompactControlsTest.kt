package com.thekozugroup.popcornstash.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thekozugroup.popcornstash.ui.icons.PopcornIcons
import com.thekozugroup.popcornstash.ui.theme.Popcorn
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

    @Test fun onlyTheKeyboardFocusedButtonHasAnOutlineInLight() = checkFocus(dark = false)
    @Test fun onlyTheKeyboardFocusedButtonHasAnOutlineInDark() = checkFocus(dark = true)

    @Test fun confirmationKeyboardFocusIsVisibleOnEachChoice() {
        lateinit var inputMode: InputModeManager
        var ring = Color.Unspecified
        compose.setContent {
            PopcornTheme {
                ConfirmDialog("Remove download?", "Remove", {}, {}, destructive = true) {
                    ring = Popcorn.colors.focus
                    // A dialog has its own window and input mode.
                    inputMode = LocalInputModeManager.current
                    androidx.compose.material3.Text("Keep the imported files.")
                }
            }
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        val choices = listOf(compose.onNodeWithText("Cancel"), compose.onNodeWithText("Remove"))
        for (current in choices) {
            current.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
            for (button in choices) {
                val pixels = button.captureToImage().toPixelMap()
                val outlined = (0 until pixels.width / 4).any { x ->
                    pixels[x, pixels.height / 2].toArgb() == ring.toArgb()
                }
                assertEquals(button == current, outlined)
            }
        }
    }

    private fun checkFocus(dark: Boolean) {
        lateinit var inputMode: InputModeManager
        var ring = Color.Unspecified
        compose.setContent {
            PopcornTheme(darkTheme = dark) {
                inputMode = LocalInputModeManager.current
                ring = Popcorn.colors.focus
                Column {
                    PrimaryButton("Add", {})
                    SecondaryButton("Browse", {})
                    QuietButton("Cancel", {})
                    Box(Modifier.testTag("Tile with gutter").padding(4.dp)) {
                        MediaTile("Preview", null, null, TileShape.Frame, PopcornIcons.Play, {}, Modifier.width(112.dp))
                    }
                    TopBarAction(PopcornIcons.Settings, "Settings", {})
                }
            }
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        val tile = compose.onNodeWithText("Preview")
        val gutter = compose.onNodeWithTag("Tile with gutter")
        val gutterWidth = with(compose.density) { 4.dp.roundToPx() }
        val settings = compose.onNodeWithContentDescription("Settings")
        val actions = mapOf(
            "Add" to compose.onNodeWithText("Add"),
            "Browse" to compose.onNodeWithText("Browse"),
            "Preview" to tile,
            "Settings" to settings,
            "Cancel" to compose.onNodeWithText("Cancel"),
        )
        for ((current, target) in actions) {
            target.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
            settings.assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
            tile.assertTouchWidthIsEqualTo(112.dp)
            for ((label, action) in actions) {
                // The tile ring must stay in the gutter, clear of the caption.
                val bounds = if (action == tile) gutter else action
                val pixels = bounds.captureToImage().toPixelMap()
                val edge = if (action == tile) gutterWidth else pixels.width / 4
                // A focus ring must be visible independently of the filled background or ripple.
                val outlined = (0 until edge).any { x ->
                    pixels[x, pixels.height / 2].toArgb() == ring.toArgb()
                }
                assertEquals("Focus on $current, checking $label", current == label, outlined)
            }
        }
    }
}
