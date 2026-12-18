package com.thekozugroup.popcornstash.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

object PopcornCorners {
    val panel = 20.dp
    val menuInset = 8.dp
    val menuItem get() = panel - menuInset
}

/**
 * Kozu controls, panels and sheets use 24, 20 and 32dp. Compact media and tags
 * use smaller radii so thumbnails and metadata keep their shape.
 */
@Immutable
data class PopcornShapes(
    val tag: Shape = RoundedCornerShape(6.dp),
    /** The outer panel radius minus Material’s 8dp menu inset. */
    val menuItem: Shape = RoundedCornerShape(PopcornCorners.menuItem),
    val control: Shape = RoundedCornerShape(24.dp),
    val media: Shape = RoundedCornerShape(10.dp),
    val panel: Shape = RoundedCornerShape(PopcornCorners.panel),
    val sheet: Shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
    val avatar: Shape = CircleShape,
)

val DefaultPopcornShapes = PopcornShapes()

fun popcornMaterialShapes(): Shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(24.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(PopcornCorners.panel),
    extraLarge = RoundedCornerShape(32.dp),
)
