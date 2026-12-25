package com.thekozugroup.popcornstash.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thekozugroup.popcornstash.ui.components.ListRow
import com.thekozugroup.popcornstash.ui.components.SwitchRow
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w320dp-h600dp-mdpi")
class SettingsRowFocusTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun rowFocusAndChoicesInLight() = checkRows(dark = false)
    @Test fun rowFocusAndChoicesInDark() = checkRows(dark = true)

    private fun checkRows(dark: Boolean) {
        lateinit var input: InputModeManager
        var ring = 0
        val selected = mutableStateOf(false)
        val checked = mutableStateOf(false)
        val converting = mutableStateOf(false)
        val enabled = mutableStateOf(true)
        compose.setContent {
            PopcornTheme(darkTheme = dark) {
                input = LocalInputModeManager.current
                ring = Popcorn.colors.focus.toArgb()
                Column(Modifier.clipToBounds().background(Popcorn.colors.page)) {
                    ListRow("Transcoding", onClick = {})
                    ListRow("Storage")
                    RadioRow("AV1", selected.value, { selected.value = true })
                    RadioRow("Unavailable", false, { error("Disabled choice") }, enabled = false)
                    SwitchRow("Automatic conversion", converting.value, { converting.value = it })
                    CheckRow("Videos", checked.value, { checked.value = !checked.value }, enabled = enabled.value)
                }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onAllNodes(hasClickAction() and isEnabled(), useUnmergedTree = true).assertCountEquals(4)
        val entry = compose.onNodeWithText("Transcoding")
        val radio = compose.onNodeWithText("AV1")
        val check = compose.onNodeWithText("Videos")
        val conversion = compose.onNodeWithText("Automatic conversion")
        val rows = listOf(entry, radio, conversion, check)
        val bounds = rows.map { it.getUnclippedBoundsInRoot() }

        fun SemanticsNodeInteraction.assertRing(visible: Boolean) {
            // All four sides must fit inside a clipped list, even at the first and last rows.
            val pixels = captureToImage().toPixelMap()
            val x = pixels.width / 2
            val y = pixels.height / 2
            val edges = listOf(pixels[x, 0], pixels[x, pixels.height - 1], pixels[0, y], pixels[pixels.width - 1, y])
            assertEquals(if (visible) 4 else 0, edges.count { it.toArgb() == ring })
        }

        fun assertOutline(current: SemanticsNodeInteraction) {
            current.assertIsFocused()
            rows.forEachIndexed { index, row ->
                assertEquals(bounds[index], row.getUnclippedBoundsInRoot())
                row.assertRing(visible = row === current)
            }
        }

        entry.performSemanticsAction(SemanticsActions.RequestFocus)
        assertOutline(entry)
        entry.performKeyInput { pressKey(Key.Tab) }
        assertOutline(radio)
        radio.assertIsNotSelected().performKeyInput { pressKey(Key.Enter) }
        radio.assertIsSelected().performKeyInput { pressKey(Key.DirectionDown) }
        assertOutline(conversion)
        conversion.assertIsOff().performKeyInput { pressKey(Key.DirectionCenter) }
        conversion.assertIsOn().performKeyInput { pressKey(Key.DirectionDown) }
        assertOutline(check)
        check.assertIsOff().performKeyInput { pressKey(Key.DirectionCenter) }
        check.assertIsOn()
        compose.runOnIdle { enabled.value = false }
        check.assertIsNotEnabled().assertRing(visible = false)
    }
}
