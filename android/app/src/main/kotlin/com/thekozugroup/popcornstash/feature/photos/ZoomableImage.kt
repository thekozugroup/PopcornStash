package com.thekozugroup.popcornstash.feature.photos

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * How far a photo is zoomed and moved. 1x shows it whole; a pinch zooms to [MAX_SCALE] around
 * the fingers, a double tap toggles [DOUBLE_TAP_SCALE] at the tapped point, and a zoomed photo
 * pans within its edges.
 */
@Stable
class ZoomState {
    var scale by mutableFloatStateOf(1f)
        internal set
    var offset by mutableStateOf(Offset.Zero)
        internal set
    internal var size by mutableStateOf(IntSize.Zero)

    val zoomed by derivedStateOf { scale > 1.01f }

    /** Zooms by [zoom] around [centroid] (in the box, from its top start) and moves by [pan]. */
    fun transform(centroid: Offset, pan: Offset, zoom: Float) {
        val newScale = (scale * zoom).coerceIn(1f, MAX_SCALE)
        val factor = newScale / scale
        val center = Offset(size.width / 2f, size.height / 2f)
        val fromCenter = centroid - center
        // Keep the point under the fingers where it is, then follow the pan.
        val moved = fromCenter * (1 - factor) + offset * factor + pan
        scale = newScale
        offset = clamp(moved, newScale)
    }

    /** Where a double tap at [tap] leads: back to whole, or [DOUBLE_TAP_SCALE] around the tap. */
    fun doubleTapTarget(tap: Offset): Pair<Float, Offset> {
        if (zoomed) return 1f to Offset.Zero
        val center = Offset(size.width / 2f, size.height / 2f)
        return DOUBLE_TAP_SCALE to clamp((tap - center) * (1 - DOUBLE_TAP_SCALE), DOUBLE_TAP_SCALE)
    }

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    internal fun zoomBy(factor: Float) {
        transform(Offset(size.width / 2f, size.height / 2f), Offset.Zero, factor)
        if (!zoomed) reset()
    }

    // Directions describe the viewport. Moving right reveals the right side of the photo.
    internal fun panTarget(x: Int, y: Int): Offset =
        clamp(offset - Offset(x * size.width / 4f, y * size.height / 4f), scale)

    private fun clamp(offset: Offset, scale: Float): Offset {
        val maxX = (scale - 1) * size.width / 2f
        val maxY = (scale - 1) * size.height / 2f
        return Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
    }

    companion object {
        const val MAX_SCALE = 5f
        const val DOUBLE_TAP_SCALE = 2.5f
    }
}

