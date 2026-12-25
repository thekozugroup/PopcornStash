package com.thekozugroup.popcornstash.feature.photos

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.DpRect
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thekozugroup.popcornstash.testing.SampleMedia
import com.thekozugroup.popcornstash.testing.WithSampleImages
import com.thekozugroup.popcornstash.testing.plain
import com.thekozugroup.popcornstash.ui.theme.PlayerTokens
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt
import org.robolectric.annotation.Config
import java.util.TimeZone

/**
 * The viewer's chrome follows the player's rules (android/DESIGN.md, Player and photo viewer):
 * the close disc is the player's disc, and every control keeps the same edge from the screen.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class PhotoViewerTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val tokens = PlayerTokens()
    private lateinit var inputMode: InputModeManager

    private fun bounds(description: String): DpRect =
        compose.onNodeWithContentDescription(description).getUnclippedBoundsInRoot()

    private fun showPhotos(onPlay: (() -> Unit)? = null, onDetails: () -> Unit = {}) {
        val photos = listOf(
            SampleMedia.photo("s1", 1).copy(title = "Morning"),
            SampleMedia.photo("s2", 2, video = onPlay != null).copy(title = "Evening"),
        )
        compose.setContent {
            PopcornTheme(darkTheme = true, reduceMotion = true) {
                inputMode = LocalInputModeManager.current
                WithSampleImages {
                    PhotoViewer(
                        photos, photos.first().id, onClose = {}, onDetails = { onDetails() },
                        onPlay = { onPlay?.invoke() }, onSaveOriginal = {},
                    )
                }
            }
        }
    }

    private fun actions(title: String) =
        compose.onNodeWithContentDescription(title).fetchSemanticsNode().config[SemanticsActions.CustomActions]

    private fun act(title: String, label: String) {
        val action = actions(title).single { it.label == label }
        compose.runOnIdle { assertTrue(action.action()) }
    }

    private fun assertZoom(title: String, percent: Int) {
        val config = compose.onNodeWithContentDescription(title).fetchSemanticsNode().config
        assertEquals("$percent% zoom", config[SemanticsProperties.StateDescription])
    }

    @Test
    fun talkBackCanToggleZoomPanAndChangePhotos() {
        showPhotos()
        val photo = compose.onNodeWithContentDescription("Morning")
        assertEquals("Hide controls", photo.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        photo.performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("viewer plate").assertDoesNotExist()
        assertEquals("Show controls", photo.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        photo.performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("viewer plate").assertIsDisplayed()

        assertEquals(setOf("Next photo", "Zoom in"), actions("Morning").map { it.label }.toSet())
        act("Morning", "Zoom in")
        assertZoom("Morning", 200)
        repeat(2) { act("Morning", "Pan left") }
        assertTrue(actions("Morning").none { it.label == "Pan left" })
        act("Morning", "Pan right")
        act("Morning", "Pan down")
        act("Morning", "Pan up")
        act("Morning", "Zoom out")
        assertZoom("Morning", 100)
        repeat(3) { act("Morning", "Zoom in") }
        assertZoom("Morning", 500)
        assertTrue(actions("Morning").none { it.label == "Zoom in" })
        act("Morning", "Reset zoom")
        assertZoom("Morning", 100)
        act("Morning", "Zoom in")
        act("Morning", "Next photo")
        assertZoom("Evening", 100)
        assertTrue(actions("Evening").none { it.label == "Next photo" })
        act("Evening", "Previous photo")
        assertZoom("Morning", 100)
    }

    @Test
    fun arrowsPanOnlyWhileZoomedAndKeysStayWithTheFocusedControl() {
        var details = 0
        showPhotos { details++ }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        val photo = compose.onNodeWithContentDescription("Morning")
        photo.performSemanticsAction(SemanticsActions.RequestFocus)
        photo.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.onNodeWithTag("viewer plate").assertDoesNotExist()
        photo.performKeyInput { pressKey(Key.Spacebar) }
        compose.onNodeWithTag("viewer plate").assertIsDisplayed()
        photo.performKeyInput { pressKey(Key.Plus) }
        assertZoom("Morning", 200)
        photo.performKeyInput {
            repeat(2) { pressKey(Key.DirectionRight) }
            repeat(2) { pressKey(Key.DirectionUp) }
        }
        assertTrue(actions("Morning").none { it.label == "Pan right" || it.label == "Pan up" })
        photo.performKeyInput { pressKey(Key.Minus) }
        assertZoom("Morning", 100)
        photo.performKeyInput { pressKey(Key.DirectionRight) }
        val next = compose.onNodeWithContentDescription("Evening")
        next.assertIsFocused().performKeyInput { pressKey(Key.Plus) }
        next.performKeyInput { pressKey(Key.Zero) }
        assertZoom("Evening", 100)
        next.performKeyInput { pressKey(Key.DirectionLeft) }
        photo.assertIsFocused()
        val button = compose.onNodeWithContentDescription("Details")
        button.performSemanticsAction(SemanticsActions.RequestFocus)
        button.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals(1, details) }
        compose.onNodeWithTag("viewer plate").assertIsDisplayed()
    }

    @Test
    fun pagingToAClipKeepsPlaySeparateFromPhotoControls() {
        var plays = 0
        showPhotos(onPlay = { plays++ })
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        val photo = compose.onNodeWithContentDescription("Morning")
        photo.performSemanticsAction(SemanticsActions.RequestFocus)
        photo.performKeyInput { pressKey(Key.Equals) }
        assertZoom("Morning", 200)
        photo.performKeyInput { pressKey(Key.PageDown) }
        assertEquals(listOf("Previous photo"), actions("Evening").map { it.label })
        val play = compose.onNodeWithContentDescription("Play")
        play.performSemanticsAction(SemanticsActions.RequestFocus)
        play.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals(1, plays) }
        compose.onNodeWithTag("viewer plate").assertIsDisplayed()
        act("Evening", "Previous photo")
        assertZoom("Morning", 100)
    }

    @Test
    fun swipingPansAfterDoubleTapAndPagesAfterReset() {
        showPhotos()
        val photo = compose.onNodeWithContentDescription("Morning")
        photo.performTouchInput { doubleClick() }
        assertZoom("Morning", 250)
        photo.performTouchInput { swipeLeft() }
        assertZoom("Morning", 250)
        act("Morning", "Pan left")
        act("Morning", "Reset zoom")
        photo.performTouchInput { swipeLeft() }
        assertZoom("Evening", 100)
    }

    @Test
    fun everyControlKeepsThePlayersEdge() {
        compose.setContent {
            PopcornTheme(darkTheme = true, reduceMotion = true) {
                WithSampleImages {
                    PhotoViewer(
                        photos = SampleMedia.timeline.flatMap { it.items },
                        startId = "s2",
                        onClose = {},
                        onDetails = {},
                        onPlay = {},
                        onSaveOriginal = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        val chrome = compose.onNodeWithTag("viewer chrome").getUnclippedBoundsInRoot()
        val close = bounds("Close")
        // The close disc is the player's 52dp disc, 16dp in from the top and the start.
        assertEquals(tokens.disc.value, (close.right - close.left).value, 0.5f)
        assertEquals(tokens.disc.value, (close.bottom - close.top).value, 0.5f)
        assertEquals((chrome.left + tokens.edge).value, close.left.value, 0.5f)
        assertEquals((chrome.top + tokens.edge).value, close.top.value, 0.5f)
        // The plate with the date, Save the original and Details: the same 16dp from the sides and the bottom.
        val plate = compose.onNodeWithTag("viewer plate").getUnclippedBoundsInRoot()
        assertEquals((chrome.left + tokens.edge).value, plate.left.value, 0.5f)
        assertEquals((chrome.right - tokens.edge).value, plate.right.value, 0.5f)
        assertEquals((chrome.bottom - tokens.edge).value, plate.bottom.value, 0.5f)
    }

    /** The viewer's own messages sit on top of its plate, not over Save the original or Details. */
    @Test
    fun aMessageSitsOnTopOfThePlate() {
        val snackbar = SnackbarHostState()
        compose.setContent {
            PopcornTheme(darkTheme = false, reduceMotion = true) {
                WithSampleImages {
                    PhotoViewer(
                        photos = SampleMedia.timeline.flatMap { it.items },
                        startId = "s2",
                        onClose = {},
                        onDetails = {},
                        onPlay = {},
                        onSaveOriginal = {},
                        snackbar = snackbar,
                    )
                    LaunchedEffect(Unit) { snackbar.showSnackbar("Original saved.", duration = SnackbarDuration.Indefinite) }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Original saved.").assertExists()
        // The visible snackbar, not its host: as wide as the plate and 8dp above it.
        val note = compose.onNodeWithTag("viewer snackbar").getUnclippedBoundsInRoot()
        val plate = compose.onNodeWithTag("viewer plate").getUnclippedBoundsInRoot()
        assertEquals("The snackbar ends 8dp above the plate", plate.top.value - 8f, note.bottom.value, 0.5f)
        assertEquals("Its left edge is the plate's", plate.left.value, note.left.value, 0.5f)
        assertEquals("Its right edge is the plate's", plate.right.value, note.right.value, 0.5f)
        // Those bounds are the visible surface: 2dp inside its left and right edges is the light
        // snackbar's zinc-50, where Material's own 12dp of padding would show the black stage.
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val density = compose.density.density
        val y = ((note.top.value + note.bottom.value) / 2 * density).roundToInt()
        for (x in listOf(note.left.value + 2f, note.right.value - 2f)) {
            val pixel = pixels[(x * density).roundToInt(), y]
            assertTrue("The snackbar is zinc-50 at ${x}dp, not $pixel", pixel.red > 0.95f && pixel.green > 0.95f && pixel.blue > 0.95f)
        }
    }

    @Test
    fun thePlateShowsTheCameraClockWhateverThePhonesZone() {
        // 18:05 in Lisbon is 07:05 the next morning on Kiritimati (UTC+14), where this phone is.
        val before = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"))
        try {
            compose.setContent {
                PopcornTheme(darkTheme = true, reduceMotion = true) {
                    WithSampleImages {
                        PhotoViewer(
                            photos = listOf(SampleMedia.lisbonSunset),
                            startId = SampleMedia.lisbonSunset.id,
                            onClose = {},
                            onDetails = {},
                            onPlay = {},
                            onSaveOriginal = {},
                        )
                    }
                }
            }
            compose.waitForIdle()
            val line = compose.onNode(hasText("6:05", substring = true), useUnmergedTree = true)
                .fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
            assertEquals("Sep 12, 2026, 6:05 PM", plain(line))
        } finally {
            TimeZone.setDefault(before)
        }
    }
}