/** One focus target for the current picture, independent of image loading and preloaded pages. */
@Composable
internal fun Modifier.photoControls(
    label: String,
    zoom: ZoomState?,
    controlsVisible: Boolean,
    onToggle: () -> Unit,
    previous: (() -> Unit)?,
    next: (() -> Unit)?,
): Modifier {
    var focused by remember { mutableStateOf(false) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return this
        .onFocusChanged { focused = it.isFocused }
        .then(if (focused) Modifier.border(2.dp, Popcorn.colors.focus) else Modifier)
        .onKeyEvent { event ->
            if (!focused || event.isAltPressed || event.isCtrlPressed || event.isMetaPressed) return@onKeyEvent false
            when (event.key) {
                Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar -> {
                    if (event.type == KeyEventType.KeyUp) onToggle()
                    return@onKeyEvent true
                }
                else -> if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            }
            when (event.key) {
                Key.PageUp -> previous?.invoke()
                Key.PageDown -> next?.invoke()
                Key.DirectionLeft, Key.DirectionRight -> {
                    val right = event.key == Key.DirectionRight
                    if (zoom != null && zoom.zoomed) zoom.offset = zoom.panTarget(if (right) 1 else -1, 0)
                    else if (right != rtl) next?.invoke() else previous?.invoke()
                }
                Key.DirectionUp, Key.DirectionDown -> {
                    if (zoom == null || !zoom.zoomed) return@onKeyEvent false
                    zoom.offset = zoom.panTarget(0, if (event.key == Key.DirectionDown) 1 else -1)
                }
                Key.Plus, Key.Equals, Key.NumPadAdd -> zoom?.zoomBy(2f) ?: return@onKeyEvent false
                Key.Minus, Key.NumPadSubtract -> zoom?.zoomBy(0.5f) ?: return@onKeyEvent false
                Key.Zero, Key.NumPad0 -> zoom?.reset() ?: return@onKeyEvent false
                else -> return@onKeyEvent false
            }
            true
        }
        .focusable()
        .semantics {
            contentDescription = label
            onClick(if (controlsVisible) "Hide controls" else "Show controls") { onToggle(); true }
            if (zoom != null) stateDescription = "${(zoom.scale * 100).roundToInt()}% zoom"
            customActions = photoActions(zoom, previous, next)
        }
}

private fun photoActions(
    zoom: ZoomState?,
    previous: (() -> Unit)?,
    next: (() -> Unit)?,
): List<CustomAccessibilityAction> = buildList {
    fun action(name: String, perform: () -> Unit) {
        add(CustomAccessibilityAction(name) { perform(); true })
    }
    if (previous != null) action("Previous photo", previous)
    if (next != null) action("Next photo", next)
    if (zoom == null) return@buildList
    if (zoom.scale < ZoomState.MAX_SCALE) action("Zoom in") { zoom.zoomBy(2f) }
    if (!zoom.zoomed) return@buildList
    action("Zoom out") { zoom.zoomBy(0.5f) }
    action("Reset zoom", zoom::reset)
    fun pan(name: String, x: Int, y: Int) {
        if (zoom.panTarget(x, y) != zoom.offset) action(name) { zoom.offset = zoom.panTarget(x, y) }
    }
    pan("Pan left", -1, 0)
    pan("Pan right", 1, 0)
    pan("Pan up", 0, -1)
    pan("Pan down", 0, 1)
}

/**
 * A picture that zooms and pans in place. While it is whole, a one-finger swipe is left to
 * the pager around it, so the person moves between photos; two fingers always zoom. A tap
 * calls [onTap] (the viewer shows or hides its controls).
 */
@Composable
fun Zoomable(
    state: ZoomState,
    reduceMotion: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val tap by rememberUpdatedState(onTap)
    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { state.size = it }
            .pointerInput(state) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        // The last finger lifting has no centroid to pan around.
                        if (fingers >= 2 || (fingers == 1 && state.zoomed)) {
                            state.transform(event.calculateCentroid(useCurrent = true), event.calculatePan(), event.calculateZoom())
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    if (!state.zoomed) state.reset()
                }
            }
            .pointerInput(state, reduceMotion) {
                detectTapGestures(
                    onTap = { tap() },
                    onDoubleTap = { point ->
                        val (scale, offset) = state.doubleTapTarget(point)
                        if (reduceMotion) {
                            state.scale = scale
                            state.offset = offset
                        } else {
                            scope.launch { animateTo(state, scale, offset) }
                        }
                    },
                )
            }
            .graphicsLayer {
                scaleX = state.scale
                scaleY = state.scale
                translationX = state.offset.x
                translationY = state.offset.y
            },
        content = content,
    )
}

private suspend fun animateTo(state: ZoomState, scale: Float, offset: Offset) = coroutineScope {
    val scaleAnim = androidx.compose.animation.core.Animatable(state.scale)
    val offsetAnim: Animatable<Offset, AnimationVector2D> = Animatable(state.offset, Offset.VectorConverter)
    launch { scaleAnim.animateTo(scale, spring(stiffness = 500f)) { state.scale = value } }
    launch { offsetAnim.animateTo(offset, spring(stiffness = 500f)) { state.offset = value } }
}

/** A zoom state per photo, back to whole whenever the photo leaves the screen. */
@Composable
fun rememberZoomState(key: Any): ZoomState {
    val state = remember(key) { ZoomState() }
    LaunchedEffect(key) { state.reset() }
    return state
}
